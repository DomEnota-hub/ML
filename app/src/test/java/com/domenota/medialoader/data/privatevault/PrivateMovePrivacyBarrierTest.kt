package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class PrivateMovePrivacyBarrierTest {
    @Test fun providerCannotReadUntilTheLastCommittedPrivateIdIsObserved() = runBlocking {
        val observed = MutableStateFlow<Set<String>?>(null)
        val read = async(start = CoroutineStart.UNDISPATCHED) { awaitPrivateMovePrivacy(setOf("a", "b"), observed) }
        try {
            assertFalse(read.isCompleted)
            observed.value = setOf("a"); yield()
            assertFalse(read.isCompleted)
            observed.value = setOf("a", "b", "physical-alias")
            assertEquals(setOf("a", "b", "physical-alias"), read.await())
        } finally { read.cancelAndJoin() }
    }

    @Test fun cancelledWaitDoesNotBlockAFreshReadAfterRestore() = runBlocking {
        val observed = MutableStateFlow<Set<String>?>(emptySet())
        val stale = launch(start = CoroutineStart.UNDISPATCHED) { awaitPrivateMovePrivacy(setOf("restored"), observed) }
        try { assertTrue(stale.isActive) } finally { stale.cancelAndJoin() }
        assertEquals(emptySet<String>(), awaitPrivateMovePrivacy(emptySet(), observed))
    }
}
