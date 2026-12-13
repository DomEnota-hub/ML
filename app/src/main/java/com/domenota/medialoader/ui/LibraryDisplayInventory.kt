package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.ExternalMediaEntry
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.ui.screens.gallery.DeviceAlbum

/** Shared APP membership policy for already admitted rows. */
private fun appDisplayItems(refs: List<LibraryMediaRef>, external: List<ExternalMediaEntry>): List<DownloadEntity> {
    val byAlias = buildMap {
        external.forEach { entry -> (entry.ref.aliases + entry.ref.key).forEach { put(it, entry) } }
    }
    return refs.filter { ref -> ref.appDownloadId != null ||
        ref.aliases.any { byAlias[it]?.folderId != null } }.map { it.item }
}

/** Mixed display for music, duplicate reports and legacy consumers.
 * No gallery slices or device album maps are materialized here. */
internal class LibraryDisplayInventory private constructor(
    val items: List<DownloadEntity>,
    val audio: List<DownloadEntity>,
    val appItems: List<DownloadEntity>,
    val appAudio: List<DownloadEntity>,
) {
    companion object {
        val EMPTY = LibraryDisplayInventory(emptyList(), emptyList(), emptyList(), emptyList())
        fun build(refs: List<LibraryMediaRef>, external: List<ExternalMediaEntry>): LibraryDisplayInventory {
            if (refs.isEmpty()) return EMPTY
            val items = refs.map { it.item }
            val app = appDisplayItems(refs, external)
            return LibraryDisplayInventory(items, items.filter { it.mediaType == MediaType.AUDIO },
                app, app.filter { it.mediaType == MediaType.AUDIO })
        }
    }
}

/** Visual worker's only display projection. Never authorizes file access.
 * The caller supplies already guarded references, not raw MediaStore rows. */
internal class GalleryDisplayInventory private constructor(
    val refs: List<LibraryMediaRef>,
    val items: List<DownloadEntity>,
    val appItems: List<DownloadEntity>,
    val deviceAlbums: Map<String, DeviceAlbum>,
    private val external: List<ExternalMediaEntry> = emptyList(),
) {
    /** Only remove from the already admitted display. A new or changed ref
     * is admitted by the next complete worker publication, never this bridge. */
    fun retainCurrent(current: List<LibraryMediaRef>, external: List<ExternalMediaEntry>): GalleryDisplayInventory {
        val byKey = current.associateBy { it.key }
        val kept = refs.filter { byKey[it.key] == it }
        return if (kept.size == refs.size && this.external == external) this
            else build(kept, external)
    }
    companion object {
        val EMPTY = GalleryDisplayInventory(emptyList(), emptyList(), emptyList(), emptyMap())
        fun build(refs: List<LibraryMediaRef>, external: List<ExternalMediaEntry>): GalleryDisplayInventory {
            if (refs.isEmpty()) return EMPTY
            val visual = if (refs.none { it.item.mediaType == MediaType.AUDIO }) refs
                else refs.filter { it.item.mediaType != MediaType.AUDIO }
            if (visual.isEmpty()) return EMPTY
            val items = visual.map { it.item }
            val ids = items.mapTo(hashSetOf()) { it.id }
            val albums = buildMap {
                visual.forEach { ref -> ref.deviceAlbumId?.takeIf { ref.key in ids }?.let {
                    put(ref.key, DeviceAlbum(it, ref.deviceAlbumName ?: "Без альбома"))
                } }
            }
            return GalleryDisplayInventory(visual, items, appDisplayItems(visual, external), albums, external)
        }
    }
}
