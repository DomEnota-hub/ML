package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import org.junit.Assert.*
import org.junit.Test

class LibraryPrivateMoveRefreshTest {
    @Test fun privateBatchInvalidationDropsRowsAndAliasesUntilFreshProviderValidation() {
        val row = DownloadEntity("id", "device", "photo.jpg", MediaType.PHOTO,
            DownloadState.COMPLETED, "content://media/1", null, 0)
        val old = PhoneLibraryState(items = listOf(row), loaded = true, complete = true,
            requiresValidation = false, identities = mapOf("id" to setOf("physical-alias")),
            fingerprints = mapOf("id" to "old-hash"), accessEpoch = 4, revision = 9)
        val revoked = privateMoveInvalidatedPhoneState(old, 5)
        assertTrue(revoked.items.isEmpty())
        assertTrue(revoked.identities.isEmpty())
        assertTrue(revoked.fingerprints.isEmpty())
        assertFalse(revoked.loaded)
        assertFalse(revoked.complete)
        assertTrue(revoked.requiresValidation)
        assertTrue(revoked.loading)
        assertEquals(5L, revoked.accessEpoch)
        assertEquals(10L, revoked.revision)
    }

    @Test fun lateProviderResultsStayRevokedAfterTheBatchHasEnded() {
        assertFalse(privateMoveAllowsPhonePublication(true, 4, 4))
        assertFalse(privateMoveAllowsPhonePublication(false, 5, 4))
        assertTrue(privateMoveAllowsPhonePublication(false, 5, 5))
    }
}
