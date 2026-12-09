package com.domenota.medialoader.ui.screens.gallery

import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.core.model.*

data class DeviceAlbum(val id: String, val name: String)
data class GalleryAlbum(val key: String, val name: String, val origin: String, val count: Int, val cover: DownloadEntity?)

data class GalleryAlbumLink(val key: String, val title: String)
data class GalleryAlbumRequest(val album: GalleryAlbumLink, val itemId: String)

object GalleryLibraryState {
    /** A real catalog assignment and/or indexed device album, never a guessed folder name. */
    fun albumLinks(row: DownloadEntity, folders: List<CatalogFolderEntity>, assignments: List<CatalogAssignmentEntity>,
                   deviceAlbums: Map<String, DeviceAlbum>, preferred: String? = null): List<GalleryAlbumLink> {
        if (row.hidden || row.isPrivate || row.state != DownloadState.COMPLETED || row.mediaType !in setOf(MediaType.PHOTO, MediaType.VIDEO)) return emptyList()
        val result = buildList {
            val ids = assignments.filter { it.downloadId == row.id }.mapNotNull { it.folderId }.toSet()
            folders.filter { it.id in ids }.forEach { add(GalleryAlbumLink("folder:${it.id}", it.name)) }
            deviceAlbums[row.id]?.let { add(GalleryAlbumLink("device:${it.id}", it.name)) }
        }.distinctBy { it.key }
        return result.sortedBy { it.key != preferred }
    }
    fun gridIndex(groups: List<List<String>>, id: String, grouped: Boolean): Int? {
        var index = 1 // controls cell
        for (group in groups) {
            if (grouped) index++ // date header
            val found = group.indexOf(id)
            if (found >= 0) return index + found
            index += group.size
        }
        return null
    }

    fun filter(items: List<DownloadEntity>, assignments: List<CatalogAssignmentEntity>, selection: String,
               query: String, deviceAlbums: Map<String, DeviceAlbum>,
               hiddenFolderIds: Set<String> = emptySet(), noteMatches: Set<String> = emptySet()): List<DownloadEntity> {
        val catalog = assignments.associateBy { it.downloadId }
        val text = query.trim()
        return items.filter { row ->
            val folder = catalog[row.id]?.folderId
            val visible = folder == null || folder !in hiddenFolderIds || selection == "folder:$folder"
            visible && !row.hidden && !row.isPrivate && row.state == DownloadState.COMPLETED &&
                (row.mediaType == MediaType.PHOTO || row.mediaType == MediaType.VIDEO) && (row.originalName.contains(text, true) || (row.id in noteMatches && folder !in hiddenFolderIds)) &&
                when {
                    selection == "favorites" -> catalog[row.id]?.isFavorite == true
                    selection == "videos" -> row.mediaType == MediaType.VIDEO
                    selection.startsWith("folder:") -> catalog[row.id]?.folderId == selection.removePrefix("folder:")
                    selection.startsWith("device:") -> deviceAlbums[row.id]?.id == selection.removePrefix("device:")
                    else -> true
                }
        }
    }
    fun albums(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>, assignments: List<CatalogAssignmentEntity>,
               deviceAlbums: Map<String, DeviceAlbum>, hiddenFolderIds: Set<String> = emptySet()): List<GalleryAlbum> {
        // Keep every ordinary folder browsable, but never count its hidden members in a device album.
        // Count and choose the first cover in one pass. No catalogue-sized
        // groupBy lists or duplicate filtering just to compute album summaries.
        data class Summary(val first: DownloadEntity, var count: Int = 0)
        val catalog = assignments.associateBy { it.downloadId }
        val byFolder = LinkedHashMap<String, Summary>()
        val byDevice = LinkedHashMap<String, Summary>()
        for (row in items) {
            if (row.hidden || row.isPrivate || row.state != DownloadState.COMPLETED ||
                (row.mediaType != MediaType.PHOTO && row.mediaType != MediaType.VIDEO)) continue
            val folder = catalog[row.id]?.folderId
            if (folder != null) byFolder.getOrPut(folder) { Summary(row) }.count++
            if (folder == null || folder !in hiddenFolderIds) {
                deviceAlbums[row.id]?.let { bucket -> byDevice.getOrPut(bucket.id) { Summary(row) }.count++ }
            }
        }
        val app = folders.map { folder ->
            val summary = byFolder[folder.id]
            GalleryAlbum("folder:${folder.id}", folder.name, "Приложение", summary?.count ?: 0,
                summary?.first?.takeUnless { folder.id in hiddenFolderIds })
        }
        val device = byDevice.map { (id, summary) ->
            GalleryAlbum("device:$id", deviceAlbums.getValue(summary.first.id).name,
                "Телефон", summary.count, summary.first)
        }.sortedBy { it.name.lowercase() }
        return app + device
    }
}
