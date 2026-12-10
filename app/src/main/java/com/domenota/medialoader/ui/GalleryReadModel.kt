package com.domenota.medialoader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.logging.LibraryProjectionKind
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.archive.SimpleArchiveRecord
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess
import com.domenota.medialoader.data.library.AppMode
import com.domenota.medialoader.data.library.ExternalMediaEntry
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.library.LibrarySource
import com.domenota.medialoader.data.playback.BackgroundMediaWork
import com.domenota.medialoader.data.storage.HistoricalRecoverySignals
import com.domenota.medialoader.ui.components.BackgroundLibraryValue
import com.domenota.medialoader.ui.components.backgroundLibraryProjection
import com.domenota.medialoader.ui.navigation.AppDestination
import com.domenota.medialoader.ui.screens.gallery.DeviceAlbum
import com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSnapshotCache
import com.domenota.medialoader.ui.screens.gallery.GalleryBrowseInventory
import kotlinx.coroutines.delay

internal data class GalleryReadModel(
    val browse: BackgroundLibraryValue<GalleryBrowseInventory>,
    val retentionAccess: Any?,
    val complete: Boolean,
    val foregroundPending: Boolean,
    val readyReported: Boolean,
    val assignments: List<CatalogAssignmentEntity>,
    val buckets: Map<String, DeviceAlbum>,
    val startup: GalleryStartupDisplay?,
)

@Composable
internal fun rememberGalleryReadModel(
    gallerySource: LibrarySource,
    appMode: AppMode,
    currentRoute: String?,
    phoneGallery: PhoneLibraryState,
    phoneValidationPending: Boolean,
    galleryRowsComplete: Boolean,
    appComplete: Boolean,
    galleryAccessEpoch: Long,
    libraryPrivateKeys: Set<String>?,
    publicProjectionGuard: Set<String>?,
    publicProjectionAccess: FolderVisibilityLibraryGuard?,
    visibilityGuard: FolderVisibilityLibraryGuard?,
    visibilityFolders: Set<String>,
    visualItems: List<DownloadEntity>,
    visualRefs: List<LibraryMediaRef>,
    visualBuckets: Map<String, DeviceAlbum>,
    folderRefs: List<LibraryMediaRef>,
    catalogAssignments: List<CatalogAssignmentEntity>,
    catalogFolders: List<CatalogFolderEntity>,
    externalByAlias: Map<String, ExternalMediaEntry>,
    libraryModel: LibraryViewModel,
    historySnapshot: CollectionHistorySnapshot?,
    archive: List<SimpleArchiveRecord>?,
): GalleryReadModel {
    // remember uses structural equality: preserve the same immutable visual
    // inputs for the referential-key background projection on audio-only updates.
    val galleryPublicItems = remember(visualItems) { visualItems }
    val galleryBuckets = remember(visualBuckets) { visualBuckets }
    val galleryBrowseAccess = publicProjectionAccess?.takeUnless {
        gallerySource != LibrarySource.APP && phoneValidationPending
    }?.let { Triple(it, gallerySource, FolderVisibilityStorageAccess.granted()) to galleryAccessEpoch }
    val galleryRetentionAccess = libraryPrivateKeys?.takeIf { galleryBrowseAccess != null }
        ?.let { Triple(it, if (gallerySource == LibrarySource.APP) 0L else galleryAccessEpoch,
            gallerySource to FolderVisibilityStorageAccess.granted()) }
    // Only the retention bridge needs this identity map; avoid eagerly rebuilding
    // it on ordinary fresh projections. Keep the original last-wins precedence.
    val filteredGalleryFolderRefs = remember(folderRefs) { folderRefs.filter { it.item.mediaType != MediaType.AUDIO } }
    val galleryFolderRefs = remember(filteredGalleryFolderRefs) { filteredGalleryFolderRefs }
    // The index already prepared the visual references on its worker. Do not
    // filter the mixed 12k-row canonical list again on every Compose frame.
    val galleryPublicRefs = remember(visualRefs) { visualRefs }
    val galleryExternal = remember(externalByAlias) { externalByAlias }
    val context = LocalContext.current.applicationContext
    val albumCache = remember(context, galleryRetentionAccess, galleryAccessEpoch) { GalleryAlbumSnapshotCache(context) }
    val latestCacheGuard by rememberUpdatedState(publicProjectionGuard to galleryBrowseAccess)
    val latestComplete by rememberUpdatedState(galleryRowsComplete)
    val currentPublicRows = remember(galleryPublicItems) {
        lazy(LazyThreadSafetyMode.NONE) { galleryPublicItems.associate { it.id to it.savedUri } }
    }
    val currentScopedRows = remember(galleryFolderRefs, publicProjectionAccess, visibilityFolders) {
        lazy(LazyThreadSafetyMode.NONE) {
            buildMap<String, Pair<String?, String>> {
                for (ref in galleryFolderRefs) {
                    val folder = publicProjectionAccess?.explicitFolder(ref)
                    if (folder != null && folder in visibilityFolders)
                        put(ref.item.id, ref.item.savedUri to folder)
                }
            }
        }
    }
    // One worker computes assignments AND the browse catalogue. Intermediate
    // assignment publications must never trigger a second full browse pass.
    val prepareInputs = {
        val rowIds = (galleryPublicItems.map { it.id } + galleryFolderRefs.map { it.item.id }).toHashSet()
        val assignments = catalogAssignmentsForRefs(galleryPublicRefs.filter { it.item.id in rowIds } + galleryFolderRefs,
            catalogAssignments, catalogFolders, galleryExternal, visibilityGuard)
        val items = GalleryBrowseInventory.withScopedItems(galleryPublicItems, galleryFolderRefs,
            assignments, visibilityFolders) { publicProjectionAccess?.explicitFolder(it) }
        items to assignments
    }
    val galleryBrowse = backgroundLibraryProjection(
        GalleryBrowseInventory.EMPTY, publicProjectionGuard, galleryPublicItems, galleryFolderRefs,
        catalogFolders, catalogAssignments, galleryPublicRefs, galleryExternal, galleryBuckets, visibilityFolders,
        // No album/assignment/grid rebuild for an inactive gallery mode.
        // Keep the last authenticated generation under its original fences.
        accessGuard = galleryBrowseAccess, buildWhen = galleryRowsComplete && appMode == AppMode.GALLERY,
        retentionGuard = galleryRetentionAccess, reuseExactInput = true,
        revalidateRetained = { previous ->
            previous.retainCurrentScopes(currentPublicRows.value, currentScopedRows.value)
        },
        equivalentContent = { old, next -> old.equivalentContent(next) },
        suspendBuild = {
            val (items, assignments) = prepareInputs()
            GalleryBrowseInventory.buildCached(items, catalogFolders, assignments, gallerySource,
                galleryBuckets, visibilityFolders, requireNotNull(publicProjectionGuard), albumCache,
                admission = galleryRetentionAccess to galleryAccessEpoch)
        },
        kind = LibraryProjectionKind.GALLERY_BROWSE) {
        val (items, assignments) = prepareInputs()
        GalleryBrowseInventory.build(items, catalogFolders, assignments, gallerySource, galleryBuckets, visibilityFolders)
    }
    val galleryAssignments = galleryBrowse.value.assignments
    val galleryCatalogComplete = galleryRowsComplete && galleryBrowse.ready
    // Persist only AFTER the admitted generation is visible. The exact live
    // guards still have to match when AtomicFile commits the small receipt.
    LaunchedEffect(galleryBrowse.value, galleryCatalogComplete, galleryBrowseAccess, publicProjectionGuard) {
        val inventory = galleryBrowse.value
        val receipt = inventory.albumCacheReceipt
        if (galleryCatalogComplete && receipt != null && galleryBrowseAccess != null && publicProjectionGuard != null) {
            val expected = publicProjectionGuard to galleryBrowseAccess
            delay(250L)
            albumCache.persist(receipt, inventory, catalogFolders) {
                latestComplete && latestCacheGuard == expected &&
                    galleryCacheStillAllowed(libraryModel, libraryPrivateKeys, visibilityGuard, galleryAccessEpoch)
            }
        }
    }
    val galleryForegroundPending = appMode==AppMode.GALLERY && currentRoute==AppDestination.Home.route &&
        !galleryCatalogComplete && (gallerySource==LibrarySource.APP || phoneGallery.message==null)
    // Waveform precomputation yields at its existing per-file gate. Bound the
    // priority window so denied/broken inventory cannot starve background tasks.
    LaunchedEffect(galleryForegroundPending) {
        if(galleryForegroundPending) {
            val owner="gallery-inventory"
            BackgroundMediaWork.setBusy(owner,true)
            try { delay(12_000L) }
            finally { BackgroundMediaWork.setBusy(owner,false) }
        }
    }
    val galleryStart = remember(gallerySource,galleryAccessEpoch) { android.os.SystemClock.elapsedRealtime() }
    var galleryReadyReported by remember(gallerySource,galleryAccessEpoch) { mutableStateOf(false) }
    LaunchedEffect(galleryCatalogComplete,gallerySource,galleryAccessEpoch) {
        if(galleryCatalogComplete&&!galleryReadyReported) {
            galleryReadyReported=true
            AppLog.i("Library","Gallery albums ready · source=$gallerySource · albums=${galleryBrowse.value.albums.size} · media=${galleryBrowse.value.media.size} · ms=${android.os.SystemClock.elapsedRealtime()-galleryStart}")
        }
    }
    val galleryForeground = appMode == AppMode.GALLERY && currentRoute == AppDestination.Home.route
    val startup = if (gallerySource == LibrarySource.PHONE) {
        rememberVisualProviderPreview(galleryForeground && !galleryCatalogComplete,
            libraryModel, phoneGallery, libraryPrivateKeys, visibilityGuard, archive)
    } else {
        rememberGalleryStartupDisplay(gallerySource, galleryForeground,
            libraryModel, libraryPrivateKeys, visibilityGuard, historySnapshot, catalogFolders,
            archive, galleryAccessEpoch, phoneGallery, galleryBrowse.value,
            galleryCatalogComplete, appComplete, galleryPublicRefs)
    }
    return GalleryReadModel(galleryBrowse, galleryRetentionAccess, galleryCatalogComplete,
        galleryForegroundPending, galleryReadyReported, galleryAssignments, galleryBuckets, startup)
}

/** Live check for derived catalogue persistence; never read StateFlow.value in
 * composition itself. Current media access is still enforced by the main index. */
private fun galleryCacheStillAllowed(model: LibraryViewModel, privacy: Set<String>?,
    visibility: FolderVisibilityLibraryGuard?, accessEpoch: Long): Boolean =
    privacy != null && model.privateKeys.value == privacy &&
        visibility != null && model.visibilityGuard.value == visibility &&
        model.galleryAccessEpoch.value == accessEpoch &&
        !HistoricalRecoverySignals.isRunning.value

/** One assignment policy for browse and directly queried Favorites. */
internal fun catalogAssignmentsForRefs(refs: List<LibraryMediaRef>, assignments: List<CatalogAssignmentEntity>,
    folders: List<CatalogFolderEntity>?, external: Map<String, ExternalMediaEntry>,
    visibility: FolderVisibilityLibraryGuard?): List<CatalogAssignmentEntity> {
    val rowIds = refs.mapTo(hashSetOf()) { it.item.id }
    val validFolders = folders?.mapTo(hashSetOf()) { it.id }
    val direct = assignments.filter { it.downloadId in rowIds }
    val attached = refs.mapNotNull { ref ->
        (visibility?.externalEntry(ref) ?: ref.aliases.firstNotNullOfOrNull { external[it] }
            ?.takeIf { it.ref.item.savedUri == ref.item.savedUri })?.let { entry ->
            CatalogAssignmentEntity(ref.key, entry.folderId?.takeIf { validFolders == null || it in validFolders }, entry.isFavorite)
        }
    }
    return (direct + attached).distinctBy { it.downloadId }
}
