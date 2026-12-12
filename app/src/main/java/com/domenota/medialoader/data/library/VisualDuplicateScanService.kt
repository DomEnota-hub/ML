package com.domenota.medialoader.data.library

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.domenota.medialoader.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread admission, one service-owned scan. The screen only observes progress. */
internal object VisualDuplicateBackgroundScan {
    const val OPEN_ACTION = "com.domenota.medialoader.OPEN_VISUAL_DUPLICATES"
    data class Request(val token: Long, val rows: List<LibraryMediaRef>, val source: LibrarySource, val epoch: Long, val scopeLabel:String="Все файлы")
    data class Status(val running: Boolean = false, val done: Int = 0, val total: Int = 0,
        val session: VisualDuplicateSession? = null, val error: String? = null, val token: Long = 0, val committing: Boolean = false,
        val stopped: Boolean = false, val phase:DuplicateScanPhase=DuplicateScanPhase.VISUAL,val startedAt:Long=0,val phaseStartedAt:Long=0,val partial:VisualScanResult?=null,val coverage:VisualScanCoverage?=null)
    private val mutable = MutableStateFlow(Status())
    val state = mutable.asStateFlow()
    private var pending: Request? = null
    private var nextToken = 0L
    // Reservation only; never hold this monitor across disk I/O. It closes
    // the gap between the idle check and a journal-only mutation.
    private var journalMaintenance=false
    @Synchronized fun beginJournalMaintenance(expectedToken:Long):Boolean {
        val s=mutable.value
        if(journalMaintenance||s.running||s.committing||s.token!=expectedToken)return false
        journalMaintenance=true
        return true
    }
    @Synchronized fun endJournalMaintenance(){journalMaintenance=false}
    private fun prefs(context: Context) = context.getSharedPreferences("visual_duplicate_background_scan",Context.MODE_PRIVATE)
    fun interrupted(context: Context) = prefs(context).getBoolean("incomplete",false) &&
        prefs(context).getLong("journalEpoch",0)==DuplicatePrivacyGuard.generation(context)
    fun resumeSource(context:Context):LibrarySource? =
        prefs(context).getString("scopeSource",null)?.let{runCatching{LibrarySource.valueOf(it)}.getOrNull()}
    fun stopped(context: Context) = !state.value.running &&
        prefs(context).getLong("journalEpoch",0)==DuplicatePrivacyGuard.generation(context) &&
        (state.value.stopped || prefs(context).getString("journalStatus",null) in setOf("stopped","paused"))
    fun journalStatus(context:Context):String=if(state.value.running)"Выполняется" else when(prefs(context).getString("journalStatus",null)){
        "paused"->"Приостановлен";"stopped"->"Остановлен";"failed"->"Прерван";else->"Незавершённый поиск"
    }
    fun resumeScope(context:Context):Set<String>? {
        val saved=prefs(context)
        return if(saved.getBoolean("scopeAll",true))null
            else saved.getStringSet("scopeKeys",emptySet())?.toSet() ?: emptySet()
    }
    private fun mark(context: Context, value: Boolean) { prefs(context).edit().putBoolean("incomplete",value).apply() }
    @Synchronized fun start(context: Context, rows: List<LibraryMediaRef>, source:LibrarySource, epoch:Long, scopeKeys:Set<String>?=null):Boolean {
        if (mutable.value.running || journalMaintenance) return false
        val token = ++nextToken
        pending = Request(token,rows.toList(),source,epoch,DuplicateFolderScope.label(scopeKeys))
        val now=android.os.SystemClock.elapsedRealtime()
        mutable.value = Status(running = true,total = rows.size,token = token,startedAt=now,phaseStartedAt=now,coverage=VisualScanCoverage(source,rows.size))
        prefs(context).edit().putString("journalStatus","running").putLong("journalEpoch",epoch)
            .putString("scopeSource",source.name)
            .putBoolean("scopeAll",scopeKeys==null)
            .putStringSet("scopeKeys",scopeKeys?.toSet() ?: emptySet()).apply()
        mark(context,true)
        return try { ContextCompat.startForegroundService(context,Intent(context,VisualDuplicateScanService::class.java));true }
        catch (e: Exception) { pending = null; mark(context,false); mutable.value = Status(error = "Не удалось запустить фоновый поиск",token = token);false }
    }
    @Synchronized fun invalidateForPrivacy(){pending=null;mutable.value=Status(error="Поиск сброшен после переноса в Личное",token=++nextToken)}
    @Synchronized fun claim(): Request? = pending.also { pending = null }
    @Synchronized fun progress(token: Long, coverage:VisualScanCoverage) {
        if (mutable.value.token == token && mutable.value.running && !mutable.value.committing)
            mutable.value = mutable.value.copy(done=coverage.checked,total=coverage.total,coverage=coverage)
    }
    @Synchronized fun phase(token:Long,phase:DuplicateScanPhase){
        val s=mutable.value;if(s.token==token&&s.running)mutable.value=s.copy(phase=phase,done=0,total=0,phaseStartedAt=android.os.SystemClock.elapsedRealtime())
    }
    @Synchronized fun partial(token:Long,result:VisualScanResult){
        val s=mutable.value;if(s.token==token&&s.running)mutable.value=s.copy(partial=result)
    }
    @Synchronized fun beginCommit(token: Long): Boolean {
        val s = mutable.value
        if (s.token != token || !s.running) return false
        mutable.value = s.copy(committing = true,phase=DuplicateScanPhase.SAVING)
        return true
    }
    @Synchronized fun finish(context: Context, token: Long, session: VisualDuplicateSession?,error: String? = null, cancelled: Boolean = false, paused: Boolean = false) {
        if (mutable.value.token != token || !mutable.value.running) return
        if(pending?.token==token)pending=null
        if (session != null) mark(context,false)
        else if (cancelled || paused) mark(context,true) // Stop preserves resumable fingerprints and the partial journal.
        prefs(context).edit().putString("journalStatus",when{session!=null->"completed";cancelled->"stopped";paused->"paused";else->"failed"}).apply()
        val previous=mutable.value
        val coverage=previous.partial?.coverage?:previous.coverage
        mutable.value = previous.copy(running = false, committing = false, session = session,error = if(cancelled || paused)null else error,
            stopped = cancelled || paused,token = token,partial=if(session==null)previous.partial else null,
            coverage=coverage,done=coverage?.checked?:previous.done,total=coverage?.total?:previous.total)
    }
    /** Called only after a confirmed journal-only deletion under the privacy lock. */
    @Synchronized fun forgetPartial(context:Context,expectedToken:Long):Boolean {
        val s=mutable.value
        if(s.running||s.committing||s.token!=expectedToken)return false
        if(pending?.token==expectedToken)pending=null
        prefs(context).edit().remove("journalStatus").remove("scopeSource").remove("scopeKeys")
            .remove("scopeAll").putBoolean("incomplete",false).apply()
        mutable.value=s.copy(stopped=false,partial=null,coverage=null,done=0,total=0,error=null)
        return true
    }
    @Synchronized fun forgetCompleted(at:Long?=null){
        val s=mutable.value
        if(!s.running&&!s.committing&&(at==null||s.session?.scannedAt==at))
            mutable.value=s.copy(session=null)
    }
    fun pause(context:Context):Boolean{
        if(!state.value.running||state.value.committing)return false
        return runCatching{context.startService(Intent(context,VisualDuplicateScanService::class.java).setAction(VisualDuplicateScanService.PAUSE))!=null}.getOrDefault(false)
    }
    fun cancel(context: Context) {
        if (!state.value.running || state.value.committing) return
        runCatching { context.startService(Intent(context,VisualDuplicateScanService::class.java).setAction(VisualDuplicateScanService.CANCEL)) }
    }
}

class VisualDuplicateScanService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var terminal = false
    private var cancelReason: String? = null
    private var explicitCancel = false
    private var explicitPause = false
    private var token = 0L
    private var wake: PowerManager.WakeLock? = null
    private var lastNotice = 0L
    private val manager get() = getSystemService(NotificationManager::class.java)
    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Поиск дубликатов",NotificationManager.IMPORTANCE_LOW))
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL||intent?.action==PAUSE) {
            if (VisualDuplicateBackgroundScan.state.value.committing) return START_NOT_STICKY
            explicitCancel=intent?.action==CANCEL
            explicitPause=intent?.action==PAUSE
            cancelReason=if(explicitCancel)"Поиск остановлен. Проверенные файлы сохранены." else "Поиск приостановлен. Можно продолжить."
            if (job?.isActive == true) job?.cancel() else { terminal = true; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); VisualDuplicateBackgroundScan.finish(this,token,null,cancelReason,cancelled = explicitCancel, paused = explicitPause) }
            return START_NOT_STICKY
        }
        if (job != null && job?.isActive == true) return START_NOT_STICKY
        val request = VisualDuplicateBackgroundScan.claim()
        token = request?.token ?: VisualDuplicateBackgroundScan.state.value.token
        terminal = false; cancelReason = null; explicitCancel = false; explicitPause = false
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID,notice(0,request?.rows?.size ?: 0),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID,notice(0,request?.rows?.size ?: 0))
        if (request == null) { terminal = true; VisualDuplicateBackgroundScan.finish(this,token,null,"Поиск прерван. Запустите его снова."); stopSelf(); return START_NOT_STICKY }
        val scanToken = request.token
        val scanAt=System.currentTimeMillis()
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MediaLoader:visual-duplicate-scan").apply {
            setReferenceCounted(false); acquire(6L*60*60*1000)
        }
        job = scope.launch {
            try {
                val result = VisualDuplicateScanner.scan(this@VisualDuplicateScanService,request.rows,request.source,request.epoch,isScoped=request.scopeLabel!="Все файлы",onPhase={VisualDuplicateBackgroundScan.phase(scanToken,it)},onPartial={partial->
                        val scoped=partial.copy(scopeLabel=request.scopeLabel)
                        val saved=VisualDuplicateSessionStore.savePartial(this@VisualDuplicateScanService,
                            VisualDuplicateSession(scoped,emptySet(),0,0,scanAt),expectedToken=scanToken)
                        if(saved)VisualDuplicateBackgroundScan.partial(scanToken,scoped)
                        else {
                            val current=VisualDuplicateBackgroundScan.state.value
                            if(current.running&&current.token==scanToken)error("Не удалось сохранить предварительный отчёт")
                        }
                    }) { coverage ->
                    val done=coverage.checked;val total=coverage.total
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (VisualDuplicateBackgroundScan.state.value.token == scanToken && VisualDuplicateBackgroundScan.state.value.running && (done == 0 || now - lastNotice >= 1000 || done == total)) {
                        lastNotice = now
                        VisualDuplicateBackgroundScan.progress(scanToken,coverage)
                        notifyAllowed(ID,notice(done,total))
                    }
                }
                ensureActive()
                if (!VisualDuplicateBackgroundScan.beginCommit(scanToken)) return@launch
                val session = VisualDuplicateSession(result.copy(scopeLabel=request.scopeLabel),emptySet(),0,0,scanAt)
                check(VisualDuplicateSessionStore.save(this@VisualDuplicateScanService,session,expectedToken=scanToken)) { "Не удалось сохранить поиск" }
                synchronized(DuplicatePrivacyGuard.lock){DuplicateReportJournal.clearPartial(this@VisualDuplicateScanService,"gallery")}
                terminal = true
                stopForeground(STOP_FOREGROUND_REMOVE)
                notifyAllowed(DONE_ID,com.domenota.medialoader.data.tasks.TaskNotifications.decorate(notificationBase(),
                    com.domenota.medialoader.data.tasks.TaskKind.VISUAL_DUPLICATES,"Поиск фото и видео завершён",
                    com.domenota.medialoader.data.tasks.TaskNoticeText.duplicates(result.groups.size,result.groups.sumOf { it.files.size }))
                    .setAutoCancel(true).build())
                VisualDuplicateBackgroundScan.finish(this@VisualDuplicateScanService,scanToken,session)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { terminal = true; VisualDuplicateBackgroundScan.finish(this@VisualDuplicateScanService,scanToken,null,e.message ?: "Ошибка поиска") }
            finally {
                if (wake?.isHeld == true) wake?.release()
                wake = null
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                cancelReason?.let { terminal = true; VisualDuplicateBackgroundScan.finish(this@VisualDuplicateScanService,scanToken,null,it,cancelled = explicitCancel, paused = explicitPause) }
            }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelReason = "Поиск остановлен Android. Предыдущий результат сохранён."; explicitCancel = false
        job?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onDestroy() {
        scope.cancel()
        if (wake?.isHeld == true) wake?.release()
        wake = null
        if (!terminal) VisualDuplicateBackgroundScan.finish(this,token,null,"Поиск прерван. Предыдущий завершённый поиск сохранён.")
        super.onDestroy()
    }
    private fun notifyAllowed(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if(id==DONE_ID)com.domenota.medialoader.data.tasks.TaskPushPreferences.get(this).post(
            com.domenota.medialoader.data.tasks.PushTopic.VISUAL_DUPLICATES,com.domenota.medialoader.data.tasks.PushEvent.SUCCESS,"duplicate",id,notification)
        else runCatching { manager.notify(id,notification) }
    }
    private fun notificationBase(): NotificationCompat.Builder {
        val launch = Intent(this,MainActivity::class.java).setAction(VisualDuplicateBackgroundScan.OPEN_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(com.domenota.medialoader.data.tasks.TaskNotifications.icon(com.domenota.medialoader.data.tasks.TaskKind.VISUAL_DUPLICATES))
            .setContentIntent(PendingIntent.getActivity(this,ID,launch,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setOnlyAlertOnce(true)
    }
    private fun notice(done: Int,total: Int): Notification {
        val phase=VisualDuplicateBackgroundScan.state.value.phase
        val cancel = PendingIntent.getService(this,ID,Intent(this,VisualDuplicateScanService::class.java).setAction(CANCEL),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return com.domenota.medialoader.data.tasks.TaskNotifications.decorate(notificationBase(),
            com.domenota.medialoader.data.tasks.TaskKind.VISUAL_DUPLICATES,"Поиск дубликатов фото и видео","${phase.caption} · $done из $total")
            .setProgress(total,done,total == 0).setOngoing(true).addAction(0,"Отменить",cancel).build()
    }
    companion object {
        private const val CHANNEL = "visual_duplicate_scan"
        private const val ID = 8393
        private const val DONE_ID = 8394
        internal const val PAUSE = "pause_visual_duplicates"
        internal const val CANCEL = "cancel_visual_duplicate_scan"
    }
}
