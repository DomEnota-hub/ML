package com.domenota.medialoader.ui.screens.gallery

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.playback.GridMediaQueue
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.library.UnifiedMediaLibrary

object GalleryViewerState {
    /** A selection is the admitted locator, not a mutable pager index. */
    data class Selection(val id: String, val uri: String?, val privateMedia: Boolean, val type: MediaType) {
        fun matches(row: DownloadEntity): Boolean =
            id == row.id && !uri.isNullOrBlank() && uri == row.savedUri &&
                privateMedia == row.isPrivate && type == row.mediaType && type != MediaType.AUDIO &&
                !row.hidden && row.state == DownloadState.COMPLETED
        fun resolve(rows: List<DownloadEntity>): DownloadEntity? = rows.singleOrNull(::matches)
        companion object {
            fun of(row: DownloadEntity) = Selection(row.id, row.savedUri, row.isPrivate, row.mediaType)
        }
    }

    /** A changed locator under an existing ID is not a deletion or a new selection. */
    fun rebindSelection(requested: Selection, accepted: Selection?, previousIds: List<String>,
        rows: List<DownloadEntity>, allowNeighborOnRemoval: Boolean): DownloadEntity? {
        val selected = accepted ?: requested
        selected.resolve(rows)?.let { return it }
        if (accepted == null || !allowNeighborOnRemoval || rows.any { it.id == selected.id }) return null
        val next = neighbor(selected.id, previousIds, rows.mapTo(hashSetOf()) { it.id })
        return rows.singleOrNull { it.id == next }?.takeIf { Selection.of(it).matches(it) }
    }

    /** The engine lifetime is independent of page index and queue readiness. */
    fun playbackIdentity(selected: Selection?, row: DownloadEntity?): Selection? =
        selected?.takeIf { row != null && it.type == MediaType.VIDEO && it.matches(row) }

    /** While a new queue is measured, retain only the previously selected exact source. */
    fun canPresentSelectedVideo(selected: Selection?, row: DownloadEntity, synchronized: Boolean,
        page: Int, settledPage: Int, dragging: Boolean): Boolean =
        selected?.matches(row) == true && row.mediaType == MediaType.VIDEO &&
            (!synchronized || canCreateVideo(page, settledPage, dragging))

    /** The caller must have independently admitted the current exact public row.
     * Queue readiness is not file admission. No unknown, private or scoped row
     * may use this narrow continuity path. */
    fun keepPublicVideoWhileQueuePending(row: DownloadEntity, routeId: String?, routeUri: String?,
        publicGuard: Boolean, allowed: Boolean): Boolean = row.mediaType == MediaType.VIDEO &&
        keepPublicVisualWhileQueuePending(row,routeId,routeUri,publicGuard,allowed)

    fun keepPublicVisualWhileQueuePending(row: DownloadEntity, routeId: String?, routeUri: String?,
        publicGuard: Boolean, allowed: Boolean): Boolean = publicGuard && allowed &&
        row.mediaType != MediaType.AUDIO && !row.isPrivate && !row.hidden &&
        row.state == DownloadState.COMPLETED && !routeUri.isNullOrBlank() &&
        row.id == routeId && row.savedUri == routeUri

    /** Exact current item only, without expanding/copying the entire catalog. */
    fun exactUnifiedCandidate(refs: List<LibraryMediaRef>, blocked: Set<String>?,
        id: String?, uri: String?): DownloadEntity? {
        if (blocked == null || id == null || uri.isNullOrBlank() || id in blocked) return null
        val ref = refs.asSequence().filter { it.key == id || id in it.aliases }.singleOrNull() ?: return null
        return ref.item.takeIf { it.savedUri == uri && it.mediaType != MediaType.AUDIO &&
            !it.hidden && !it.isPrivate && it.state == DownloadState.COMPLETED &&
            ref.key !in blocked && it.id !in blocked && ref.aliases.none(blocked::contains)
        }?.let { if (it.id == id) it else it.copy(id = id) }
    }

    fun combinePublicCandidates(seed: DownloadEntity?, indexed: List<DownloadEntity>,
        history: DownloadEntity?, selectedAppVisual: Boolean, currentId: String?,
        blocked: Set<String>?): List<DownloadEntity> {
        if (blocked == null) return emptyList()
        return (listOfNotNull(seed) + indexed.filterNot {
            it.id == currentId && ((selectedAppVisual && history == null) ||
                (history != null && (history.hidden || history.isPrivate || history.id in blocked ||
                    history.state != DownloadState.COMPLETED || it.savedUri != history.savedUri)))
        }).distinctBy { it.id }
    }

    /** Keep only pager slot identity, not old media content, during a queue rebuild.
     * Every nonselected slot is empty and navigation is disabled. */
    fun pendingPageIds(previousIds: List<String>, currentId: String): List<String> =
        if (previousIds.count { it == currentId } == 1) previousIds else listOf(currentId)

    /** Transient identity of the viewer that explicitly requested deletion. */
    data class DeletionOrigin(val entryId: String, val mediaId: String, val uri: String) {
        fun matches(currentEntry: String, currentId: String?, expectedUri: String?): Boolean =
            entryId == currentEntry && mediaId == currentId && uri.isNotBlank() &&
                (expectedUri == null || expectedUri == uri)
    }

    /** Resolve historical route IDs only from the current validated public index. Never add
     * raw history rows here: they can lag behind an in-flight move to Personal. */
    fun publicCandidates(refs: List<LibraryMediaRef>, privateKeys: Set<String>?, routeIds: Set<String> = emptySet()): List<DownloadEntity> {
        if (privateKeys == null) return emptyList()
        return UnifiedMediaLibrary.merge(refs, emptyList(), privateKeys).flatMap { ref ->
            (ref.aliases.filter { it.startsWith("phone:") || it in routeIds } + ref.key).distinct().map { ref.item.copy(id = it) }
        }
    }
    /** The normal public Gallery route receives LibraryIndex.refs, already
     * grouped off-main by UnifiedMediaLibrary.merge and revalidated against
     * current privacy/visibility. Do NOT repeat that costly 11k-row merge on
     * the player/composition thread. Scoped/unmerged queues use the regular
     * publicCandidates() path instead. */
    fun publicCandidatesFromUnified(refs: List<LibraryMediaRef>, privateKeys: Set<String>?,
        routeIds: Set<String> = emptySet()): List<DownloadEntity> {
        if (privateKeys == null) return emptyList()
        return refs.asSequence()
            .filter { ref ->
                !ref.item.hidden && !ref.item.isPrivate &&
                    ref.item.state == com.domenota.medialoader.core.model.DownloadState.COMPLETED &&
                    !ref.item.savedUri.isNullOrBlank() &&
                    ref.key !in privateKeys && ref.item.id !in privateKeys &&
                    ref.aliases.none { it in privateKeys }
            }
            .flatMap { ref ->
                (ref.aliases.filter { it.startsWith("phone:") || it in routeIds } + ref.key)
                    .distinct().asSequence().map { ref.item.copy(id = it) }
            }.toList()
    }
    /** The caller supplies an already-authorized, isolated vault queue.
     * Preserve that scope through the viewer's own final queue filter. */
    fun queue(ids: List<String>, rows: List<DownloadEntity>, privateMode: Boolean = false): List<DownloadEntity> =
        GridMediaQueue.resolve(ids, rows, privateMode)
    /** A route identifies a file, never a position in a potentially incomplete queue. */
    fun exactItem(id: String?, expectedUri: String?, rows: List<DownloadEntity>): DownloadEntity? =
        rows.singleOrNull { it.id == id && (expectedUri == null || it.savedUri == expectedUri) }

    /** A freshly addressed app row can seed this route only while its live identity and
     * public access still agree. It must not become a general-purpose catalog fallback. */
    fun addressedPublic(row: DownloadEntity?, verified: LibraryMediaRef?, privateKeys: Set<String>?): DownloadEntity? {
        if (row == null || verified == null || privateKeys == null) return null
        if (row.id != verified.key || row.savedUri != verified.item.savedUri || row != verified.item ||
            row.hidden || row.isPrivate || row.state != com.domenota.medialoader.core.model.DownloadState.COMPLETED ||
            row.savedUri.isNullOrBlank() || row.mediaType == com.domenota.medialoader.core.model.MediaType.AUDIO ||
            row.id in privateKeys || verified.aliases.any(privateKeys::contains)) return null
        return row
    }

    fun neighbor(currentId: String?, snapshot: List<String>, available: Set<String>): String? {
        if (currentId in available) return currentId
        val index = snapshot.indexOf(currentId)
        return snapshot.drop((index + 1).coerceAtLeast(0)).firstOrNull { it in available }
            ?: snapshot.take(index.coerceAtLeast(0)).lastOrNull { it in available }
    }
    /** A tentative finger drag must not destroy/recreate the same playing video.
     * Release only after the pager settles on a different exact page; the
     * caller still gates the actual file against the current authorized queue. */
    fun canCreateVideo(page: Int, settledPage: Int, dragging: Boolean) = page == settledPage
}
