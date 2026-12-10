package com.domenota.medialoader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.core.model.MediaType

internal data class GalleryVisualState(
    val refs: List<LibraryMediaRef>, val display: LibraryDisplayInventory,
    val access: FolderVisibilityLibraryGuard?, val guard: Set<String>?, val scoped: List<LibraryMediaRef>,
)

@Composable
internal fun rememberGalleryVisualState(visualCatalog: LibraryIndex, visibilityGuard: FolderVisibilityLibraryGuard?,
    libraryPrivateKeys: Set<String>?, phoneGallery: PhoneLibraryState, archiveSession: SimpleArchiveSession,
    publicProjectionGuard: Set<String>?): GalleryVisualState {
    val simpleArchiveLoaded = archiveSession.loaded
    val archivedRecords = archiveSession.records
    val guardedVisualRefs = remember(visualCatalog, visibilityGuard, libraryPrivateKeys, phoneGallery) {
        guardedRetainedIndexRefs(visualCatalog, visibilityGuard, libraryPrivateKeys,
            phoneGallery, PhoneLibraryState(), allowUnaffectedKinds = true)
    }
    val visualPublicRefs = remember(guardedVisualRefs, archivedRecords, simpleArchiveLoaded) {
        if (!simpleArchiveLoaded) emptyList() else guardedVisualRefs.orEmpty().filterNot { archiveSession.isArchived(it.item) }
    }
    val visualDisplay = remember(visualCatalog, visualPublicRefs, visibilityGuard, simpleArchiveLoaded) {
        when {
            guardedVisualRefs == null || !simpleArchiveLoaded -> LibraryDisplayInventory.EMPTY
            archivedRecords.isEmpty() && visualCatalog.visibility == visibilityGuard && guardedVisualRefs === visualCatalog.refs -> visualCatalog.display
            else -> LibraryDisplayInventory.build(visualPublicRefs, visibilityGuard?.external.orEmpty())
        }
    }
    val visualAccess = visibilityGuard.takeIf { guardedVisualRefs != null && simpleArchiveLoaded }
    val visualGuard = remember(libraryPrivateKeys, visualAccess, publicProjectionGuard) {
        publicProjectionGuard?.takeIf { visualAccess != null }
    }
    val visualFolderRefs = if (visualAccess != null && visualCatalog.visibility == visibilityGuard &&
        visualCatalog.privacyKeys == libraryPrivateKeys && visualCatalog.galleryAccessEpoch == phoneGallery.accessEpoch &&
        FolderVisibilityStorageAccess.granted())
        visualCatalog.hiddenRefs else emptyList()
    return GalleryVisualState(visualPublicRefs, visualDisplay, visualAccess, visualGuard, visualFolderRefs)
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
