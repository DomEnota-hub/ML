package com.domenota.medialoader.data.playback.alignment

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import ai.onnxruntime.OrtException
import android.util.AtomicFile
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.playback.*
import com.domenota.medialoader.data.tasks.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Small process-only cache: no raw audio, text, URI or native handles.
 * Copies prevent later window clipping from mutating a retry snapshot. */
internal class Stage13AnchorRetryCache(private val nowMs:()->Long=SystemClock::elapsedRealtime) {
    private data class Entry(val version:String,val textHash:String,val created:Long,val result:CtcLyricsAligner.Result)
    private var entry:Entry?=null
    private fun copy(r:CtcLyricsAligner.Result)=CtcLyricsAligner.Result(
        r.onsetsMs.copyOf(),r.endsMs.copyOf(),r.globalCer,r.trusted.copyOf())
    @Synchronized fun retainOnly(version:String,textHash:String) {
        val e=entry?:return
        if(e.version!=version||e.textHash!=textHash||nowMs()-e.created !in 0L..600_000L)entry=null
    }
    @Synchronized fun get(version:String,textHash:String):CtcLyricsAligner.Result? {
        retainOnly(version,textHash)
        return entry?.result?.let(::copy)
    }
    @Synchronized fun put(version:String,textHash:String,result:CtcLyricsAligner.Result) {
        retainOnly(version,textHash)
        if(entry==null)entry=Entry(version,textHash,nowMs(),copy(result))
    }
    @Synchronized fun clear(){entry=null}
}

/** One explicit track at a time. Durable checkpoint holds hashes and random correlation only.
 * After process death the job is paused; explicit resume revalidates the source and restarts
 * the bounded computation. No raw PCM, text, URI or native session is checkpointed. */
internal object LyricsAlignmentCoordinator {
    data class State(val version:String?=null,val running:Boolean=false,val message:String?=null,val serial:Long=0,
        val completedTextHash:String?=null,val percent:Int?=null,val terminalStatus:TaskStatus?=null)
    private data class Request(val version:String,val text:String,val token:TaskCorrelation)
    private val mutable=MutableStateFlow(State())
    val state=mutable.asStateFlow()
    @Volatile var notificationTaskId:String?=null;private set
    private var initialized=false
    private val anchorRetry=Stage13AnchorRetryCache()
    private var pending:Request?=null
    private var supplied:AudioBookmarkAdmission?=null
    private var job:Job?=null
    // A recovery keeps the task correlation, but always gets fresh service ownership.
    // Otherwise a fast resume can look like a duplicate START of the finishing run.
    private var executionToken:String?=null
    @Volatile private var cancelled=false
    private lateinit var app:Context
    private val accessListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{prefs,_->
        if(!ExperimentalLyricsAccess.allowed(prefs))revoke(app)
    }
    @Synchronized fun revoke(context:Context) {
        anchorRetry.clear()
        if(!initialized){AtomicFile(File(context.noBackupFilesDir,"lyrics-alignment-job-v1.json")).delete();return}
        cancelled=true
        if(job!=null){job?.cancel();return}
        val r=pending
        executionToken=null;notificationTaskId=null;pending=null;supplied=null
        checkpoint().delete()
        if(r!=null)report(r).report(TaskStatus.CANCELLED,details=details(r))
        mutable.value=State(serial=mutable.value.serial+1)
    }
    private fun checkpoint()=AtomicFile(File(app.noBackupFilesDir,"lyrics-alignment-job-v1.json"))
    private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    fun messageFor(value:State,current:TrackLyrics?):String? = value.message.takeIf {
        value.completedTextHash==null || (current!=null && (current.timed.isNotEmpty() || current.timingRows?.any{LyricTiming.hasInterval(it)}==true) && digest(current.plain)==value.completedTextHash)
    }
    private fun report(r:Request)=TaskReporter.create(TaskOwner.LYRICS,TaskKind.LYRICS,r.token.value)
    private fun details(r:Request,recovered:Boolean=false,outcome:TaskOutcomes?=null,failure:TaskFailure?=null)=
        TaskDetails(correlation=r.token,trigger=if(recovered)TaskTrigger.RECOVERY else TaskTrigger.USER,
            recovered=recovered,outcomes=outcome,failure=failure,operation=TaskOperation.LYRICS_ALIGNMENT)
    private fun save(r:Request) {
        val f=checkpoint();val output=f.startWrite()
        try{output.write(JSONObject().put("schema",1).put("version",r.version).put("text",r.text).put("token",r.token.value).toString().toByteArray());f.finishWrite(output)}
        catch(t:Throwable){f.failWrite(output);throw t}
    }
    @Synchronized fun initialize(context:Context) {
        if(!ExperimentalLyricsAccess.allowed(context))return
        if(initialized)return;initialized=true;app=context.applicationContext
        val prefs=ExperimentalLyricsAccess.preferences(app)
        prefs.registerOnSharedPreferenceChangeListener(accessListener)
        pending=runCatching {
            if(checkpoint().baseFile.length() !in 1..2048)return@runCatching null
            val o=JSONObject(checkpoint().readFully().toString(Charsets.UTF_8))
            require(o.getInt("schema")==1)
            Request(o.getString("version"),o.getString("text"),requireNotNull(TaskCorrelation.parse(o.getString("token"))))
                .also{require(listOf(it.version,it.text).all{hash->hash.matches(Regex("[0-9a-f]{64}"))})}
        }.getOrNull()
        pending?.let{r->paused(r)}
    }
    @Synchronized private fun paused(r:Request) {
        if(pending!=r)return
        if(!ExperimentalLyricsAccess.allowed(app)||cancelled){revoke(app);return}
        executionToken=null;notificationTaskId=null
        mutable.value=State(r.version,false,"Синхронизация прервана. Можно повторить из Центра задач",mutable.value.serial+1)
        report(r).report(TaskStatus.PAUSED,details=details(r,true,failure=TaskFailure.INTERRUPTED),
            commands=setOf(TaskCommand.RESUME,TaskCommand.CANCEL),onCommand={command->
                when(command){TaskCommand.RESUME->resume(r);TaskCommand.CANCEL->cancelPaused(r);else->Unit}
            })
    }
    @Synchronized private fun cancelPaused(r:Request) {
        if(pending!=r||mutable.value.running)return
        anchorRetry.clear()
        checkpoint().delete();pending=null;supplied=null
        report(r).report(TaskStatus.CANCELLED,details=details(r,true))
        mutable.value=State(r.version,false,"Синхронизация отменена",mutable.value.serial+1)
    }
    @Synchronized private fun resume(r:Request) {
        if(pending!=r||mutable.value.running)return
        if(!ExperimentalLyricsAccess.allowed(app)){revoke(app);return}
        activate(r,null)
    }
    @Synchronized fun start(context:Context,access:AudioBookmarkAdmission,version:String,original:TrackLyrics) {
        check(ExperimentalLyricsAccess.allowed(context)){"Синхронизация недоступна"}
        initialize(context)
        check(!mutable.value.running){"Уже выполняется синхронизация другого трека"}
        check(original.timed.isEmpty()&&original.plain.isNotBlank())
        access.requireCurrent(app)
        val old=pending
        val hash=digest(original.plain)
        check(old==null || old.version==version&&old.text==hash){"Сначала возобновите или отмените предыдущую синхронизацию в Центре задач"}
        anchorRetry.retainOnly(version,hash)
        val r=old?:Request(version,hash,TaskCorrelation.create())
        save(r);pending=r;activate(r,access)
    }
    private fun activate(r:Request,access:AudioBookmarkAdmission?) {
        check(ExperimentalLyricsAccess.allowed(app)){"Синхронизация недоступна"}
        val reporter=report(r)
        supplied=access;cancelled=false;notificationTaskId=reporter.taskId
        val execution=TaskCorrelation.create().value
        executionToken=execution
        mutable.value=State(r.version,true,"Подготовка синхронизации",mutable.value.serial+1)
        reporter.report(TaskStatus.QUEUED,stage=TaskStage.ENQUEUE,details=details(r,access==null),
            commands=setOf(TaskCommand.CANCEL),onCommand={if(it==TaskCommand.CANCEL)cancel(r.token.value)})
        try{LyricsAlignmentService.start(app,execution)}catch(t:Throwable){
            paused(r);throw t
        }
    }
    @Synchronized fun cancel(token:String?=null) {
        if(token!=null&&pending?.token?.value!=token&&executionToken!=token)return
        anchorRetry.clear()
        cancelled=true;job?.cancel()
        if(job==null && pending!=null){revoke(app)}
    }
    @Synchronized fun token()=executionToken
    @Synchronized fun promotionFailed(token:String,error:Exception) {
        val r=pending?.takeIf{executionToken==token} ?: return
        if(job!=null)return
        checkpoint().delete();pending=null;supplied=null;executionToken=null;notificationTaskId=null
        report(r).report(TaskStatus.FAILED,errors=1,details=details(r,failure=TaskFailureClassifier.from(error)))
        mutable.value=State(r.version,false,"Не удалось запустить фоновую синхронизацию",mutable.value.serial+1,terminalStatus=TaskStatus.FAILED)
    }
    @Synchronized fun serviceStopped(token:String) {
        val r=pending?.takeIf{executionToken==token} ?: return
        if(job!=null)job?.cancel() else if(mutable.value.running)paused(r)
    }
    suspend fun execute(service:LyricsAlignmentService,token:String) {
        val coroutine=currentCoroutineContext()
        val r=synchronized(this){
            pending?.takeIf{executionToken==token}?.also{check(job==null);job=coroutine[Job]}
        } ?: return
        val reporter=report(r)
        var recovered=supplied==null
        var status=TaskStatus.FAILED;var failure:TaskFailure?=null;var outcomes=TaskOutcomes(failed=1)
        var resultMessage="Не удалось синхронизировать текст"
        var phase="Подготовка синхронизации"
        AppLog.i("LyricsAlignment","ALIGNMENT_STAGE · phase=$phase")
        try {
            BackgroundMediaWork.setBusy("lyrics-alignment",true)
            fun checkRunning(){coroutine.ensureActive();if(cancelled||!ExperimentalLyricsAccess.allowed(app))throw CancellationException("Cancelled")}
            checkRunning()
            // A sheet lease proves its UI read, not a durable background admission.
            // Every start, including an ordinary supplied request, gets the same proof.
            val preparationStarted=android.os.SystemClock.elapsedRealtime()
            val catalog=LyricsBatchCatalog.read(app,supplied?.ref?.item?.savedUri){!cancelled&&coroutine.isActive&&ExperimentalLyricsAccess.allowed(app)}
            AppLog.i("LyricsAlignment","ALIGNMENT_PREP · stage=CATALOG · elapsedMs=${android.os.SystemClock.elapsedRealtime()-preparationStarted} · entries=${catalog.entries.size}")
            val access=catalog.entries[r.version] ?: error("Исходный трек изменился или недоступен")
            val store=LocalTrackLyrics(app)
            fun allowed():Boolean {
                val valid=!cancelled&&coroutine.isActive&&ExperimentalLyricsAccess.allowed(app)&&
                    runCatching{access.requireCurrent(app)}.isSuccess&&catalog.allowed(access)
                if(!valid)anchorRetry.clear()
                return valid
            }
            fun current()=(allowed()&&store.versionKey(access,::allowed)==r.version).also{if(!it)anchorRetry.clear()}
            check(current())
            val original=store.read(access,::allowed) ?: error("Исходный текст недоступен")
            check(digest(original.plain)==r.text){"Версия текста изменилась"}
            AppLog.i("LyricsAlignment","ALIGNMENT_PREP · stage=ADMISSION_READY · elapsedMs=${android.os.SystemClock.elapsedRealtime()-preparationStarted}")
            if(original.timed.isNotEmpty()) {
                status=TaskStatus.COMPLETE;outcomes=TaskOutcomes(cached=1);resultMessage="Используется сохранённая синхронизация"
            }else{
                fun progress(nextPhase:String,percent:Int?) {
                    checkRunning();check(current())
                    if(phase!=nextPhase){phase=nextPhase;AppLog.i("LyricsAlignment","ALIGNMENT_STAGE · phase=$phase")}
                    mutable.value=State(r.version,true,phase,mutable.value.serial,percent=percent)
                    service.show(token,phase,percent)
                    reporter.report(percent=percent,stage=if(phase=="Проверка синхронизации")TaskStage.VERIFYING else TaskStage.PROCESSING,
                        details=details(r,recovered),commands=setOf(TaskCommand.CANCEL),onCommand={if(it==TaskCommand.CANCEL)cancel(r.token.value)})
                }
                progress("Подготовка синхронизации",null)
                val lines=original.plain.lines().filter{it.isNotBlank()}
                val aligned=Stage13Inference.align(app,Uri.parse(requireNotNull(access.ref.item.savedUri)),lines,::allowed,::progress,
                    cachedAnchors={
                        checkRunning();check(current())
                        anchorRetry.get(r.version,r.text)
                    },
                    rememberAnchors={result->
                        checkRunning();check(current())
                        synchronized(this@LyricsAlignmentCoordinator){
                            if(!cancelled&&pending==r&&ExperimentalLyricsAccess.allowed(app))anchorRetry.put(r.version,r.text,result)
                        }
                    })
                checkRunning();check(current())
                if(aligned==null) {
                    status=TaskStatus.PARTIAL;outcomes=TaskOutcomes(skipped=1)
                    resultMessage="Надёжная синхронизация не подтверждена. Обычный текст сохранён"
                }else{
                    progress("Сохранение синхронизации",null)
                    check(catalog.current()){"Доступ к медиатеке изменился"}
                    val fresh=lines.mapIndexed{i,line->
                        if(aligned.onsetsMs[i]<0) LyricTimingRow(line)
                        else LyricTimingRow(line,aligned.onsetsMs[i],aligned.endsMs[i],
                            if(aligned.trusted[i])LyricTimingStatus.AI else LyricTimingStatus.DRAFT)
                    }
                    val prior=store.readWithExperimentalAlignment(access,::current)?.timingRows
                    checkRunning();check(current())
                    val rows=LyricTiming.preserveAiCoverage(prior,fresh,86400000)
                    AppLog.i("LyricsAlignment","ALIGNMENT_RETRY_COVERAGE · previous=${prior?.count{LyricTiming.hasInterval(it)}?:0} · fresh=${fresh.count{LyricTiming.hasInterval(it)}} · saved=${rows.count{LyricTiming.hasInterval(it)}}")
                    check(store.saveAiIntervals(access,r.version,original,rows,::current)){"Текст изменился или результат не сохранён"}
                    val usable=rows.count{LyricTiming.hasInterval(it)}
                    status=if(usable==rows.size)TaskStatus.COMPLETE else TaskStatus.PARTIAL
                    outcomes=TaskOutcomes(generated=1)
                    resultMessage="Синхронизировано: $usable/${rows.size}" + if(usable<rows.size)". Без интервала: ${rows.size-usable}" else ""
                }
            }
        }catch(cancel:CancellationException){
            status=if(cancelled||!ExperimentalLyricsAccess.allowed(app))TaskStatus.CANCELLED else TaskStatus.PAUSED
            outcomes=TaskOutcomes();resultMessage=if(status==TaskStatus.CANCELLED)"Синхронизация отменена" else "Синхронизация прервана"
        }catch(oom:OutOfMemoryError){failure=TaskFailure.DECODE;resultMessage="Недостаточно памяти для синхронизации"}
        catch(error:AlignmentMemoryUnavailable){failure=TaskFailure.DECODE;resultMessage="Недостаточно свободной памяти для синхронизации"}
        catch(error:PcmTimeline.Failure){failure=TaskFailure.DECODE;resultMessage=error.message?:"Ошибка временной шкалы аудио"}
        catch(error:Exception){
            // Do not export the exception's arbitrary message or the media source path.
            val safeDetail=if(error is OrtException)error.message.orEmpty()
                .replace(Regex("""[/\\][^\s,;]+"""),"<path>").replace('\n',' ').replace('\r',' ').take(700) else ""
            val site=error.stackTrace.firstOrNull{it.className.startsWith("com.domenota.medialoader.data.playback.alignment.")}
            AppLog.w("LyricsAlignment","ALIGNMENT_EXCEPTION · phase=$phase · type=${error.javaClass.simpleName} · site=${site?.methodName}:${site?.lineNumber} · detail=$safeDetail")
            val classified=TaskFailureClassifier.from(error)
            failure=if(classified==TaskFailure.UNKNOWN && phase=="Декодирование аудио")TaskFailure.DECODE else classified
            resultMessage=when {
                failure==TaskFailure.PERMISSION->"Доступ к композиции отозван"
                phase=="Декодирование аудио"->"Не удалось декодировать аудио"
                phase=="Проверка пакета UVR + TIFA"->"Установите пакет UVR + TIFA в AI-моделях"
                phase=="Проверка модели"->"Не удалось проверить модель GigaAM"
                phase=="Подготовка нейросети"->"Не удалось подготовить нейросеть"
                phase=="Анализ аудио"->"Не удалось проанализировать аудио"
                phase=="Подготовка фонем"->"Не удалось подготовить фонемы"
                phase=="Декодирование стерео"->"Не удалось декодировать стерео"
                phase.startsWith("UVR")->"Не удалось отделить вокал"
                phase.startsWith("TIFA")->"Не удалось уточнить интервалы TIFA"
                phase=="Проверка синхронизации"->"Не удалось проверить синхронизацию"
                phase=="Сохранение синхронизации"->"Не удалось сохранить результат"
                else->"Не удалось подготовить синхронизацию"
            }
        }
        finally {
            withContext(NonCancellable) {
                BackgroundMediaWork.setBusy("lyrics-alignment",false)
                service.finishNotice(token)
                synchronized(this@LyricsAlignmentCoordinator){
                    job=null;supplied=null;executionToken=null
                    if(cancelled||!ExperimentalLyricsAccess.allowed(app)){
                        status=TaskStatus.CANCELLED;failure=null;outcomes=TaskOutcomes();resultMessage="Синхронизация отменена"
                    }
                    if(status!=TaskStatus.FAILED||failure==TaskFailure.PERMISSION)anchorRetry.clear()
                    if(status.terminal){checkpoint().delete();pending=null;notificationTaskId=null}
                    if(status==TaskStatus.PAUSED)paused(r)
                    else {
                        if(status==TaskStatus.FAILED)AppLog.w("LyricsAlignment","ALIGNMENT_FAILED · phase=$phase · reason=${failure?.name?:TaskFailure.UNKNOWN.name}")
                        reporter.report(status,files=if(status==TaskStatus.COMPLETE||status==TaskStatus.PARTIAL)countProgress(1,1)else null,
                            errors=if(status==TaskStatus.FAILED)1 else 0,details=details(r,recovered,outcomes,failure))
                        mutable.value=State(r.version,false,resultMessage,mutable.value.serial+1,
                            completedTextHash=if(status==TaskStatus.COMPLETE)r.text else null,terminalStatus=status)
                    }
                }
                TaskHistoryStore.persistCurrent(TaskCenter.registry)
            }
        }
    }
}
