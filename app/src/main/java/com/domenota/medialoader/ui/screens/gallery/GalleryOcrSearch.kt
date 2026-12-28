package com.domenota.medialoader.ui.screens.gallery

import android.content.Context
import android.os.SystemClock
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.tasks.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.ui.components.backgroundLibraryProjection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class GalleryOcrPhase { WAITING_ACCESS, WAITING_CATALOG, PAUSED, WAITING_CHARGE, WAITING_ENERGY, WAITING_RESOURCE, RUNNING, COMPLETE, PARTIAL, ERROR }
internal enum class OcrSearchStatus { COMPLETE, PARTIAL, NOT_READY, BLOCKED }
internal data class OcrSearchResult(val ids:Set<String>,val status:OcrSearchStatus)
internal data class GalleryOcrProgress(val phase: GalleryOcrPhase = GalleryOcrPhase.WAITING_ACCESS,
    val done: Int = 0, val total: Int = 0, val failed: Int = 0, val unverified: Int = 0,
    val historyEligible: Boolean = false) {
    val complete get() = phase == GalleryOcrPhase.COMPLETE && done == total && failed == 0 && unverified == 0
    val fraction get() = total.takeIf { it > 0 && done in 0..it }?.let { done.toFloat()/it }
}

/** A settled generation is only reusable under the same live identity and manual retry.
 * Temporary catalogue unavailability is not a new photo generation. No cached
 * progress can authorize search, reads or writes while access is closed. */
internal class OcrSettledGeneration {
    private var generation: Any? = null
    private var nonce: Long = -1
    private var result: GalleryOcrProgress? = null
    fun remember(token: Any, retry: Long, progress: GalleryOcrProgress) {
        if (progress.phase != GalleryOcrPhase.COMPLETE && progress.phase != GalleryOcrPhase.PARTIAL) return
        generation = token
        nonce = retry
        result = progress
    }
    fun restore(token: Any?, retry: Long, admitted: Boolean): GalleryOcrProgress? =
        result.takeIf { admitted && token != null && generation === token && retry == nonce }
            ?.copy(historyEligible = false)
}

/** Single execution with durable checkpoints; future task center observes it. */
internal class GalleryOcrController(context: Context) {
    private val prefs = context.getSharedPreferences("gallery-ocr-settings-v1", Context.MODE_PRIVATE)
    var enabled by mutableStateOf(prefs.getBoolean("enabled", false))
        private set
    // Keep the legacy global key read-only so a later waveform change cannot alter OCR migration.
    var chargeOnly by mutableStateOf(prefs.getBoolean("charge_only_v2", prefs.getBoolean("charge_only", true) ||
        context.getSharedPreferences("task-center-settings",Context.MODE_PRIVATE).getBoolean("charging",false)))
        private set
    var progress by mutableStateOf(GalleryOcrProgress())
        internal set
    internal var revision by mutableLongStateOf(0L)
    internal var address by mutableStateOf<Any?>(null)
    internal var read: suspend (String) -> OcrSearchResult = { OcrSearchResult(emptySet(),OcrSearchStatus.NOT_READY) }
    val searchKey: Any? get() = address?.let { it to revision }
    suspend fun search(query: String): OcrSearchResult = read(query)
    fun toggle() {
        enabled = !enabled
        prefs.edit().putBoolean("enabled", enabled).apply()
        AppLog.d("Settings","OCR_ENABLED value=$enabled")
    }
    fun updateChargeOnly(value: Boolean) {
        if(chargeOnly==value)return
        chargeOnly = value
        prefs.edit().putBoolean("charge_only_v2", value).apply()
        AppLog.d("Settings","OCR_CHARGE_ONLY value=$value")
    }
    fun retry() { revision++; retryNonce++; if (!enabled) toggle() }
    internal var retryNonce by mutableLongStateOf(0L)
}

@Composable
internal fun rememberGalleryOcr(
    refs: List<LibraryMediaRef>, fingerprints: Map<String,String>, access: Any?,
    blocked: Set<String>, epoch: Long, galleryAccessEpoch: Long, permissionTag:String, ensureCatalog: () -> Unit,
    foregroundViewer: Boolean = false, galleryScrolling: Boolean = false,
    inventoryBusy:Boolean=false,
    validate: suspend (List<String>) -> List<LibraryMediaRef>,
): GalleryOcrController {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { GalleryOcrController(context) }
    val store = remember(context) { GalleryOcrIndex(context) }
    val invalidation by GalleryOcrIndex.invalidations.collectAsState()
    // Filter the full library and compare the semantic work key on Default,
    // even while OCR is paused. Unrelated media changes preserve the old
    // prepared identity; actual access/privacy changes revoke it immediately.
    val fence = remember(blocked,epoch,galleryAccessEpoch,permissionTag,invalidation) { Any() }
    val preparation = backgroundLibraryProjection<GalleryOcrPreparedInputs?>(null,
        blocked, refs, fingerprints,
        accessGuard = fence, buildWhen = access != null, reuseExactInput = true,
        equivalentContent = { old, next -> old != null && next != null && old.sameContent(next) }) {
        GalleryOcrPolicy.prepareInputs(refs, fingerprints)
    }
    val prepared = preparation.value
    // Keep the worker's immutable input through a transient catalogue wait.
    // A real permission/privacy/invalidation change creates a different fence.
    val token = remember(prepared,fence) { if (prepared != null) Any() else null }
    val runReady = access != null && preparation.ready
    val liveRunReady by rememberUpdatedState(runReady)
    val liveAccess by rememberUpdatedState(access != null)
    val livePreparationReady by rememberUpdatedState(preparation.ready)
    val settled = remember(fence) { OcrSettledGeneration() }
    val retryBudget = remember(fence) { OcrRetryBudget() }
    // A user retry requested while access is pending must survive a new fence.
    var lastRetryNonce by remember(controller) { mutableLongStateOf(0L) }
    var lastFence by remember(controller) { mutableStateOf<Any?>(null) }
    val liveToken by rememberUpdatedState(token)
    val liveValidate by rememberUpdatedState(validate)
    val liveViewer by rememberUpdatedState(foregroundViewer)
    val liveScrolling by rememberUpdatedState(galleryScrolling)
    val liveInventoryBusy by rememberUpdatedState(inventoryBusy)
    val liveEnsure by rememberUpdatedState(ensureCatalog)
    var catalog by remember(token) { mutableStateOf<GalleryOcrCatalog?>(null) }
    LaunchedEffect(token,runReady) {
        if (runReady && token != null && prepared != null && catalog == null) {
            delay(600)
            catalog = withContext(Dispatchers.Default) { GalleryOcrCatalog(prepared.photos,prepared.fingerprints,blocked) }
        }
    }
    SideEffect {
        // Re-run the visible query when the worker publishes its current input
        // generation, without cancelling the OCR execution for equivalent photos.
        controller.address = token?.takeIf { access != null }?.let { it to preparation.ready }
        controller.read = read@{ query ->
            val current = catalog ?: return@read OcrSearchResult(emptySet(),OcrSearchStatus.NOT_READY)
            fun active() = liveAccess && token != null && liveToken === token && GalleryOcrIndex.invalidations.value == invalidation
            if (!active()) return@read OcrSearchResult(emptySet(),OcrSearchStatus.BLOCKED)
            if(!withContext(Dispatchers.IO){store.exists()})return@read OcrSearchResult(emptySet(),OcrSearchStatus.NOT_READY)
            val hits = store.search(current,query,epoch,::active)
            if (!active()) return@read OcrSearchResult(emptySet(),OcrSearchStatus.BLOCKED)
            val result = linkedSetOf<String>()
            for (batch in hits.chunked(GalleryOcrPolicy.BATCH * 4)) {
                if (!active()) return@read OcrSearchResult(emptySet(),OcrSearchStatus.BLOCKED)
                val verified = liveValidate(batch.map { it.ref.key }).associateBy { it.key }
                for (candidate in batch) {
                    if (verified[candidate.ref.key]?.let(candidate::same) == true &&
                        candidate.admitted(context,epoch) && candidate.stillSame(context))
                        result += candidate.ref.item.id
                }
            }
            if(!active()||DuplicatePrivacyGuard.generation(context)!=epoch) return@read OcrSearchResult(emptySet(),OcrSearchStatus.BLOCKED)
            val p=controller.progress
            val complete=livePreparationReady&&p.complete&&p.total==current.candidates.size&&
                current.unverified==0&&result.size==hits.size
            OcrSearchResult(result,if(complete)OcrSearchStatus.COMPLETE else OcrSearchStatus.PARTIAL)
        }
    }
    val reporter = remember(controller) { TaskReporter.create(TaskOwner.OCR, TaskKind.OCR) }
    DisposableEffect(reporter) { onDispose { reporter.remove() } }
    LaunchedEffect(controller.enabled,controller.progress) {
        val p=controller.progress
        val idle = !controller.enabled && p.done==0
        val status=if (!controller.enabled) TaskStatus.PAUSED else when(p.phase) {
            GalleryOcrPhase.WAITING_ACCESS, GalleryOcrPhase.WAITING_CATALOG, GalleryOcrPhase.WAITING_CHARGE, GalleryOcrPhase.WAITING_ENERGY, GalleryOcrPhase.WAITING_RESOURCE -> TaskStatus.WAITING
            GalleryOcrPhase.PAUSED -> TaskStatus.PAUSED
            GalleryOcrPhase.RUNNING -> TaskStatus.RUNNING
            GalleryOcrPhase.COMPLETE -> TaskStatus.COMPLETE
            GalleryOcrPhase.PARTIAL -> TaskStatus.PARTIAL
            GalleryOcrPhase.ERROR -> TaskStatus.FAILED
        }
        val wait=if(status!=TaskStatus.WAITING) null else when(p.phase) {
            GalleryOcrPhase.WAITING_ACCESS -> TaskWait.PERMISSION
            GalleryOcrPhase.WAITING_CATALOG -> TaskWait.CATALOG
            GalleryOcrPhase.WAITING_CHARGE -> TaskWait.CHARGING
            GalleryOcrPhase.WAITING_ENERGY -> TaskWait.ENERGY_SAVER
            GalleryOcrPhase.WAITING_RESOURCE -> TaskWait.RESOURCE
            else -> null
        }
        val commands=when { controller.enabled && !status.terminal -> setOf(TaskCommand.PAUSE); !controller.enabled && status==TaskStatus.PAUSED -> setOf(TaskCommand.RESUME); status in setOf(TaskStatus.FAILED,TaskStatus.PARTIAL) -> setOf(TaskCommand.RETRY); else -> emptySet() }
        reporter.report(status,files=countProgress(p.done,p.total),errors=p.failed+p.unverified,wait=wait,stage=TaskStage.SCANNING,commands=commands,idle=idle,
            historyEligible=p.historyEligible,onCommand={ action ->
            when(action) { TaskCommand.PAUSE -> if(controller.enabled)controller.toggle(); TaskCommand.RESUME -> if(!controller.enabled)controller.toggle(); TaskCommand.RETRY -> if(controller.progress.phase in setOf(GalleryOcrPhase.ERROR,GalleryOcrPhase.PARTIAL))controller.retry(); else -> Unit }
        })
    }
    LaunchedEffect(controller.enabled) { if (controller.enabled) liveEnsure() }
    LaunchedEffect(token,catalog,controller.enabled,controller.retryNonce,runReady) {
        val current = catalog
        fun active() = liveRunReady && token != null && liveToken === token && GalleryOcrIndex.invalidations.value == invalidation
        if(lastFence !== fence) {
            controller.progress = GalleryOcrProgress(phase=GalleryOcrPhase.WAITING_CATALOG)
            lastFence=fence
        }
        if (current == null || !active()) {
            controller.progress = controller.progress.copy(phase=GalleryOcrPhase.WAITING_CATALOG,historyEligible=false)
            return@LaunchedEffect
        }
        // Coalesce short MediaStore/catalogue bursts before opening a new
        // recognition session. Revocation still cancels immediately; never
        // keep processing on an unverified catalogue.
        if (controller.enabled) {
            controller.progress = controller.progress.copy(phase=GalleryOcrPhase.WAITING_CATALOG,historyEligible=false)
            delay(1_500L)
            if (!active()) return@LaunchedEffect
        }
        // A terminal result for exactly the same photo input needs no SQL
        // reconciliation, hashing or another recognition retry pass.
        if (controller.enabled) {
            settled.restore(token,controller.retryNonce,active())?.let {
                controller.progress = it
                return@LaunchedEffect
            }
        }
        val total = current.candidates.size
        val requestedRetry=controller.retryNonce
        val manualRetry=lastRetryNonce != requestedRetry
        if(manualRetry)retryBudget.reset()
        retryBudget.retain(current)
        val failed = linkedSetOf<String>()
        val ready = linkedSetOf<String>()
        val run=AppLog.newOperationId("ocr")
        val started=SystemClock.elapsedRealtime()
        var lastPhase:GalleryOcrPhase?=null
        var lastDone=0
        var lastAt=started
        var attemptedWork=false
        var previousReadFailures=emptySet<String>()
        fun publish(phase: GalleryOcrPhase) {
            // A restored partial result is still partial for search and UI.
            // Only a new real failure (or deliberate retry) creates a new
            // partial history event; an old skipped failure is not a new task.
            val historyEligible=phase==GalleryOcrPhase.ERROR || attemptedWork &&
                (phase!=GalleryOcrPhase.PARTIAL || manualRetry || failed.any { it !in previousReadFailures })
            controller.progress = GalleryOcrProgress(phase,ready.size,total,failed.size,current.unverified,historyEligible)
            val now=SystemClock.elapsedRealtime()
            if(historyEligible && (lastPhase!=phase||ready.size-lastDone>=128||now-lastAt>=15_000L)){
                AppLog.d("OCR","OCR_RUN session=$run phase=$phase indexed=${ready.size} total=$total failed=${failed.size} unverified=${current.unverified} reasons=${retryBudget.counts()} ms=${now-started}")
                lastPhase=phase;lastDone=ready.size;lastAt=now
            }
        }
        suspend fun awaitResources(): Boolean {
            while (active()) {
                currentCoroutineContext().ensureActive()
                if(liveInventoryBusy||liveScrolling||liveViewer) {
                    publish(if(liveInventoryBusy)GalleryOcrPhase.WAITING_CATALOG else GalleryOcrPhase.WAITING_RESOURCE)
                    delay(250L)
                    continue
                }
                val chargeOnly = controller.chargeOnly
                val reason = withContext(Dispatchers.IO) {
                    TaskHistoryStore.waitReason(context, chargeOnly) ?: if (GalleryOcrResourcePolicy.memoryPressure(context)) TaskWait.RESOURCE else null
                }
                if (!active()) return false
                if (reason == null) return true
                publish(when (reason) {
                    TaskWait.CHARGING -> GalleryOcrPhase.WAITING_CHARGE
                    TaskWait.RESOURCE -> GalleryOcrPhase.WAITING_RESOURCE
                    else -> GalleryOcrPhase.WAITING_ENERGY
                })
                delay(2000)
            }
            return false
        }
        try {
            if (!controller.enabled && !store.exists()) { publish(GalleryOcrPhase.PAUSED); return@LaunchedEffect }
            // Do not start a full database reconciliation while the foreground
            // gallery is still preparing its catalog; keep the durable checkpoints.
            while(controller.enabled&&(liveInventoryBusy||liveScrolling||liveViewer)&&active()) {
                publish(if(liveInventoryBusy)GalleryOcrPhase.WAITING_CATALOG else GalleryOcrPhase.WAITING_RESOURCE)
                delay(250L)
            }
            if(!active())return@LaunchedEffect
            ready.addAll(store.reconcile(current,epoch,::active))
            if (!active()) return@LaunchedEffect
            val persistedFailures=store.readFailures(current,epoch,::active,reset=manualRetry)
            if(!active())return@LaunchedEffect
            lastRetryNonce=requestedRetry
            previousReadFailures=persistedFailures.keys
            persistedFailures.forEach { (key,attempts) ->
                current.byKey[key]?.let { retryBudget.restoreReadFailure(it,attempts) }
            }
            ready.forEach(retryBudget::clear)
            failed += current.candidates.filter { it.key !in ready && !retryBudget.canTry(it) }.map { it.key }
            controller.revision++
            if (!controller.enabled) { publish(GalleryOcrPhase.PAUSED); return@LaunchedEffect }
            for (batch in current.candidates.filterNot { it.key in ready || it.key in failed }.chunked(GalleryOcrPolicy.CHECKPOINT_BATCH)) {
                currentCoroutineContext().ensureActive()
                if (!active()) return@LaunchedEffect
                if (!awaitResources()) return@LaunchedEffect
                attemptedWork=true
                publish(GalleryOcrPhase.RUNNING)
                val verified = liveValidate(batch.map { it.ref.key }).associateBy { it.key }
                val recognized = mutableListOf<Pair<GalleryOcrCandidate,String>>()
                for (candidate in batch) {
                    currentCoroutineContext().ensureActive()
                    if (!active()) return@LaunchedEffect
                    delay(GalleryOcrResourcePolicy.interFileDelayMs(liveViewer, liveScrolling))
                    if (!awaitResources()) return@LaunchedEffect
                    publish(GalleryOcrPhase.RUNNING)
                    try {
                        if (verified[candidate.ref.key]?.let(candidate::same) != true ||
                            !candidate.admitted(context,epoch)) {
                            retryBudget.record(candidate,OcrFailureReason.VALIDATION)
                            failed += candidate.key; continue
                        }
                        if (!candidate.stillSame(context)) {
                            retryBudget.record(candidate,OcrFailureReason.SOURCE_CHANGED)
                            failed += candidate.key; continue
                        }
                        val body = GalleryOcrReader.read(context,candidate)
                        if (!active()) return@LaunchedEffect
                        if (candidate.admitted(context,epoch) && candidate.stillSame(context))
                            recognized += candidate to body else {
                            retryBudget.record(candidate,OcrFailureReason.SOURCE_CHANGED)
                            failed += candidate.key
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: SecurityException) {
                        if (!active()) return@LaunchedEffect
                        retryBudget.record(candidate,OcrFailureReason.VALIDATION)
                        failed += candidate.key
                    }
                    catch (failure: GalleryOcrReadException) {
                        if (!active()) return@LaunchedEffect
                        retryBudget.record(candidate,OcrFailureReason.READ)
                        val attempts=store.recordReadFailure(candidate,epoch,stage=failure.stage,active=::active)
                        retryBudget.restoreReadFailure(candidate,attempts)
                        failed += candidate.key
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!active()) return@LaunchedEffect
                val final = liveValidate(recognized.map { it.first.ref.key }).associateBy { it.key }
                val safe = recognized.filter { (candidate, _) ->
                    final[candidate.ref.key]?.let(candidate::same) == true && candidate.stillSame(context)
                }
                val written = store.checkpoint(safe,epoch,::active)
                if (!active()) return@LaunchedEffect
                batch.filter { it.key !in written && it.key !in failed }.forEach {
                    retryBudget.record(it,OcrFailureReason.CHECKPOINT)
                    failed += it.key
                }
                written.forEach(retryBudget::clear)
                ready.addAll(written)
                controller.revision++
                publish(GalleryOcrPhase.RUNNING)
                delay(40)
            }
            publish(if (failed.isEmpty() && current.unverified == 0) GalleryOcrPhase.COMPLETE else GalleryOcrPhase.PARTIAL)
            if (active() && token != null) settled.remember(token,controller.retryNonce,controller.progress)
        } catch (cancelled: CancellationException) {
            if (attemptedWork) AppLog.d("OCR","OCR_RUN session=$run phase=CANCELLED ms=${SystemClock.elapsedRealtime()-started}")
            throw cancelled
        }
        catch (_: Exception) { if (active()) publish(GalleryOcrPhase.ERROR) }
    }
    return controller
}

/** Search affordance only; the existing controller owns execution. */
@Composable
internal fun GalleryOcrIndicator(controller: GalleryOcrController, onOpen:()->Unit) {
    val p=controller.progress
    if(p.complete)return
    val fraction=p.fraction
    val tint=MaterialTheme.colorScheme.primary
    Box(Modifier.size(48.dp).clickable(role=Role.Button,onClickLabel="Открыть задачу распознавания текста",onClick=onOpen),
        contentAlignment=Alignment.Center) {
        if(fraction!=null) {
            CircularProgressIndicator(progress={fraction},modifier=Modifier.size(32.dp),color=tint,
                trackColor=MaterialTheme.colorScheme.outlineVariant,strokeWidth=2.dp)
            Text((fraction*100).toInt().toString()+"%",style=MaterialTheme.typography.labelSmall,
                color=tint,fontWeight=FontWeight.SemiBold)
        } else Icon(Icons.Rounded.Info,"Индекс текста не готов",tint=tint)
    }
}
@Composable
internal fun GalleryOcrNotice(controller: GalleryOcrController,modifier:Modifier=Modifier) {
    val p=controller.progress
    if(p.complete)return
    val status=when {
        !controller.enabled->"Индексация приостановлена или не запущена."
        p.phase==GalleryOcrPhase.WAITING_CHARGE->"Ожидание зарядки."
        p.phase==GalleryOcrPhase.WAITING_ENERGY->"Ожидание отключения энергосбережения."
        p.phase==GalleryOcrPhase.WAITING_RESOURCE->"Ожидание освобождения ресурсов."
        p.phase==GalleryOcrPhase.WAITING_ACCESS->"Ожидание доступа."
        p.phase==GalleryOcrPhase.WAITING_CATALOG->"Подготовка медиатеки."
        p.phase==GalleryOcrPhase.ERROR->"Ошибка индексации."
        p.phase==GalleryOcrPhase.PARTIAL->"Индекс готов частично."
        else->"Индексация текста."
    }
    Text(status+" Поиск по тексту пока доступен не для всех фото.",modifier,
        style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable
internal fun OcrTaskChargeSetting(controller:GalleryOcrController,modifier:Modifier=Modifier) {
    Row(modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("OCR только при зарядке",style=MaterialTheme.typography.bodyMedium)
            Text("Условие фоновой индексации",
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked=controller.chargeOnly,onCheckedChange=controller::updateChargeOnly)
    }
}
