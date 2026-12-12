package com.domenota.medialoader.data.privatevault

import com.domenota.medialoader.data.catalog.FileBatchResult
import com.domenota.medialoader.data.catalog.runFileBatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class PrivateMoveStatus(val busy: Boolean = false, val result: FileBatchResult? = null, val revision: Long = 0L)

/** Owned by the ViewModel, independently of any screen's collection/composition lifecycle. */
class PrivateMoveSession(private val scope: CoroutineScope,
    private val runBatch: suspend (suspend () -> Unit) -> Unit = { it() },
    private val onFinished: (PrivateMoveMetrics) -> Unit = {},
    private val move: suspend (String, (PrivateMovePhase) -> Unit) -> Unit,
) {
    private val mutableState = MutableStateFlow(PrivateMoveStatus())
    val state = mutableState.asStateFlow()
    private val mutableProgress = MutableStateFlow(PrivateMoveProgress())
    val progress = mutableProgress.asStateFlow()
    fun start(ids: List<String>): Boolean {
        if (mutableState.value.busy || ids.isEmpty()) return false
        val targets = ids.distinct()
        val run = mutableProgress.value.run + 1
        mutableProgress.value = PrivateMoveProgress(run = run, total = targets.size)
        mutableState.value = mutableState.value.copy(busy = true, result = null)
        scope.launch {
            val timings = LongArray(PrivateMovePhase.entries.size)
            var currentId=""
            val operation=privateDiagnosticSession.newOperation("batch")
            privateDiagnosticSession.technical(operation,"BEGIN","ids=${targets.joinToString()} total=${targets.size} trigger=selection")
            var phase = PrivateMovePhase.WAITING
            var since = System.nanoTime()
            fun enter(next: PrivateMovePhase) {
                val now = System.nanoTime()
                val elapsed=(now-since).coerceAtLeast(0)
                timings[phase.ordinal] += elapsed
                privateDiagnosticSession.record(PrivateDiagnosticEvent.MOVE_PHASE,phase,
                    mutableProgress.value.current,elapsed/1_000_000)
                privateDiagnosticSession.technical(operation,"PHASE_END","id=$currentId phase=$phase next=$next elapsedMs=${elapsed/1_000_000}")
                since = now; phase = next
                mutableProgress.update { it.copy(phase = next) }
            }
            try {
                var result: FileBatchResult? = null
                runBatch {
                    result = runFileBatch(targets) { id ->
                        currentId=id
                        mutableProgress.update { it.copy(current = it.processed + 1, phase = PrivateMovePhase.WAITING, currentCompleted = false) }
                        enter(PrivateMovePhase.WAITING)
                        try {
                            move(id, ::enter)
                            mutableProgress.update { it.copy(processed = it.processed + 1, currentCompleted = true,
                                lastCompletedFile = it.current) }
                        } catch (cancelled: CancellationException) {
                            privateDiagnosticSession.technical(operation,"CANCELLED","id=$id phase=$phase",cancelled)
                            throw cancelled
                        }
                        catch (error: Exception) {
                            privateDiagnosticSession.technical(operation,"FILE_ERROR","id=$id phase=$phase",error)
                            mutableProgress.update { it.copy(processed = it.processed + 1, failed = it.failed + 1, currentCompleted = false) }
                            throw error
                        }
                    }
                }
                mutableState.value = mutableState.value.copy(result = result, revision = mutableState.value.revision + 1)
            } finally {
                timings[phase.ordinal] += (System.nanoTime() - since).coerceAtLeast(0)
                val status = mutableProgress.value
                privateDiagnosticSession.technical(operation,"END","total=${status.total} processed=${status.processed} failed=${status.failed} elapsedMs=${timings.sum()/1_000_000}")
                privateDiagnosticSession.record(PrivateDiagnosticEvent.MOVE_FINISHED,phase,status.processed,
                    timings.sum()/1_000_000,status.failed>0)
                try { onFinished(PrivateMoveMetrics(status.total, status.processed, status.failed,
                    PrivateMovePhase.entries.associateWith { timings[it.ordinal] / 1_000_000 })) }
                catch (_: Exception) { /* Diagnostics must not strand a completed private operation. */ }
            }
        }.invokeOnCompletion {
            // Completion also runs when a cancelled owner prevents the body
            // from ever starting, or when diagnostic setup/finalization fails.
            // Keep the reservation until completion so no later run can be
            // cleared by an earlier job's completion callback.
            mutableState.update { it.copy(busy = false) }
        }
        return true
    }
    fun consume(revision: Long) {
        if (mutableState.value.revision == revision) mutableState.value = mutableState.value.copy(result = null)
    }
}
