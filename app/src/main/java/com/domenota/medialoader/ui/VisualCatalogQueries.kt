package com.domenota.medialoader.ui

import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.library.LibraryMediaRef

/** Immutable addressed queries built on the visual worker, never from startup
 * thumbnails. The map is an accelerator; each query still needs live fences. */
internal data class VisualCatalogQueries(val index: LibraryIndex = LibraryIndex(),
    val kind: com.domenota.medialoader.data.library.IncrementalMediaIndex.Result? = null,
    val historyRefs: List<LibraryMediaRef> = emptyList()) {
    fun matches(phone: PhoneLibraryState, privacy: Set<String>?, visibility: FolderVisibilityLibraryGuard?,
        appRefs: List<LibraryMediaRef>): Boolean =
        kind != null && index.ready && index.visualAppComplete && index.privacyKeys == privacy &&
            index.visibility == visibility && index.galleryRevision == phone.revision &&
            index.galleryAccessEpoch == phone.accessEpoch &&
            historyRefs == appRefs.filter { it.item.mediaType != MediaType.AUDIO }

    val display = GalleryDisplayInventory.build(index.refs, index.visibility?.external.orEmpty())
    val assignments = catalogAssignmentsForRefs(index.refs + index.hiddenRefs,
        index.visibility?.assignments.orEmpty(), null, buildMap {
            for (entry in index.visibility?.external.orEmpty()) {
                for (alias in entry.ref.aliases + entry.ref.key) put(alias, entry)
            }
        }, index.visibility)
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

/** Preserve mixed first-qualified-key precedence for hidden scopes. Only audio
 * candidates sharing a visual key need an independent receipt check. */
internal fun visualHiddenCandidateRefs(refs: List<LibraryMediaRef>): List<LibraryMediaRef> {
    val visualKeys = refs.asSequence().filter { it.item.mediaType != MediaType.AUDIO }.map { it.key }.toSet()
    return refs.filter { it.item.mediaType != MediaType.AUDIO || it.key in visualKeys }
}

/** Only identity and chronology facts can affect a visual collision. Retain the
 * original input when a tag/title update changes no visual matching evidence. */
internal fun sameVisualCollisionFacts(before: List<LibraryMediaRef>?, after: List<LibraryMediaRef>?): Boolean {
    if (before == null || after == null) return before == after
    if (before.size != after.size) return false
    return before.indices.all { i ->
        val a = before[i]
        val b = after[i]
        a.key == b.key && a.aliases == b.aliases && a.appDownloadId == b.appDownloadId &&
            a.deviceAlbumId == b.deviceAlbumId && a.deviceAlbumName == b.deviceAlbumName &&
            a.item.id == b.item.id && a.item.savedUri == b.item.savedUri &&
            a.item.mediaType == b.item.mediaType && a.item.sizeBytes == b.item.sizeBytes &&
            a.item.createdAtEpochMillis == b.item.createdAtEpochMillis &&
            a.item.hidden == b.item.hidden && a.item.isPrivate == b.item.isPrivate && a.item.state == b.item.state
    }
}

internal fun sameVisualHistoryIdentity(before: List<com.domenota.medialoader.core.database.DownloadEntity>,
    after: List<com.domenota.medialoader.core.database.DownloadEntity>): Boolean =
    before.size == after.size && before.indices.all { i ->
        val a = before[i]
        val b = after[i]
        a.id == b.id && a.savedUri == b.savedUri && a.mediaType == b.mediaType &&
            a.sizeBytes == b.sizeBytes && a.createdAtEpochMillis == b.createdAtEpochMillis &&
            a.hidden == b.hidden && a.isPrivate == b.isPrivate && a.state == b.state &&
            a.groupId == b.groupId && a.bulkMediaKey == b.bulkMediaKey
    }
