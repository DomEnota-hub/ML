package com.domenota.medialoader.ui.screens.gallery

import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.DownloadEntity

/** Warm, admitted public album summaries. The full album builder remains
 * the reference implementation and fallback for broad changes or reordering.
 * No disk state or private/explicit-hidden scopes enter this index. */
internal class GalleryAlbumDeltaIndex {
    internal data class Update(val albums: List<GalleryAlbum>, val affectedAlbums: Int)
    private data class Snapshot(
        val fence: Any, val items: List<DownloadEntity>, val folders: List<CatalogFolderEntity>,
        val catalog: Map<String, CatalogAssignmentEntity>, val buckets: Map<String, DeviceAlbum>,
        val albums: List<GalleryAlbum>,
    )
    private var previous: Snapshot? = null

    @Synchronized fun clear() { previous = null }

    @Synchronized
    fun seed(fence: Any, items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
        assignments: List<CatalogAssignmentEntity>, buckets: Map<String, DeviceAlbum>,
        albums: List<GalleryAlbum>) {
        previous = Snapshot(fence, items, folders, assignments.associateBy { it.downloadId }, buckets, albums)
    }

    /** Return null when we cannot prove equivalence to a fresh full build.
     * The caller then restores an exact disk receipt or builds from live rows. */
    @Synchronized
    fun update(fence: Any, items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
        assignments: List<CatalogAssignmentEntity>, buckets: Map<String, DeviceAlbum>): Update? {
        val old = previous
        if (old == null || old.fence != fence || old.folders != folders) {
            previous = null
            return null
        }
        val catalog = assignments.associateBy { it.downloadId }
        val before = old.items.associateBy { it.id }
        val after = items.associateBy { it.id }
        if (before.size != old.items.size || after.size != items.size) {
            previous = null
            return null
        }
        val changed = HashSet<String>()
        for ((id, row) in before) {
            if (after[id] != row || old.catalog[id]?.folderId != catalog[id]?.folderId ||
                old.buckets[id] != buckets[id]) changed.add(id)
        }
        for (id in after.keys) if (id !in before) changed.add(id)
        // The first current row determines the cover and the stable tie
        // order of identically named device albums.
        if (changed.size > maxOf(32, items.size / 4) ||
            old.items.filterNot { it.id in changed } != items.filterNot { it.id in changed }) {
            previous = null
            return null
        }
        fun keys(id: String, catalog: Map<String, CatalogAssignmentEntity>,
            buckets: Map<String, DeviceAlbum>): List<String> = buildList {
            catalog[id]?.folderId?.let { add("folder:$it") }
            buckets[id]?.id?.let { add("device:$it") }
        }
        val touched = HashSet<String>()
        for (id in changed) {
            if (id in before) touched.addAll(keys(id, old.catalog, old.buckets))
            if (id in after) touched.addAll(keys(id, catalog, buckets))
        }
        // Each touched group is rebuilt from ALL its current members, not
        // just the changed row. This handles cover deletion and moves.
        val next = old.albums.filterNot { it.key in touched }.associateByTo(LinkedHashMap()) { it.key }
        if (touched.isNotEmpty()) {
            val affectedRows = items.filter { row ->
                val folder = catalog[row.id]?.folderId
                val device = buckets[row.id]?.id
                (folder != null && "folder:$folder" in touched) ||
                    (device != null && "device:$device" in touched)
            }
            val rebuilt = GalleryLibraryState.albums(affectedRows,
                folders.filter { "folder:${it.id}" in touched }, assignments, buckets)
            for (album in rebuilt) if (album.key in touched) next[album.key] = album
        }
        // Rebind even an unchanged cover to the current admitted row.
        fun rebind(album: GalleryAlbum): GalleryAlbum? {
            val cover = album.cover ?: return album
            val row = after[cover.id] ?: return null
            if (row.savedUri != cover.savedUri) return null
            return if (row === cover) album else album.copy(cover = row)
        }
        val app = ArrayList<GalleryAlbum>(folders.size)
        for (folder in folders) {
            val album = next["folder:${folder.id}"]?.let(::rebind) ?: run {
                previous = null
                return null
            }
            app.add(album)
        }
        val positions = items.mapIndexed { index, row -> row.id to index }.toMap()
        val device = ArrayList<GalleryAlbum>()
        for (album in next.values) {
            if (!album.key.startsWith("device:")) continue
            val rebound = rebind(album)
            if (rebound == null || rebound.cover == null) { previous = null; return null }
            device.add(rebound)
        }
        device.sortWith(compareBy<GalleryAlbum> { it.name.lowercase() }
            .thenBy { positions.getValue(requireNotNull(it.cover).id) })
        val result = app + device
        previous = Snapshot(fence, items, folders, catalog, buckets, result)
        return Update(result, touched.size)
    }
}
