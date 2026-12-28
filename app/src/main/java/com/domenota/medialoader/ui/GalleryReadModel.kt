package com.domenota.medialoader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSettingsStore
import com.domenota.medialoader.ui.screens.gallery.GalleryAlbumFileSortStore
import com.domenota.medialoader.ui.screens.gallery.GalleryGridKey
import java.time.LocalDate
import java.time.ZoneId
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
import com.domenota.medialoader.ui.screens.gallery.GalleryAlbumDeltaIndex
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
    libraryModel: LibraryViewModel,
    archive: List<SimpleArchiveRecord>?,
    historySnapshot: CollectionHistorySnapshot?,
    visualAppComplete: Boolean,
    prepareInitialGrid: Boolean = false,
): GalleryReadModel {
    val context=LocalContext.current.applicationContext
    val firstGridPrepared=remember(gallerySource,galleryAccessEpoch){java.util.concurrent.atomic.AtomicBoolean(false)}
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
    val albumIndex = remember(gallerySource) { GalleryAlbumDeltaIndex() }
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
        val validFolders = catalogFolders.mapTo(HashSet()) { it.id }
        val assignments = catalogAssignments.filter { it.downloadId in rowIds }.map { assignment ->
            assignment.copy(folderId = assignment.folderId?.takeIf(validFolders::contains))
        }
        val items = GalleryBrowseInventory.withScopedItems(galleryPublicItems, galleryFolderRefs,
            assignments, visibilityFolders) { publicProjectionAccess?.explicitFolder(it) }
        items to assignments
    }
    val galleryBrowse = backgroundLibraryProjection(
        GalleryBrowseInventory.EMPTY, publicProjectionGuard, galleryPublicItems, galleryFolderRefs,
        catalogFolders, catalogAssignments, galleryPublicRefs, galleryBuckets, visibilityFolders,
        // No album/assignment/grid rebuild for an inactive gallery mode.
        // Keep the last authenticated generation under its original fences.
        accessGuard = galleryBrowseAccess, buildWhen = galleryRowsComplete && appMode == AppMode.GALLERY,
        retentionGuard = galleryRetentionAccess, reuseExactInput = true,
        revalidateRetained = { previous ->
            previous.retainCurrentScopes(currentPublicRows.value, currentScopedRows.value)
        },
        equivalentContent = { old, next -> old.equivalentContent(next) },
        kind = LibraryProjectionKind.GALLERY_BROWSE) {
        val (items, assignments) = prepareInputs()
        val inventory=GalleryBrowseInventory.buildIncremental(items, catalogFolders, assignments, gallerySource,
            galleryBuckets, visibilityFolders, albumIndex, requireNotNull(galleryRetentionAccess))
        // Publish the common initial grid with the same admitted browse
        // generation, rather than scheduling a second composition/worker hop.
        // Exact keys still gate reuse; search, album or settings changes fall
        // back to the existing prepared-grid route.
        if(prepareInitialGrid&&currentRoute==AppDestination.Home.route&&firstGridPrepared.compareAndSet(false,true)) {
            val started=android.os.SystemClock.elapsedRealtime()
            val settings=GalleryAlbumSettingsStore(context).load(gallerySource.name)
            val sort=GalleryAlbumFileSortStore(context).read(gallerySource.name,"all")
            val key=GalleryGridKey("all","",false,0,sort,settings.excludedFromMedia,
                LocalDate.now(),ZoneId.systemDefault(),emptySet())
            inventory.prepareGrid(key)
            AppLog.verboseSampled("Library","gallery-initial-grid",
                "Gallery initial grid prepared · rows=${inventory.media.size} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
        }
        inventory
    }
    val galleryAssignments = galleryBrowse.value.assignments
    val galleryCatalogComplete = galleryRowsComplete && galleryBrowse.ready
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
    val galleryModeActive = appMode==AppMode.GALLERY
    val galleryStart = remember(gallerySource,galleryAccessEpoch,galleryModeActive) { android.os.SystemClock.elapsedRealtime() }
    var galleryReadyReported by remember(gallerySource,galleryAccessEpoch,galleryModeActive) { mutableStateOf(false) }
    LaunchedEffect(galleryCatalogComplete,gallerySource,galleryAccessEpoch,galleryModeActive) {
        if(galleryModeActive&&galleryCatalogComplete&&!galleryReadyReported) {
            galleryReadyReported=true
            com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.CATALOG,
                galleryStart, galleryBrowse.value.media.size)
            AppLog.i("Library","Gallery albums ready · source=$gallerySource · albums=${galleryBrowse.value.albums.size} · media=${galleryBrowse.value.media.size} · ms=${android.os.SystemClock.elapsedRealtime()-galleryStart}")
        }
    }
    val galleryForeground = appMode == AppMode.GALLERY && currentRoute == AppDestination.Home.route
    // The durable album summary is independent of the current in-memory merge.
    // Always invoke both effects; a provider-only preview is a fallback, never
    // a source of album counts or a grant for media actions.
    // The initial route is null until NavHost publishes Home. Start the
    // guarded SQL read at that point too; only Home can display its result.
    val startupForeground=appMode==AppMode.GALLERY&&(currentRoute==null||currentRoute==AppDestination.Home.route)
    val savedStartup = rememberGalleryStartupDisplay(gallerySource, startupForeground,
        libraryModel, libraryPrivateKeys, visibilityGuard, historySnapshot, catalogFolders,
        archive, galleryAccessEpoch, phoneGallery, galleryBrowse.value,
        galleryCatalogComplete, visualAppComplete, galleryPublicRefs,
        allowRead = !galleryReadyReported || !galleryBrowse.usable,
        persistAllowed = appMode == AppMode.GALLERY)
    val providerStartup = rememberVisualProviderPreview(
        gallerySource == LibrarySource.PHONE && galleryForeground && savedStartup == null &&
            (!galleryReadyReported || !galleryBrowse.usable),
        libraryModel, phoneGallery, libraryPrivateKeys, visibilityGuard, archive, galleryCatalogComplete)
    val startup = savedStartup ?: providerStartup
    return GalleryReadModel(galleryBrowse, galleryRetentionAccess, galleryCatalogComplete,
        galleryForegroundPending, galleryReadyReported, galleryAssignments, galleryBuckets, startup)
}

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
