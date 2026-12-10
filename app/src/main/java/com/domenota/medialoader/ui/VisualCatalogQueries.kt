package com.domenota.medialoader.ui

import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.library.LibraryMediaRef

/** Immutable addressed queries built on the visual worker, never from startup
 * thumbnails. The map is an accelerator; each query still needs live fences. */
internal data class VisualCatalogQueries(val index: LibraryIndex = LibraryIndex()) {
    val assignments = catalogAssignmentsForRefs(index.refs + index.hiddenRefs,
        index.visibility?.assignments.orEmpty(), null, emptyMap(), index.visibility)
    private val aliases = buildMap<String, LibraryMediaRef> {
        for (ref in index.refs) {
            ref.aliases.forEach { put(it, ref) }
            put(ref.key, ref)
        }
    }

    fun publicRef(id: String, privacy: Set<String>?, visibility: FolderVisibilityLibraryGuard?,
        gallery: PhoneLibraryState, accessEpoch: Long, expectedUri: String? = null): LibraryMediaRef? {
        if (!index.ready || !index.visualAppComplete || privacy == null || index.privacyKeys != privacy ||
            visibility == null || visibility.policy.unknownPending || index.visibility != visibility ||
            index.galleryAccessEpoch != accessEpoch || gallery.accessEpoch != accessEpoch) return null
        val ref = aliases[id] ?: return null
        if (expectedUri != null && ref.item.savedUri != expectedUri) return null
        if (ref.appDownloadId == null && (!gallery.loaded || !gallery.complete || gallery.loading ||
                gallery.message != null || index.galleryRevision != gallery.revision)) return null
        val denied = visibility.blockedKeys()
        return ref.takeIf { !it.item.hidden && !it.item.isPrivate &&
            it.key !in privacy && it.key !in denied && it.aliases.none { alias -> alias in privacy || alias in denied } &&
            !visibility.excluded(it) && visibility.canOpen(it.item, null, emptyList()) }
    }
}
