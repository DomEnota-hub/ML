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
        val other = row("other", MediaType.VIDEO)
        val selected = GalleryViewerState.Selection.of(video)
        fun present(row: DownloadEntity, synced: Boolean, page: Int, settled: Int) =
            GalleryViewerState.canPresentSelectedVideo(selected, row, synced, page, settled, false)
        assertTrue(present(video, true, 0, 0))
        assertTrue(present(video, false, 1, 0)) // exact source moved; keep it during rebind
        assertFalse(present(other, false, 0, 0))
        assertFalse(present(other, true, 0, 0)) // a settled numeric index is not admission
        assertFalse(present(video, true, 1, 0))
        for (invalid in listOf(video.copy(savedUri="content://media/changed"), video.copy(hidden=true),
            video.copy(isPrivate=true), video.copy(state=DownloadState.FAILED), video.copy(mediaType=MediaType.PHOTO))) {
            assertFalse(present(invalid, false, 0, 0))
            assertFalse(present(invalid, true, 0, 0))
        }
        assertFalse(GalleryViewerState.canPresentSelectedVideo(null, video, false, 0, 0, false))
    }

    @Test fun queuePendingKeepsOnlyExactAdmittedPublicVideoAndItsPagerSlot() {
        val a = row("a", MediaType.VIDEO)
        fun allowed(row: DownloadEntity = a, id:String?=a.id, uri:String?=a.savedUri,
            guard:Boolean=true, permitted:Boolean=true) = GalleryViewerState.keepPublicVideoWhileQueuePending(row,id,uri,guard,permitted)
        assertTrue(allowed())
        assertFalse(allowed(guard=false));assertFalse(allowed(permitted=false));assertFalse(allowed(uri=null))
        assertFalse(allowed(id="b"));assertFalse(allowed(uri="content://other"))
        for(invalid in listOf(a.copy(hidden=true),a.copy(isPrivate=true),a.copy(mediaType=MediaType.PHOTO),a.copy(state=DownloadState.FAILED)))assertFalse(allowed(invalid))
        val slots=listOf("x","y","a","z")
        assertSame(slots,GalleryViewerState.pendingPageIds(slots,"a"))
        assertEquals(listOf("a"),GalleryViewerState.pendingPageIds(listOf("x","y"),"a"))
        assertEquals(listOf("a"),GalleryViewerState.pendingPageIds(listOf("a","a"),"a"))
    }

    @Test fun exactPublicCandidateDuringWorkerRebuildRejectsAliasRevocationAndMovedRows() {
        val a=row("a",MediaType.VIDEO)
        val alias="phone:video:42"
        val ref=LibraryMediaRef(a.id,setOf(a.id,alias,"physical:a"),a,a.id)
        fun resolve(refs:List<LibraryMediaRef> = listOf(ref), blocked:Set<String>?=emptySet(), uri:String?=a.savedUri)=
            GalleryViewerState.exactUnifiedCandidate(refs,blocked,alias,uri)
        assertEquals(a.copy(id=alias),resolve())
        assertNull(resolve(blocked=null)); assertNull(resolve(blocked=setOf("physical:a")))
        assertNull(resolve(uri="content://other"));assertNull(resolve(uri=null))
        assertNull(resolve(refs=listOf(ref,ref)))
        assertNull(resolve(refs=listOf(ref.copy(item=a.copy(hidden=true)))))
        assertNull(resolve(refs=listOf(ref.copy(item=a.copy(isPrivate=true)))))
        assertTrue(GalleryViewerState.combinePublicCandidates(null,listOf(a),null,true,a.id,emptySet()).isEmpty())
        assertTrue(GalleryViewerState.combinePublicCandidates(null,listOf(a),a.copy(savedUri="content://other"),true,a.id,emptySet()).isEmpty())
        assertEquals(listOf(a),GalleryViewerState.combinePublicCandidates(a,listOf(a),a,true,a.id,emptySet()))
        val photo=a.copy(mediaType=MediaType.PHOTO)
        assertTrue(GalleryViewerState.keepPublicVisualWhileQueuePending(photo,photo.id,photo.savedUri,true,true))
    }

    @Test fun initialAndReboundSelectionRequireExactLocatorBeforeNeighborPolicy() {
        val a = row("a", MediaType.VIDEO)
        val b = row("b", MediaType.VIDEO)
        val requested = GalleryViewerState.Selection.of(a)
        val ids = listOf("a", "b")
        fun rebind(rows: List<DownloadEntity>, accepted: GalleryViewerState.Selection? = requested,
            allowNeighbor: Boolean = false) = GalleryViewerState.rebindSelection(requested, accepted, ids, rows, allowNeighbor)
        assertEquals(a, rebind(listOf(b, a), null))
        assertNull(rebind(listOf(b), null, true))
        assertEquals(a, rebind(listOf(b, a)))
        assertNull(rebind(listOf(b)))
        assertEquals(b, rebind(listOf(b), allowNeighbor=true))
        assertNull(rebind(listOf(a.copy(savedUri=b.savedUri), b), allowNeighbor=true))
        assertNull(rebind(listOf(a.copy(isPrivate=true), b), allowNeighbor=true))
        assertNull(rebind(listOf(a.copy(hidden=true), b), allowNeighbor=true))
        assertNull(rebind(listOf(a.copy(state=DownloadState.FAILED), b), allowNeighbor=true))
        assertNull(rebind(listOf(a, a, b), allowNeighbor=true))
    }

    @Test fun tentativeSwipeRetainsExactSettledVideoUntilAnotherPageActuallySettles() {
        assertTrue(GalleryViewerState.canCreateVideo(1, 1, false))
        assertTrue(GalleryViewerState.canCreateVideo(1, 1, true))
        assertFalse(GalleryViewerState.canCreateVideo(1, 2, false))
        assertFalse(GalleryViewerState.canCreateVideo(1, 2, true))
    }
    @Test fun admittedEngineIdentitySurvivesMetadataButNeverLocatorOrAccessChange() {
        val video = row("video", MediaType.VIDEO)
        val selected = GalleryViewerState.Selection.of(video)
        assertEquals(selected, GalleryViewerState.playbackIdentity(selected, video.copy(originalName = "updated")))
        assertNull(GalleryViewerState.playbackIdentity(selected, video.copy(savedUri = "content://other")))
        assertNull(GalleryViewerState.playbackIdentity(selected, video.copy(hidden = true)))
        assertNull(GalleryViewerState.playbackIdentity(selected, video.copy(isPrivate = true)))
        assertNull(GalleryViewerState.playbackIdentity(selected, null))
        assertNull(GalleryViewerState.playbackIdentity(selected, video.copy(id = "other")))
        val photo = row("photo", MediaType.PHOTO)
        assertNull(GalleryViewerState.playbackIdentity(GalleryViewerState.Selection.of(photo), photo))
    }
}
