package com.domenota.medialoader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.core.model.MediaType

internal data class GalleryVisualState(
    val refs: List<LibraryMediaRef>, val display: GalleryDisplayInventory,
    val access: FolderVisibilityLibraryGuard?, val guard: Set<String>?, val scoped: List<LibraryMediaRef>,
    val displayCurrent: Boolean,
)

@Composable
internal fun rememberGalleryVisualState(queries: VisualCatalogQueries, visibilityGuard: FolderVisibilityLibraryGuard?,
    libraryPrivateKeys: Set<String>?, phoneGallery: PhoneLibraryState, archiveSession: SimpleArchiveSession): GalleryVisualState {
    val visualCatalog = queries.index
    val simpleArchiveLoaded = archiveSession.loaded
    val archivedRecords = archiveSession.records
    val guardedVisualRefs = remember(visualCatalog, visibilityGuard, libraryPrivateKeys, phoneGallery) {
        guardedRetainedIndexRefs(visualCatalog, visibilityGuard, libraryPrivateKeys,
            phoneGallery, PhoneLibraryState(), allowUnaffectedKinds = true)
    }
    val visualPublicRefs = remember(guardedVisualRefs, archivedRecords, simpleArchiveLoaded) {
        if (!simpleArchiveLoaded) emptyList()
        else if (archivedRecords.isEmpty()) guardedVisualRefs.orEmpty()
        else guardedVisualRefs.orEmpty().filterNot { archiveSession.isArchived(it.item) }
    }
    val usePreparedDisplay = guardedVisualRefs != null && simpleArchiveLoaded && archivedRecords.isEmpty() &&
        visualCatalog.visibility == visibilityGuard && guardedVisualRefs === visualCatalog.refs
    val storageGranted = FolderVisibilityStorageAccess.granted()
    val eligible = guardedVisualRefs != null && simpleArchiveLoaded && visibilityGuard != null &&
        libraryPrivateKeys != null && visualCatalog.galleryAccessEpoch == phoneGallery.accessEpoch &&
        !(phoneGallery.requiresValidation && visualCatalog.galleryRevision != phoneGallery.revision)
    val external = visibilityGuard?.external.orEmpty()
    val projected = com.domenota.medialoader.ui.components.backgroundLibraryProjection(
        GalleryDisplayInventory.EMPTY, libraryPrivateKeys.takeIf { eligible },
        visualPublicRefs, external, usePreparedDisplay,
        accessGuard = visibilityGuard.takeIf { eligible },
        retentionGuard = Triple(libraryPrivateKeys, phoneGallery.accessEpoch, storageGranted).takeIf { eligible },
        reuseExactInput = true,
        revalidateRetained = { previous -> previous.retainCurrent(visualPublicRefs, external) },
        equivalentContent = { old, next -> old.refs == next.refs && old.appItems == next.appItems &&
            old.deviceAlbums == next.deviceAlbums },
        kind = com.domenota.medialoader.core.logging.LibraryProjectionKind.OTHER
    ) {
        if (usePreparedDisplay) queries.display else GalleryDisplayInventory.build(visualPublicRefs, external)
    }
    // A routine refresh may keep the removal-only display while preparing the
    // new data. A real authorization change still clears it synchronously.
    val displayCurrent = eligible && (usePreparedDisplay || projected.ready)
    val visualDisplay = if (eligible && usePreparedDisplay) queries.display else projected.value
    val visualAccess = visibilityGuard.takeIf { eligible && (usePreparedDisplay || projected.usable) }
    val visualGuard = remember(libraryPrivateKeys, visualAccess, archivedRecords, guardedVisualRefs) {
        libraryPrivateKeys?.takeIf { visualAccess != null }?.let { privacy ->
            buildSet {
                addAll(privacy)
                addAll(requireNotNull(visualAccess).blockedKeys())
                guardedVisualRefs.orEmpty().filter { archiveSession.isArchived(it.item) }.forEach { ref ->
                    add(ref.key)
                    addAll(ref.aliases)
                    ref.item.savedUri?.let { add("uri:$it") }
                }
            }
        }
    }
    val visualFolderRefs = if (visualAccess != null && visualCatalog.visibility == visibilityGuard &&
        visualCatalog.privacyKeys == libraryPrivateKeys && visualCatalog.galleryAccessEpoch == phoneGallery.accessEpoch &&
        FolderVisibilityStorageAccess.granted())
        visualCatalog.hiddenRefs else emptyList()
    return GalleryVisualState(visualPublicRefs, visualDisplay, visualAccess, visualGuard, visualFolderRefs, displayCurrent)
}

@Composable
internal fun rememberScopedLibraryRefs(visibility: FolderVisibilityLibraryGuard?, privacy: Set<String>?,
    gallery: PhoneLibraryState, mixed: LibraryIndex, visual: LibraryIndex): List<LibraryMediaRef> {
    val storage = FolderVisibilityStorageAccess.granted()
    return remember(visibility, privacy, gallery.accessEpoch, mixed, visual, storage) {
        if (visibility == null || visibility.policy.unknownPending || !storage) emptyList() else
            (visual.hiddenRefs.takeIf { visual.visibility == visibility && visual.privacyKeys == privacy &&
                visual.galleryAccessEpoch == gallery.accessEpoch }.orEmpty() +
                mixed.hiddenRefs.filter { mixed.visibility == visibility && mixed.privacyKeys == privacy && it.item.mediaType == MediaType.AUDIO })
    }
}
