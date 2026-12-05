package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PrivateMoveBatchTest {
    @Test fun overlappingOwnersKeepScansHeldUntilTheLastOwnerFinishes() = runBlocking {
        val batch = PrivateMoveBatch()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val a = launch(start = CoroutineStart.UNDISPATCHED) { batch.run { first.await() } }
        val b = launch(start = CoroutineStart.UNDISPATCHED) { batch.run { second.await() } }
        assertEquals(2, batch.active.value)
        first.complete(Unit); a.join()
        assertEquals(1, batch.active.value)
        second.complete(Unit); b.join()
        assertEquals(0, batch.active.value)
    }

    @Test fun failureAndCancellationAlwaysReleaseTheScanHold() = runBlocking {
        val batch = PrivateMoveBatch()
        val failed = runCatching { batch.run<Unit> { assertEquals(1, batch.active.value); error("copy failed") } }
        assertTrue(failed.isFailure)
        assertEquals(0, batch.active.value)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { batch.run { awaitCancellation() } }
        assertEquals(1, batch.active.value)
        job.cancelAndJoin()
        assertEquals(0, batch.active.value)
    }
}
