package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.ui.screens.gallery.GalleryViewerState
import com.domenota.medialoader.data.library.LibraryMediaRef
import org.junit.Assert.*
import org.junit.Test

class GalleryViewerStateTest {
    @Test fun restoredPhoneAliasResolvesButPendingPrivateAliasIsBlockedImmediately() {
        val app = row("download", MediaType.PHOTO)
        val ref = LibraryMediaRef("download", setOf("download", "phone:photo:42", "physical:42"), app, "download")
        assertEquals(setOf("download", "phone:photo:42"), GalleryViewerState.publicCandidates(listOf(ref), emptySet()).map { it.id }.toSet())
        assertTrue(GalleryViewerState.publicCandidates(listOf(ref), setOf("physical:42")).isEmpty())
        assertTrue(GalleryViewerState.publicCandidates(listOf(ref), null).isEmpty())
    }
    @Test fun downloaderSnapshotAliasesResolveOnlyThroughValidatedPublicReferences() {
        val ref = LibraryMediaRef("canonical", setOf("canonical", "download-alias", "physical:42"),
            row("canonical", MediaType.PHOTO), "canonical")
        val routes = setOf("download-alias", "unknown")
        assertEquals(setOf("canonical", "download-alias"),
            GalleryViewerState.publicCandidates(listOf(ref), emptySet(), routes).map { it.id }.toSet())
        assertTrue(GalleryViewerState.publicCandidates(listOf(ref), setOf("physical:42"), routes).isEmpty())
        assertTrue(GalleryViewerState.publicCandidates(listOf(ref), null, routes).isEmpty())
    }
    @Test fun alreadyUnifiedPublicIndexNeedsNoSecondMergeOnViewerThreadAndStillFailsClosed() {
        val app = row("download", MediaType.VIDEO)
        val download = LibraryMediaRef("download",
            setOf("download", "phone:video:42", "physical:42"), app, "download")
        val samePhoneFile = LibraryMediaRef("phone:video:42",
            setOf("phone:video:42", "physical:42"),
            app.copy(id = "phone:video:42"), null)
        val unified = com.domenota.medialoader.data.library.UnifiedMediaLibrary.merge(
            listOf(download, samePhoneFile), emptyList(), emptySet())
        assertEquals(1, unified.size)
        val ids = setOf("download", "phone:video:42")
        assertEquals(
            GalleryViewerState.publicCandidates(unified, emptySet(), ids),
            GalleryViewerState.publicCandidatesFromUnified(unified, emptySet(), ids))
        assertEquals(ids, GalleryViewerState.publicCandidatesFromUnified(
            unified, emptySet(), ids).map { it.id }.toSet())
        assertTrue(GalleryViewerState.publicCandidatesFromUnified(
            unified, setOf("physical:42"), ids).isEmpty())
        assertTrue(GalleryViewerState.publicCandidatesFromUnified(
            unified, null, ids).isEmpty())
        assertTrue(GalleryViewerState.publicCandidatesFromUnified(
            unified.map { it.copy(item = it.item.copy(hidden = true)) },
            emptySet(), ids).isEmpty())
    }

    private fun row(id: String, type: MediaType) = DownloadEntity(id, "device", id, type,
        DownloadState.COMPLETED, "content://media/$id", null, 0)

    @Test fun queueKeepsVisibleMixedOrderAndNeverCrossesIntoPrivateOrMissingMedia() {
        val rows = listOf(row("photo1", MediaType.PHOTO), row("video", MediaType.VIDEO), row("photo2", MediaType.PHOTO),
            row("private", MediaType.PHOTO).copy(isPrivate = true), row("audio", MediaType.AUDIO))
        val ids = listOf("photo2", "private", "video", "missing", "photo1", "audio", "video")
        assertEquals(listOf("photo2", "video", "photo1"), GalleryViewerState.queue(ids, rows).map { it.id })
    }

    @Test fun deletedCurrentItemChoosesNextThenPreviousWithoutWrapping() {
        val ids = listOf("first", "middle", "last")
        assertEquals("last", GalleryViewerState.neighbor("middle", ids, setOf("first", "last")))
        assertEquals("first", GalleryViewerState.neighbor("last", ids, setOf("first")))
        assertNull(GalleryViewerState.neighbor("first", ids, emptySet()))
    }

    @Test fun missingRequestedVideoNeverResolvesToNeighborOrRecycledUri() {
        val a = row("a", MediaType.VIDEO)
        val b = row("b", MediaType.VIDEO)
        assertNull(GalleryViewerState.exactItem(a.id, a.savedUri, listOf(b)))
        assertNull(GalleryViewerState.exactItem(a.id, a.savedUri, listOf(b, a.copy(savedUri = b.savedUri))))
        assertEquals(a, GalleryViewerState.exactItem(a.id, a.savedUri, listOf(b, a)))
        // A deletion result belongs to one viewer and one exact selected file.
        val deletion = GalleryViewerState.DeletionOrigin("viewer-a", a.id, requireNotNull(a.savedUri))
        assertTrue(deletion.matches("viewer-a", a.id, a.savedUri))
        assertTrue(deletion.matches("viewer-a", a.id, null))
        assertFalse(deletion.matches("viewer-b", a.id, a.savedUri))
        assertFalse(deletion.matches("viewer-a", b.id, b.savedUri))
        assertFalse(deletion.matches("viewer-a", a.id, b.savedUri))
        assertFalse(deletion.matches("viewer-a", null, a.savedUri))
    }
    @Test fun newlyDownloadedRowCanBeOpenedWithoutIndexButNotAfterPrivacyOrIdentityChange() {
        val a = row("a", MediaType.VIDEO)
        val ref = LibraryMediaRef(a.id, setOf(a.id, "physical:a"), a, a.id)
        assertEquals(a, GalleryViewerState.addressedPublic(a, ref, emptySet()))
        assertNull(GalleryViewerState.addressedPublic(a, ref, null))
        assertNull(GalleryViewerState.addressedPublic(a, ref, setOf("physical:a")))
        assertNull(GalleryViewerState.addressedPublic(a.copy(savedUri = "content://media/other"), ref, emptySet()))
        assertNull(GalleryViewerState.addressedPublic(a.copy(isPrivate = true), ref, emptySet()))
        assertNull(GalleryViewerState.addressedPublic(a.copy(hidden = true), ref, emptySet()))
    }

    @Test fun queueRebindKeepsOnlyTheExactStillAuthorizedPlayingVideo() {
        val video = row("playing", MediaType.VIDEO)
        val other = row("other", MediaType.PHOTO)
        val existing = listOf(video, other)
        assertTrue(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, existing))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 1, existing))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, listOf(video.copy(savedUri="content://media/changed"))))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, listOf(video.copy(hidden=true))))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, listOf(video.copy(isPrivate=true))))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, listOf(video.copy(state=DownloadState.FAILED))))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, listOf(video.copy(mediaType=MediaType.PHOTO))))
        assertFalse(GalleryViewerState.canRetainCurrentVideoOnQueueRebind(
            "playing", video.savedUri, false, 0, emptyList()))
    }

    @Test fun tentativeSwipeRetainsExactSettledVideoUntilAnotherPageActuallySettles() {
        assertTrue(GalleryViewerState.canCreateVideo(1, 1, false))
        assertTrue(GalleryViewerState.canCreateVideo(1, 1, true))
        assertFalse(GalleryViewerState.canCreateVideo(1, 2, false))
        assertFalse(GalleryViewerState.canCreateVideo(1, 2, true))
    }
}
