package com.domenota.medialoader.ui

import com.domenota.medialoader.data.library.AppMode
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.catalog.visibility.*
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import org.junit.Assert.*
import org.junit.Test

class LibraryValidationGateTest {
    @Test fun savedQueueAvailabilityRequiresCurrentCompleteAudioGeneration() {
        val guard=AudioCatalogGuard(emptySet(),3L)
        val snapshot=AudioCatalogSnapshot(guard,emptyList(),14L)
        val phone=PhoneLibraryState(loaded=true,complete=true,loading=false,revision=14L,accessEpoch=3L)
        assertTrue(resumeCatalogCurrent(snapshot,phone,true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone.copy(revision=15L),true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone.copy(accessEpoch=4L),true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone.copy(complete=false),true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone.copy(loading=true),true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone.copy(message="scan failed"),true,true))
        assertFalse(resumeCatalogCurrent(snapshot,phone,false,true))
        assertFalse(resumeCatalogCurrent(null,phone,true,true))
        val retained=retainAudioCatalog(snapshot,AudioCatalogUpdate(guard,null,15L))
        assertSame(snapshot,retained)
        assertFalse(resumeCatalogCurrent(retained,phone.copy(revision=15L),true,true))
        val next=retainAudioCatalog(snapshot,AudioCatalogUpdate(guard,emptyList(),15L))
        assertTrue(resumeCatalogCurrent(next,phone.copy(revision=15L),true,true))
    }

    @Test fun folderTransferRetainsCompletePhoneRowsInsteadOfPublishingFalseZero() {
        val media = com.domenota.medialoader.core.database.DownloadEntity(
            "public-photo", "https://example.invalid/test", "image.jpg",
            com.domenota.medialoader.core.model.MediaType.PHOTO,
            com.domenota.medialoader.core.model.DownloadState.COMPLETED,
            "content://media/external/images/media/42", 6144L, 1700000000000L)
        val complete = PhoneLibraryState(items = listOf(media), loaded = true,
            complete = true, loading = false, requiresValidation = false,
            revision = 41, accessEpoch = 8)
        val kept = retainPhoneSnapshotAtTransferBoundary(complete, complete.revision, true)
        assertSame(complete, kept)
        assertEquals(listOf(media), kept.items)
        assertEquals(41L, kept.revision)
        assertFalse(visibleLibraryValidationPending(AppMode.GALLERY,
            LibraryIndex(ready = true, galleryRevision = kept.revision, galleryAccessEpoch = kept.accessEpoch),
            kept, PhoneLibraryState()))
    }

    @Test fun completedFirstPhoneScanWithIndexedRevisionSurvivesTransfer() {
        // An initial full scan can still set requiresValidation=true after
        // the matching canonical index has been published safely.
        val complete = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = true, revision = 77, accessEpoch = 9)
        assertSame(complete, retainPhoneSnapshotAtTransferBoundary(complete, 77, true))
        assertFalse(retainPhoneSnapshotAtTransferBoundary(complete, 76, true).loaded)
        assertFalse(retainPhoneSnapshotAtTransferBoundary(complete, 77, false).loaded)
    }

    @Test fun folderTransferNeverRetainsPartialOrPermissionUnvalidatedRows() {
        val complete = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = false, revision = 21, accessEpoch = 7)
        for (unsafe in listOf(
            complete.copy(loaded = false),
            complete.copy(complete = false),
            complete.copy(loading = true),
            complete.copy(requiresValidation = true),
            complete.copy(message = "Permission denied")
        )) {
            val dropped = retainPhoneSnapshotAtTransferBoundary(unsafe, unsafe.revision - 1, true)
            assertFalse(dropped.loaded)
            assertTrue(dropped.items.isEmpty())
            assertTrue(dropped.requiresValidation)
            assertEquals(unsafe.accessEpoch, dropped.accessEpoch)
            assertEquals(unsafe.revision + 1, dropped.revision)
        }
    }

    @Test fun transferBoundaryKeepsVerifiedMusicWithoutFakingPermissionChanges() {
        val complete = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = false, revision = 14, accessEpoch = 3)
        val kept = retainPhoneSnapshotAtTransferBoundary(complete, complete.revision, true)
        assertSame(complete, kept)
        assertFalse(visibleLibraryValidationPending(AppMode.MUSIC,
            LibraryIndex(ready = true, musicRevision = 14, musicAccessEpoch = kept.accessEpoch), PhoneLibraryState(), kept))
        assertFalse(canRefreshLibrarySilently(kept,
            LibraryIndex(ready = true, musicRevision = 14), 14,
            accessChanged = true, selectedOnlyAccess = false, privacyInvalidated = false))
    }

    @Test fun compactTransferStatusIsOnlyOnDownloaderChrome() {
        assertTrue(visibilityMiniPanelHostAllowed(AppMode.DOWNLOADER,
            com.domenota.medialoader.ui.navigation.AppDestination.Downloads.route))
        assertTrue(visibilityMiniPanelHostAllowed(AppMode.DOWNLOADER,
            com.domenota.medialoader.ui.navigation.AppDestination.Home.route))
        assertTrue(visibilityMiniPanelHostAllowed(AppMode.DOWNLOADER,
            com.domenota.medialoader.ui.navigation.AppDestination.Settings.route))
        assertFalse(visibilityMiniPanelHostAllowed(AppMode.GALLERY,
            com.domenota.medialoader.ui.navigation.AppDestination.Home.route))
        assertFalse(visibilityMiniPanelHostAllowed(AppMode.MUSIC,
            com.domenota.medialoader.ui.navigation.AppDestination.Home.route))
        assertFalse(visibilityMiniPanelHostAllowed(AppMode.DOWNLOADER, "media-viewer"))
        assertFalse(visibilityMiniPanelHostAllowed(AppMode.DOWNLOADER, "collections"))
    }

    private fun publicPhoto(id: String, uri: String): LibraryMediaRef =
        LibraryMediaRef(id, setOf(id, uri), DownloadEntity(id, "test", "$id.jpg",
            MediaType.PHOTO, DownloadState.COMPLETED, uri, 200L, 1700000000000L), id)

    @Test fun visibilityRebuildKeepsOtherMediaWithoutExposingPendingMember() {
        val moving = publicPhoto("moving", "content://media/external/images/media/15")
        val safe = publicPhoto("safe", "content://media/external/images/media/17")
        val old = FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
        val pending = VisibilityMoveRecord("move-1", "hidden-folder", "moving",
            VisibilityDirection.HIDE, moving.item.savedUri!!, "moving.jpg", null,
            VisibilityFingerprint(200, "a".repeat(64)), "target-token")
        val active = FolderVisibilityLibraryGuard(
            FolderVisibilityReadPolicy(FolderVisibilitySnapshot(),
                pendingFolder = "hidden-folder", pendingMembers = listOf(pending)),
            emptyList(), emptyList())
        val indexed = LibraryIndex(ready = true, refs = listOf(moving, safe),
            galleryRevision = 8, musicRevision = 5,
            privacyKeys = emptySet(), visibility = old)
        val gallery = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = false, revision = 8)
        val music = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = false, revision = 5)
        assertEquals(listOf(moving, safe),
            guardedRetainedIndexRefs(indexed, old, emptySet(), gallery, music))
        assertEquals(listOf(safe),
            guardedRetainedIndexRefs(indexed, active, emptySet(), gallery, music))
        // Same current guard but changed private keys must not reuse old public data.
        assertNull(guardedRetainedIndexRefs(indexed, active, setOf("new-private"), gallery, music))
        // The same fail-closed policy applies when the recovered journal is unknown.
        val unknown = FolderVisibilityLibraryGuard(
            FolderVisibilityReadPolicy(FolderVisibilitySnapshot(), unknownPending = true),
            emptyList(), emptyList())
        assertNull(guardedRetainedIndexRefs(indexed, unknown, emptySet(), gallery, music))
    }

    @Test fun visibilityRebuildNeverReusesUnvalidatedPermissionGeneration() {
        val safe = publicPhoto("safe", "content://media/external/images/media/18")
        val old = FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
        val newGuard = FolderVisibilityLibraryGuard(
            FolderVisibilityReadPolicy(FolderVisibilitySnapshot(hiddenFolders = setOf("hidden-folder"))),
            emptyList(), emptyList())
        val index = LibraryIndex(ready = true, refs = listOf(safe),
            galleryRevision = 9, musicRevision = 4, privacyKeys = emptySet(), visibility = old)
        val gallery = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = true, revision = 10)
        val music = PhoneLibraryState(loaded = true, complete = true,
            requiresValidation = false, revision = 4)
        assertNull(guardedRetainedIndexRefs(index, newGuard, emptySet(), gallery, music))
        assertNull(guardedRetainedIndexRefs(index.copy(ready = false), newGuard, emptySet(),gallery,music))
    }

    @Test fun postTransferReportsIndexReadyOnlyAfterBothMediaGenerationsAlign() {
        val guard = FolderVisibilityLibraryGuard(
            FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
        val ready = LibraryIndex(ready = true, appComplete = true,
            galleryRevision = 43, musicRevision = 21, privacyKeys = emptySet(),
            visibility = guard)
        val gallery = PhoneLibraryState(loaded = true, complete = true,
            revision = 43, requiresValidation = false)
        val music = PhoneLibraryState(loaded = true, complete = true,
            revision = 21, requiresValidation = false)
        assertTrue(postTransferIndexAligned(ready,gallery,music,guard))
        // A photo-only folder transfer must not force an unrelated, never-opened
        // audio library to scan merely to dismiss the transfer's completion UI.
        assertTrue(postTransferIndexAligned(ready,gallery,PhoneLibraryState(),guard,setOf(AppMode.GALLERY)))
        assertFalse(postTransferIndexAligned(ready,gallery.copy(complete=false),PhoneLibraryState(),guard,setOf(AppMode.GALLERY)))
        assertTrue(postTransferIndexAligned(ready,PhoneLibraryState(),music,guard,setOf(AppMode.MUSIC)))
        assertFalse(postTransferIndexAligned(ready,PhoneLibraryState(),music.copy(loaded=false),guard,setOf(AppMode.MUSIC)))
        assertFalse(postTransferIndexAligned(ready,gallery.copy(complete=false),music,guard))
        assertFalse(postTransferIndexAligned(ready,gallery,music.copy(complete=false),guard))
        assertFalse(postTransferIndexAligned(ready,gallery.copy(message="Не удалось обновить файлы"),music,guard))
        assertFalse(postTransferIndexAligned(ready,gallery.copy(revision=44),music,guard))
        assertFalse(postTransferIndexAligned(ready,gallery,music.copy(loading=true),guard))
        assertFalse(postTransferIndexAligned(ready,gallery,music.copy(loaded=false),guard))
        assertFalse(postTransferIndexAligned(ready.copy(appComplete=false),gallery,music,guard))
        assertFalse(postTransferIndexAligned(ready,gallery,music,null))
        assertFalse(postTransferIndexAligned(ready.copy(visibility=null),gallery,music,guard))
    }

    @Test fun validatedFirstPageBecomesVisibleWhileRemainingScanContinues() {
        val partial = PhoneLibraryState(loaded = true, loading = true, revision = 7)
        val other = PhoneLibraryState()
        assertTrue(phoneValidationPending(LibraryIndex(galleryRevision = 6), partial, other))
        assertFalse(phoneValidationPending(LibraryIndex(ready = true, galleryRevision = 7), partial, other))
    }
    @Test fun everyLibrarySurfaceStaysShieldedUntilCorrespondingIndexIsPublished() {
        val validated = PhoneLibraryState(loaded = true, revision = 1)
        val index = LibraryIndex(ready = true, galleryRevision = 1, musicRevision = 1)
        assertFalse(phoneValidationPending(index, validated, validated))
        val refreshing = validated.copy(loading = true, loaded = false, revision = 2)
        assertTrue(phoneValidationPending(index, refreshing, validated))
        assertTrue(phoneValidationPending(index, validated, refreshing))
        // scan() has returned but the canonical identity index is still the previous snapshot.
        val scanned = validated.copy(revision = 3)
        assertTrue(phoneValidationPending(index, scanned, validated))
        assertFalse(phoneValidationPending(index.copy(galleryRevision = 3), scanned, validated))
        // Publishing a retained-row index during the scan is insufficient too.
        assertTrue(phoneValidationPending(index.copy(galleryRevision = 2), refreshing, validated))
    }
    @Test fun unrelatedAudioValidationNeverMasksAnAlreadyValidatedGallery() {
        val ready = LibraryIndex(ready = true, galleryRevision = 7, musicRevision = 3)
        val photos = PhoneLibraryState(loaded = true, revision = 7, requiresValidation = true)
        val audio = PhoneLibraryState(loaded = false, loading = true, revision = 4, requiresValidation = true)
        assertTrue(phoneValidationPending(ready, photos, audio))
        assertFalse(visibleLibraryValidationPending(AppMode.GALLERY, ready, photos, audio))
        assertTrue(visibleLibraryValidationPending(AppMode.MUSIC, ready, photos, audio))
        assertTrue(visibleLibraryValidationPending(AppMode.GALLERY,
            ready, photos.copy(revision = 8), audio))
        val visualReady=ready.copy(visualAppComplete=true,appComplete=false)
        val full=photos.copy(complete=true,loading=false)
        assertTrue(galleryAlbumCatalogComplete(visualReady,full,true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full.copy(loading=true),true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full.copy(loaded=false),true,true,true))
        assertTrue(galleryAlbumCatalogComplete(visualReady,PhoneLibraryState(),false,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full.copy(complete=false),true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full.copy(accessEpoch=2),true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full.copy(revision=8),true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady.copy(visualAppComplete=false),full,true,true,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full,true,false,true))
        assertFalse(galleryAlbumCatalogComplete(visualReady,full,true,true,false))
    }

    @Test fun galleryStillBlocksWhenItsOwnPermissionOrPrivacyIsUnvalidated() {
        val ready = LibraryIndex(ready = true, galleryRevision = 7, musicRevision = 7)
        val photos = PhoneLibraryState(loaded = false, loading = true, revision = 8, requiresValidation = true)
        assertTrue(visibleLibraryValidationPending(AppMode.GALLERY, ready, photos, PhoneLibraryState()))
        assertTrue(visibleLibraryValidationPending(AppMode.GALLERY,
            LibraryIndex(), photos, PhoneLibraryState()))
        assertFalse(visibleLibraryValidationPending(AppMode.DOWNLOADER,
            LibraryIndex(), photos, PhoneLibraryState()))
    }

    @Test fun mediaStoreNotificationsRefreshOnlyTheRelevantLibrary() {
        assertEquals(setOf(AppMode.GALLERY), phoneModesForMediaChange(
            "content://media/external_primary/images/media/123"))
        assertEquals(setOf(AppMode.GALLERY), phoneModesForMediaChange(
            "content://media/external/video/media"))
        assertEquals(setOf(AppMode.MUSIC), phoneModesForMediaChange(
            "content://media/external_primary/audio/media/44"))
        assertEquals(setOf(AppMode.GALLERY, AppMode.MUSIC),
            phoneModesForMediaChange("content://media/external/file/20"))
        assertEquals(setOf(AppMode.GALLERY, AppMode.MUSIC), phoneModesForMediaChange(null))
        for(uri in listOf("content://other/external/images/media/1",
            "content://media/external/file/audio","content://media/external/audio/media/no-id",
            "content://media/external/images/unknown","content://media/external")){
            assertEquals(setOf(AppMode.GALLERY,AppMode.MUSIC),phoneModesForMediaChange(uri))
        }
    }

    @Test fun unchangedMediaStoreGenerationDoesNotTriggerRedundantScan() {
        val stamp = com.domenota.medialoader.data.library.PhoneStoreStamp("volume:v1", "volume:43")
        assertTrue(maySkipUnchangedMediaNotification(stamp, stamp, true, false))
        assertFalse(maySkipUnchangedMediaNotification(stamp,
            stamp.copy(generation = "volume:44"), true, false))
        assertFalse(maySkipUnchangedMediaNotification(stamp,
            stamp.copy(versions = "volume:v2"), true, false))
        assertFalse(maySkipUnchangedMediaNotification(stamp, stamp, false, false))
        // A selected-only Android grant may change visible media without incrementing generation.
        assertFalse(maySkipUnchangedMediaNotification(stamp, stamp, true, true))
        assertFalse(maySkipUnchangedMediaNotification(null, stamp, true, false))
        assertFalse(maySkipUnchangedMediaNotification(stamp.copy(generation = null),
            stamp.copy(generation = null), true, false))
    }

    @Test fun routinePhoneRefreshRetainsExistingGalleryWithoutAnyVisibleLoadingState() {
        val visible = PhoneLibraryState(loaded = true, revision = 12, requiresValidation = false)
        val canonical = LibraryIndex(ready = true, galleryRevision = 12)
        assertTrue(canRefreshLibrarySilently(visible, canonical, 12, false, false, false))
        val refreshing = visible.copy(loading = false, requiresValidation = false)
        val index = LibraryIndex(ready = true, galleryRevision = 12, musicRevision = 8)
        assertFalse(visibleLibraryValidationPending(AppMode.GALLERY, index,
            refreshing, PhoneLibraryState()))
        assertFalse(phoneValidationPending(index, refreshing, PhoneLibraryState(loaded = true, revision = 8)))
    }

    @Test fun permissionAndPrivateMediaChangesStillRequireValidation() {
        val retained = PhoneLibraryState(loaded = true)
        val canonical = LibraryIndex(ready = true, galleryRevision = 0)
        assertFalse(canRefreshLibrarySilently(PhoneLibraryState(), canonical, 0, false, false, false))
        assertFalse(canRefreshLibrarySilently(retained, canonical, 0, true, false, false))
        assertFalse(canRefreshLibrarySilently(retained, canonical, 0, false, true, false))
        assertFalse(canRefreshLibrarySilently(retained, canonical, 0, false, false, true))
        assertFalse(canRefreshLibrarySilently(retained, LibraryIndex(), 0, false, false, false))
        assertFalse(canRefreshLibrarySilently(retained.copy(revision = 1), canonical, 0, false, false, false))
        assertTrue(canRefreshLibrarySilently(retained, canonical, 0, false, false, false))
    }

    @Test fun backgroundRefreshKeepsValidatedContentUsableButPermissionChangeStillShieldsIt() {
        val retained = PhoneLibraryState(loaded = true, loading = true, revision = 2, requiresValidation = false)
        val index = LibraryIndex(ready = true, galleryRevision = 1, musicRevision = 1)
        assertFalse(phoneValidationPending(index, retained, retained))
        assertTrue(phoneValidationPending(index, retained.copy(requiresValidation = true), retained))
        val scanned = retained.copy(loading = false, revision = 3)
        assertFalse(phoneValidationPending(index, scanned, retained))
        assertTrue(phoneValidationPending(index, scanned.copy(requiresValidation = true), retained))
    }


    @Test fun duplicateScanRequiresFullCurrentVisualGenerationEvenWhenPartialPageIsVisible(){
        val uris=setOf("app" to "content://media/app")
        val index=LibraryIndex(ready=true,appComplete=true,galleryRevision=12,appUris=uris)
        val complete=PhoneLibraryState(loaded=true,complete=true,revision=12,accessEpoch=3)
        assertTrue(visualDuplicateCatalogComplete(index,complete,3,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete.copy(complete=false),3,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete.copy(loading=true),3,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete,3,uris,scanInProgress=true))
        assertFalse(visualDuplicateCatalogComplete(index,complete.copy(revision=13),3,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete,4,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete,3,emptySet()))
        assertFalse(visualDuplicateCatalogComplete(index.copy(appComplete=false),complete,3,uris))
        assertFalse(visualDuplicateCatalogComplete(index,complete,3,null))
    }
    @Test fun unchangedVisibilityDoesNotBypassPermissionOrSelectedOnlyValidation() {
        val guard=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()),emptyList(),emptyList())
        val index=LibraryIndex(ready=true,privacyKeys=emptySet(),visibility=guard,galleryRevision=5,musicRevision=3)
        val photos=PhoneLibraryState(loaded=true,complete=true,revision=5,requiresValidation=false)
        val audio=PhoneLibraryState(loaded=true,complete=true,revision=3,requiresValidation=false)
        assertNotNull(guardedRetainedIndexRefs(index,guard,emptySet(),photos,audio))
        for (unvalidated in listOf(photos.copy(revision=6,loaded=false,loading=true,requiresValidation=true),
            photos.copy(revision=6,requiresValidation=true))) {
            assertNull(guardedRetainedIndexRefs(index,guard,emptySet(),unvalidated,audio))
        }
    }

    @Test fun scopedRefreshCannotBlankUnrelatedMediaOrAppOwnedRows() {
        val app=publicPhoto("app","content://media/external/images/media/22")
        val phone=publicPhoto("phone","content://media/external/images/media/23").copy(appDownloadId=null)
        val audio=publicPhoto("audio","content://media/external/audio/media/24").let { it.copy(appDownloadId=null,item=it.item.copy(mediaType=MediaType.AUDIO)) }
        val guard=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()),emptyList(),emptyList())
        val index=LibraryIndex(ready=true,refs=listOf(app,phone,audio),galleryRevision=8,musicRevision=5,privacyKeys=emptySet(),visibility=guard)
        val photos=PhoneLibraryState(loaded=true,complete=true,requiresValidation=false,revision=8)
        val music=PhoneLibraryState(loaded=false,requiresValidation=true,revision=6)
        assertEquals(listOf(app,phone),guardedRetainedIndexRefs(index,guard,emptySet(),photos,music,allowUnaffectedKinds=true))
        assertEquals(listOf(app),guardedRetainedIndexRefs(index,guard,emptySet(),photos.copy(revision=9,requiresValidation=true),music,allowUnaffectedKinds=true))
        assertNull(guardedRetainedIndexRefs(index,guard,setOf("app"),photos,music,allowUnaffectedKinds=true))
        val unknown=guard.copy(policy=FolderVisibilityReadPolicy(FolderVisibilitySnapshot(),unknownPending=true))
        assertNull(guardedRetainedIndexRefs(index,unknown,emptySet(),photos,music,allowUnaffectedKinds=true))
    }

    @Test fun coldPhoneBootstrapRequiresExactKnownFolderExplicitRequestAndOneAttemptPerEpoch() {
        val guard=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot(),pendingFolder="folder"),emptyList(),emptyList())
        val cold=PhoneLibraryState()
        assertTrue(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,guard,cold,false,false,false))
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.MEDIASTORE_CHANGE,true,guard,cold,false,false,false))
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.RECOVERY,true,guard,cold,false,false,false))
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,false,guard,cold,false,false,false))
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,null,cold,false,false,false))
        val unknown=guard.copy(policy=FolderVisibilityReadPolicy(FolderVisibilitySnapshot(),unknownPending=true))
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,unknown,cold,false,false,false))
        val warm=cold.copy(loaded=true,complete=true)
        assertFalse(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,guard,warm,false,false,false))
        assertTrue(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,guard,warm,true,false,false))
        assertTrue(canBootstrapPhoneDuringTransfer(PhoneScanReason.REQUEST,true,guard,warm,false,false,true))
        val attempts=PhoneTransferBootstrapAttempts()
        assertTrue(attempts.reserve(AppMode.GALLERY,1));assertFalse(attempts.reserve(AppMode.GALLERY,1))
        assertTrue(attempts.reserve(AppMode.MUSIC,1));assertTrue(attempts.reserve(AppMode.GALLERY,2))
        attempts.clear();assertTrue(attempts.reserve(AppMode.GALLERY,2))
    }

    @Test fun completedColdScanCannotAuthorizeRawReferencesFromAnOlderPhoneEpoch() {
        val phone=publicPhoto("photo","content://media/external/images/media/45").copy(appDownloadId=null)
        val guard=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()),emptyList(),emptyList())
        val raw=LibraryIndex(ready=true,refs=listOf(phone),galleryRevision=4,privacyKeys=emptySet(),visibility=guard,galleryAccessEpoch=1)
        val fresh=PhoneLibraryState(loaded=true,complete=true,revision=5,requiresValidation=false,accessEpoch=2)
        assertTrue(visibleLibraryValidationPending(AppMode.GALLERY,raw,fresh,PhoneLibraryState()))
        assertTrue(guardedRetainedIndexRefs(raw,guard,emptySet(),fresh,PhoneLibraryState(),true)!!.isEmpty())
        assertEquals(listOf(phone),guardedRetainedIndexRefs(raw.copy(galleryAccessEpoch=2),guard,emptySet(),fresh,PhoneLibraryState(),true))
    }


    @Test fun mediaChangeBatchNeverDiscardsBusyOrUnknownMode(){
        val both=phoneModesForMediaChange(null)
        val pending=both.toMutableSet()
        assertEquals(setOf(AppMode.MUSIC),readyPhoneMediaChanges(pending,setOf(AppMode.GALLERY)))
        pending.removeAll(readyPhoneMediaChanges(pending,setOf(AppMode.GALLERY)))
        assertEquals(setOf(AppMode.GALLERY),pending)
        assertTrue(readyPhoneMediaChanges(pending,setOf(AppMode.GALLERY)).isEmpty())
        pending+=phoneModesForMediaChange("content://media/external/audio/media/12")
        assertEquals(both,readyPhoneMediaChanges(pending,emptySet()))
        assertEquals(both,pending)
    }

    @Test fun cumulativeFullGrantPagesAndFinalSnapshotDoNotBlankValidatedIndex() {
        val phone=publicPhoto("phone:image:42","content://media/external/images/media/42").copy(appDownloadId=null)
        val guard=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()),emptyList(),emptyList())
        val first=PhoneLibraryState(items=listOf(phone.item),loaded=true,loading=true,
            revision=4,accessEpoch=2,requiresValidation=true)
        val raw=LibraryIndex(ready=true,refs=listOf(phone),galleryRevision=4,privacyKeys=emptySet(),
            visibility=guard,galleryAccessEpoch=2)
        assertTrue(mayRetainProgressivePhoneIndex(first,2,false))
        val next=first.copy(revision=5,requiresValidation=!mayRetainProgressivePhoneIndex(first,2,false))
        assertFalse(visibleLibraryValidationPending(AppMode.GALLERY,raw,next,PhoneLibraryState()))
        assertEquals(listOf(phone),guardedRetainedIndexRefs(raw,guard,emptySet(),next,PhoneLibraryState(),true))
        val final=next.copy(revision=6,loading=false,complete=true,
            requiresValidation=!mayRetainProgressivePhoneIndex(next,2,false))
        assertFalse(visibleLibraryValidationPending(AppMode.GALLERY,raw,final,PhoneLibraryState()))
        assertEquals(listOf(phone),guardedRetainedIndexRefs(raw,guard,emptySet(),final,PhoneLibraryState(),true))
        assertFalse(visualDuplicateCatalogComplete(raw,final,2,emptySet()))
        assertFalse(mayRetainProgressivePhoneIndex(first,3,false))
        assertFalse(mayRetainProgressivePhoneIndex(first,2,true))
        assertFalse(mayRetainProgressivePhoneIndex(first.copy(loaded=false),2,false))
        assertFalse(mayRetainProgressivePhoneIndex(first.copy(message="Ошибка"),2,false))
        assertTrue(visibleLibraryValidationPending(AppMode.GALLERY,raw,next.copy(accessEpoch=3),PhoneLibraryState()))
        assertTrue(guardedRetainedIndexRefs(raw,guard,emptySet(),next.copy(accessEpoch=3),PhoneLibraryState(),true)!!.isEmpty())
        assertNull(guardedRetainedIndexRefs(raw,guard,setOf(phone.key),next,PhoneLibraryState(),true))
    }

    @Test fun missingPhoneVisualWaitsForCompleteMatchingGenerationNotOnlyLoadedProjection() {
        val id="phone:image:42"
        val partial=PhoneLibraryState(loaded=true,loading=true,revision=4,accessEpoch=2)
        val raw=LibraryIndex(ready=true,galleryRevision=4,galleryAccessEpoch=2)
        assertTrue(phoneVisualResolutionPending(id,partial,raw,true,true))
        assertTrue(phoneVisualResolutionPending("phone:video:42",partial,raw,true,true))
        val full=partial.copy(complete=true,loading=false,revision=5,requiresValidation=false)
        assertTrue(phoneVisualResolutionPending(id,full,raw,true,true))
        val aligned=raw.copy(galleryRevision=5)
        assertTrue(phoneVisualResolutionPending(id,full,aligned,false,true))
        assertTrue(phoneVisualResolutionPending(id,full,aligned,true,false))
        assertTrue(phoneVisualResolutionPending(id,full.copy(accessEpoch=3),aligned,true,true))
        assertTrue(phoneVisualResolutionPending(id,full,aligned,true,true,scanInProgress=true))
        assertFalse(phoneVisualResolutionPending(id,full,aligned,true,true))
        assertFalse(phoneVisualResolutionPending(id,full.copy(complete=false,message="Ошибка"),aligned,true,true))
        assertFalse(phoneVisualResolutionPending("phone:audio:42",partial,raw,true,true))
        assertFalse(phoneVisualResolutionPending("download-42",partial,raw,true,true))
    }

    @Test fun drawerNavigationNeverRescansCompleteCatalogUnlessAccessOrValidationRequiresIt(){
        val warm=PhoneLibraryState(loaded=true,complete=true,requiresValidation=false)
        assertFalse(needsPhoneRefreshOnNavigation(warm,false,false))
        assertTrue(needsPhoneRefreshOnNavigation(warm,true,false))
        assertTrue(needsPhoneRefreshOnNavigation(warm,false,true))
        assertTrue(needsPhoneRefreshOnNavigation(warm.copy(complete=false),false,false))
        assertTrue(needsPhoneRefreshOnNavigation(warm.copy(loaded=false),false,false))
        assertTrue(needsPhoneRefreshOnNavigation(warm.copy(message="Ошибка"),false,false))
    }
}
