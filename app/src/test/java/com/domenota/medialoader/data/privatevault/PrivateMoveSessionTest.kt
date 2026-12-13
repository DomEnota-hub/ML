package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test

class PrivateMoveSessionTest {
    @Test fun consecutiveGroupsCompleteAndOldResultCannotConsumeNewResult() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val moved = mutableListOf<String>()
            val session = PrivateMoveSession(owner) { id, _ -> moved += id }
            assertTrue(session.start(listOf("a", "b")))
            val firstRevision = session.state.value.revision
            assertFalse(session.state.value.busy)
            session.consume(firstRevision)
            assertTrue(session.start(listOf("c", "d")))
            assertFalse(session.state.value.busy)
            assertEquals(listOf("a", "b", "c", "d"), moved)
            assertEquals(firstRevision + 1, session.state.value.revision)
            session.consume(firstRevision)
            assertEquals(2, session.state.value.result?.succeeded)
        } finally { owner.cancel() }
    }

    @Test fun failedFileDoesNotLeaveNextGroupBlocked() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val moved = mutableListOf<String>()
            val session = PrivateMoveSession(owner) { id, _ -> if (id == "bad") error("Unreadable file") else moved += id }
            assertTrue(session.start(listOf("bad")))
            assertFalse(session.state.value.busy)
            assertEquals(1, session.state.value.result?.failed)
            assertFalse(session.progress.value.currentCompleted)
            assertEquals(0, session.progress.value.lastCompletedFile)
            assertTrue(session.start(listOf("good")))
            assertEquals(listOf("good"), moved)
            assertEquals(1, session.state.value.result?.succeeded)
        } finally { owner.cancel() }
    }

    @Test fun transferSurvivesUiObserverRecreationAndIsNotStartedTwice() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val release = CompletableDeferred<Unit>()
            val moved = mutableListOf<String>()
            val session = PrivateMoveSession(owner) { id, _ -> release.await(); moved += id }
            assertTrue(session.start(listOf("a", "b")))
            val ui = launch(start = CoroutineStart.UNDISPATCHED) { session.state.collect {} }
            ui.cancelAndJoin()
            assertTrue(session.state.value.busy)
            assertFalse(session.start(listOf("a", "b")))
            release.complete(Unit)
            yield()
            assertEquals(listOf("a", "b"), moved)
            assertFalse(session.state.value.busy)
            assertEquals(2, session.state.value.result?.succeeded)
            val revision = session.state.value.revision
            session.consume(revision)
            assertNull(session.state.value.result)
        } finally { owner.cancel() }
    }

    @Test fun partialBatchPublishesFileProgressWithoutRepublishingWholeAppState() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val batch = PrivateMoveBatch()
            val release = CompletableDeferred<Unit>()
            var metrics: PrivateMoveMetrics? = null
            val session = PrivateMoveSession(owner, { action -> batch.run(action) }, { metrics = it }) { id, phase ->
                assertEquals(1, batch.active.value)
                phase(PrivateMovePhase.COPY)
                if (id == "bad") error("Cannot copy")
                if (id == "last") release.await()
                phase(PrivateMovePhase.VERIFY)
                phase(PrivateMovePhase.PRIVACY)
                phase(PrivateMovePhase.COMMIT)
                phase(PrivateMovePhase.DELETE)
            }
            var emissions = 0
            val observer = owner.launch { session.state.collect { emissions++ } }
            session.start(listOf("ok", "bad", "last", "ok"))
            assertEquals(3, session.progress.value.total)
            assertEquals(2, session.progress.value.processed)
            assertEquals(1, session.progress.value.failed)
            assertEquals(3, session.progress.value.current)
            assertEquals(PrivateMovePhase.COPY, session.progress.value.phase)
            // The failed second file and the next start must not erase file one's success.
            assertEquals(1, session.progress.value.lastCompletedFile)
            assertFalse(session.progress.value.currentCompleted)
            assertTrue(session.state.value.busy)
            release.complete(Unit); yield()
            assertFalse(session.state.value.busy)
            assertEquals(2, session.state.value.result?.succeeded)
            assertEquals(1, session.state.value.result?.failed)
            assertEquals(3, session.progress.value.processed)
            assertEquals(3, session.progress.value.lastCompletedFile)
            assertTrue(session.progress.value.currentCompleted)
            assertEquals(0, batch.active.value)
            assertEquals(3, metrics?.processed)
            assertTrue(metrics!!.phaseMillis.values.all { it >= 0 })
            assertTrue("phase updates must stay out of root app state", emissions <= 4)
            observer.cancel()
        } finally { owner.cancel() }
    }

    @Test fun cancelledCopyDoesNotCountAsCompletedOrKeepTheBatchHeld() = runBlocking {
        val ownerJob = SupervisorJob()
        val owner = CoroutineScope(ownerJob + Dispatchers.Unconfined)
        val batch = PrivateMoveBatch()
        val session = PrivateMoveSession(owner, { action -> batch.run(action) }) { _, phase ->
            phase(PrivateMovePhase.COPY); awaitCancellation()
        }
        session.start(listOf("copy"))
        assertEquals(1, batch.active.value)
        ownerJob.cancelAndJoin()
        assertEquals(0, batch.active.value)
        assertFalse(session.state.value.busy)
        assertNull(session.state.value.result)
        assertEquals(0, session.progress.value.processed)
        assertEquals(0, session.progress.value.lastCompletedFile)

        val closedOwner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        closedOwner.cancel()
        val cancelledBeforeStart = PrivateMoveSession(closedOwner) { _, _ ->
            error("Cancelled scope must not move files")
        }
        assertTrue(cancelledBeforeStart.start(listOf("not-started")))
        assertFalse(cancelledBeforeStart.state.value.busy)
        assertNull(cancelledBeforeStart.state.value.result)
        assertEquals(0, cancelledBeforeStart.progress.value.processed)
    }
}
