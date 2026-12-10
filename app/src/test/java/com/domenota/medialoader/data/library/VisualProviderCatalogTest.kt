package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VisualProviderCatalogTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val firstStamp = PhoneStoreStamp("external_primary:v1", "external_primary:6")

    private fun row(volume: String, kind: MediaType = MediaType.PHOTO): DownloadEntity {
        val path = if (kind == MediaType.VIDEO) "video" else "images"
        val uri = "content://media/$volume/$path/media/42"
        return DownloadEntity(
            "phone:${if (kind == MediaType.VIDEO) "video" else "image"}:42", "device",
            "$volume.$path", kind, DownloadState.COMPLETED, uri, 12L, 123L,
            previewUrl = uri, groupId = "Camera", bulkMediaKey = "1",
            durationMs = if (kind == MediaType.VIDEO) 10_000L else null
        )
    }

    private fun snapshot(vararg rows: DownloadEntity): PhoneMediaSnapshot =
        PhoneMediaSnapshot(
            rows.sortedWith(compareByDescending<DownloadEntity> { it.createdAtEpochMillis }
                .thenBy { it.id }.thenBy { it.savedUri }),
            rows.associate { requireNotNull(it.savedUri) to setOf("uri:${it.savedUri}") },
            rows.associate { requireNotNull(it.savedUri) to "fingerprint:${it.originalName}" }
        )

    @Test fun exactGenerationAndAccessRoundTripWithCollidingLegacyIds() = runBlocking {
        val original = snapshot(row("external_primary"), row("sdcard"), row("external_primary", MediaType.VIDEO))
        assertTrue(VisualProviderCatalog(context).replace("full", "deny-a", firstStamp, original) { true })
        val reopened = VisualProviderCatalog(context)
        assertEquals(original, reopened.read("full", "deny-a", firstStamp)?.snapshot)
        assertNull(reopened.read("selected", "deny-a", firstStamp))
        assertNull(reopened.read("full", "deny-b", firstStamp))
        assertNull(reopened.read("full", "deny-a", firstStamp.copy(generation = null)))
        assertNull(reopened.read("full", "deny-a", firstStamp.copy(generation = "external_primary:7")))
        assertNull(reopened.read("full", "deny-a", firstStamp.copy(versions = "external_primary:v2")))
    }

    @Test fun reconciliationSeedRequiresSameVersionScopeAndMonotonicGeneration() = runBlocking {
        val catalog = VisualProviderCatalog(context)
        val original = snapshot(row("external_primary"))
        assertTrue(catalog.replace("full", "deny-a", firstStamp, original) { true })
        val newer = firstStamp.copy(generation = "external_primary:7")
        assertNull(catalog.read("full", "deny-a", newer))
        assertEquals(CachedPhoneLibrary(original, firstStamp), catalog.readForReconciliation("full", "deny-a", newer))
        assertNull(catalog.readForReconciliation("partial", "deny-a", newer))
        assertNull(catalog.readForReconciliation("full", "deny-b", newer))
        assertNull(catalog.readForReconciliation("full", "deny-a", newer.copy(versions = "external_primary:v2")))
        assertNull(catalog.readForReconciliation("full", "deny-a", newer.copy(generation = "external_primary:5")))
        assertNull(catalog.readForReconciliation("full", "deny-a", newer.copy(generation = "external_primary:7|sdcard:3")))
    }

    @Test fun addressedReadUsesFullLocatorAndCannotQualifyAsCompleteInventory() = runBlocking {
        val catalog = VisualProviderCatalog(context)
        val requested = row("external_primary", MediaType.VIDEO)
        val original = snapshot(row("external_primary"), row("sdcard", MediaType.VIDEO), requested)
        assertTrue(catalog.replace("full", "deny-a", firstStamp, original) { true })
        val addresses = setOf(requireNotNull(requested.savedUri), "content://media/sdcard/video/media/7")
        assertEquals(CachedPhoneLibrary(snapshot(requested), firstStamp, complete = false),
            catalog.readAddresses("full", "deny-a", firstStamp, addresses))
        assertNull(catalog.readAddresses("full", "deny-a", firstStamp.copy(generation = "external_primary:7"), addresses))
    }

    @Test fun rollbackOnLostAdmissionThenCommitChangeAndDeletion() = runBlocking {
        val original = snapshot(row("external_primary"), row("sdcard"))
        val next = snapshot(row("external_primary").copy(originalName = "edited.jpg"), row("sdcard", MediaType.VIDEO))
        val nextStamp = firstStamp.copy(generation = "external_primary:7")
        val catalog = VisualProviderCatalog(context)
        assertTrue(catalog.replace("full", "deny-a", firstStamp, original) { true })
        var checks = 0
        assertFalse(catalog.replace("full", "deny-a", nextStamp, next) { ++checks == 1 })
        assertEquals(original, catalog.read("full", "deny-a", firstStamp)?.snapshot)
        assertNull(catalog.read("full", "deny-a", nextStamp))
        assertTrue(catalog.replace("full", "deny-a", nextStamp, next) { true })
        assertNull(catalog.read("full", "deny-a", firstStamp))
        assertEquals(next, catalog.read("full", "deny-a", nextStamp)?.snapshot)
        GalleryStartupCatalog.clear(context)
        assertNull(catalog.read("full", "deny-a", nextStamp))
    }

    @Test fun rejectsIncompleteStampDuplicateAddressAndPrivateRows() = runBlocking {
        val catalog = VisualProviderCatalog(context)
        val public = row("external_primary")
        assertFalse(catalog.replace("full", "deny-a", firstStamp.copy(generation = null), snapshot(public)) { true })
        assertFalse(catalog.replace("full", "deny-a", firstStamp, snapshot(public, public.copy(id = "different"))) { true })
        assertFalse(catalog.replace("full", "deny-a", firstStamp, snapshot(public.copy(isPrivate = true))) { true })
        assertNull(catalog.read("full", "deny-a", firstStamp))
    }
    @Test fun addressedDeltaRequiresExactBaselineAndRollsBackRowsCountsAndStamp() = runBlocking {
        val catalog = VisualProviderCatalog(context)
        val retained = row("external_primary")
        val removed = row("sdcard")
        val edited = row("external_primary", MediaType.VIDEO)
        val fresh = row("sdcard", MediaType.VIDEO)
        val original = snapshot(retained, removed, edited)
        val changes = snapshot(edited.copy(originalName = "renamed.mp4"), fresh)
        val next = snapshot(retained, changes.items[0], changes.items[1])
        val after = firstStamp.copy(generation = "external_primary:7")
        assertTrue(catalog.replace("full", "deny-a", firstStamp, original) { true })
        val deletion = setOf(requireNotNull(removed.savedUri))
        assertFalse(catalog.applyDelta("full", "deny-a", after, after, 3, changes, deletion) { true })
        assertFalse(catalog.applyDelta("full", "deny-b", firstStamp, after, 3, changes, deletion) { true })
        assertFalse(catalog.applyDelta("partial", "deny-a", firstStamp, after, 3, changes, deletion) { true })
        assertFalse(catalog.applyDelta("full", "deny-a", firstStamp, after.copy(versions = "v2"), 3, changes, deletion) { true })
        assertFalse(catalog.applyDelta("full", "deny-a", firstStamp, after.copy(generation = "external_primary:5"), 3, changes, deletion) { true })
        assertFalse(catalog.applyDelta("full", "deny-a", firstStamp, after, 2, changes, deletion) { true })
        var checks = 0
        assertFalse(catalog.applyDelta("full", "deny-a", firstStamp, after, 3, changes, deletion) { ++checks == 1 })
        assertEquals(original, catalog.read("full", "deny-a", firstStamp)?.snapshot)
        assertNull(catalog.read("full", "deny-a", after))
        assertTrue(catalog.applyDelta("full", "deny-a", firstStamp, after, 3, changes, deletion) { true })
        assertEquals(next, catalog.read("full", "deny-a", after)?.snapshot)
        assertNull(catalog.read("full", "deny-a", firstStamp))
        val finalStamp = after.copy(generation = "external_primary:8")
        assertTrue(catalog.applyDelta("full", "deny-a", after, finalStamp, 3, snapshot(),
            next.items.mapNotNull { it.savedUri }.toSet()) { true })
        assertEquals(snapshot(), catalog.read("full", "deny-a", finalStamp)?.snapshot)
    }

}
