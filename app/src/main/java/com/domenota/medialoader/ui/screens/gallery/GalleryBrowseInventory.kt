package com.domenota.medialoader.ui.screens.gallery

import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.data.library.LibrarySource
import com.domenota.medialoader.data.library.LibraryMediaRef

/** Mode-independent prepared gallery snapshot. All indexes and album summaries
 * come from the same generation; the caller gates retention on access and visibility. */
internal class GalleryBrowseInventory private constructor(
    val items: List<DownloadEntity>,
    val assignments: List<CatalogAssignmentEntity>,
    val catalog: Map<String, CatalogAssignmentEntity>,
    val buckets: Map<String, DeviceAlbum>,
    val media: List<DownloadEntity>,
    val albums: List<GalleryAlbum>,
    val videos: List<DownloadEntity>,
    val favorites: List<DownloadEntity>,
    private val hiddenFolders: Set<String>,
    val albumCacheReceipt: GalleryAlbumSnapshotCache.Receipt? = null,
) {
    // Index constructed with the browse generation, normally on the projection worker.
    private val allowedRows = items.associate { it.id to it.savedUri }
    fun containsAddress(row:DownloadEntity):Boolean =
        allowedRows.containsKey(row.id) && allowedRows[row.id]==row.savedUri

    /** Content equivalence across routine MediaStore/catalog re-emissions.
     * Preserve the previously verified grid and date-group cache if the actual
     * public album/media identity has not changed. Checked on Default, off UI. */
    fun equivalentContent(other: GalleryBrowseInventory): Boolean =
        items == other.items && assignments == other.assignments &&
        catalog == other.catalog && buckets == other.buckets &&
        media == other.media && albums == other.albums &&
        videos == other.videos && favorites == other.favorites &&
        hiddenFolders == other.hiddenFolders

    // Bounded per-generation cache: returning to Gallery does not reconstruct
    // dates/labels/queue. New browse/visibility generations own a separate cache.
    private val gridCache=object:LinkedHashMap<GalleryGridKey,GalleryGridInventory>(2,.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<GalleryGridKey,GalleryGridInventory>?):Boolean=size>2
    }
    fun cachedGrid(key:GalleryGridKey):GalleryGridInventory?=synchronized(gridCache){gridCache[key]}
    fun prepareGrid(key:GalleryGridKey):GalleryGridInventory {
        cachedGrid(key)?.let{return it}
        val built=com.domenota.medialoader.core.logging.DetailedPerformance.measure(com.domenota.medialoader.core.logging.PerfWork.GALLERY_DATES){GalleryGridInventory.build(this,key)}
        return synchronized(gridCache){gridCache[key]?:built.also{gridCache[key]=it}}
    }
    /** Visibility-only transition: remove rows, preserving ordering and warm grids.
     * No provider lookup, identity resolution, sort, decode or bitmap copy. */
    fun retainAllowed(allowed: (DownloadEntity) -> Boolean): GalleryBrowseInventory {
        val kept = items.filter(allowed)
        if (kept.size == items.size) return this
        val ids = kept.mapTo(HashSet()) { it.id }
        val keptMedia = media.filter { it.id in ids }
        val byFolder = kept.asSequence().filter { !it.hidden && !it.isPrivate &&
            it.state == com.domenota.medialoader.core.model.DownloadState.COMPLETED &&
            (it.mediaType == com.domenota.medialoader.core.model.MediaType.PHOTO || it.mediaType == com.domenota.medialoader.core.model.MediaType.VIDEO) }
            .groupBy { catalog[it.id]?.folderId }
        val byDevice = keptMedia.groupBy { buckets[it.id]?.id }
        val nextAlbums = albums.mapNotNull { album ->
            val rows = if (album.key.startsWith("folder:")) byFolder[album.key.removePrefix("folder:")].orEmpty()
                else byDevice[album.key.removePrefix("device:")].orEmpty()
            // A physical album without any authorized member no longer exists
            // in this retained generation. Keep empty user-created folders.
            if(album.key.startsWith("device:")&&rows.isEmpty())null
            else album.copy(count = rows.size, cover = rows.firstOrNull().takeIf { album.cover != null })
        }
        val next = GalleryBrowseInventory(kept, assignments.filter { it.downloadId in ids },
            catalog.filterKeys { it in ids }, buckets.filterKeys { it in ids }, keptMedia,
            nextAlbums, videos.filter { it.id in ids }, favorites.filter { it.id in ids }, hiddenFolders)
        synchronized(gridCache) {
            gridCache.forEach { (key, value) -> next.gridCache[key] = value.retainAllowed(key) { it.id in ids } }
        }
        return next
    }
    /** A removal bridge cannot turn a formerly public row into a hidden-folder
     * member, or promote a scoped row into public media. Only a fresh build can. */
    fun retainCurrentScopes(publicRows: Map<String, String?>,
        scopedRows: Map<String, Pair<String?, String>>): GalleryBrowseInventory = retainAllowed { row ->
        val oldFolder = catalog[row.id]?.folderId
        if (oldFolder != null && oldFolder in hiddenFolders)
            scopedRows[row.id] == (row.savedUri to oldFolder)
        else publicRows.containsKey(row.id) && publicRows[row.id] == row.savedUri
    }

    fun select(selection: String, search: String, noteMatches: Set<String> = emptySet()): List<DownloadEntity> {
        if (search.isBlank()) when (selection) {
            "all" -> return media
            "videos" -> return videos
            "favorites" -> return favorites
        }
        return GalleryLibraryState.filter(items, assignments, selection, search, buckets, hiddenFolders, noteMatches)
    }
    companion object {
        val EMPTY = build(emptyList(), emptyList(), emptyList(), LibrarySource.APP, emptyMap(), emptySet())
        /** Missing or stale assignment must not turn a verified hidden row into an unassigned public row. */
        fun withScopedItems(publicItems: List<DownloadEntity>, hiddenRefs: List<LibraryMediaRef>,
            assignments: List<CatalogAssignmentEntity>, hiddenFolders: Set<String>,
            explicitFolder: (LibraryMediaRef) -> String?): List<DownloadEntity> {
            if (hiddenRefs.isEmpty()) return publicItems
            val byId = assignments.associateBy { it.downloadId }
            val scoped = hiddenRefs.filter { ref ->
                val folder = explicitFolder(ref)
                folder != null && folder in hiddenFolders && byId[ref.item.id]?.folderId == folder
            }.map { it.item }
            return if (scoped.isEmpty()) publicItems else publicItems + scoped
        }
        private fun bucketsFor(items: List<DownloadEntity>, source: LibrarySource,
            deviceAlbums: Map<String, DeviceAlbum>): Map<String, DeviceAlbum> =
            if (source == LibrarySource.APP) emptyMap() else if (deviceAlbums.isNotEmpty()) deviceAlbums
            else items.mapNotNull { row -> row.groupId?.let { row.id to DeviceAlbum(it, it) } }.toMap()

        fun build(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
            assignments: List<CatalogAssignmentEntity>, source: LibrarySource,
            deviceAlbums: Map<String, DeviceAlbum>, hiddenFolders: Set<String>): GalleryBrowseInventory =
            assemble(items, folders, assignments, bucketsFor(items, source, deviceAlbums), hiddenFolders)

        /** Reuse warm album summaries without reading or hashing a second disk catalog. */
        fun buildIncremental(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
            assignments: List<CatalogAssignmentEntity>, source: LibrarySource,
            deviceAlbums: Map<String, DeviceAlbum>, hiddenFolders: Set<String>,
            index: GalleryAlbumDeltaIndex, admission: Any): GalleryBrowseInventory {
            val buckets = bucketsFor(items, source, deviceAlbums)
            val publicScope = hiddenFolders.isEmpty() && items.none { it.isPrivate || it.hidden }
            val update = if (publicScope) index.update(admission, items, folders, assignments, buckets)
                else { index.clear(); null }
            val inventory = assemble(items, folders, assignments, buckets, hiddenFolders,
                preparedAlbums = update?.albums)
            if (publicScope && update == null) index.seed(admission, items, folders, assignments, buckets, inventory.albums)
            val work = when {
                update == null -> com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_FULL
                update.affectedAlbums == 0 -> com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_REUSE
                else -> com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_DELTA
            }
            com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(work)
            return inventory
        }

        suspend fun buildCached(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
            assignments: List<CatalogAssignmentEntity>, source: LibrarySource,
            deviceAlbums: Map<String, DeviceAlbum>, hiddenFolders: Set<String>,
            privacy: Set<String>, cache: GalleryAlbumSnapshotCache,
            admission: Any? = null): GalleryBrowseInventory {
            val buckets = bucketsFor(items, source, deviceAlbums)
            val restored = cache.restore(items, folders, assignments, source, buckets, hiddenFolders, privacy, admission)
            val inventory = assemble(items, folders, assignments, buckets, hiddenFolders, restored)
            if (restored.albums == null) cache.rememberFull(restored.receipt, inventory, folders, privacy, admission)
            return inventory
        }

        private fun assemble(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
            assignments: List<CatalogAssignmentEntity>, buckets: Map<String, DeviceAlbum>, hiddenFolders: Set<String>,
            restored: GalleryAlbumSnapshotCache.Restored? = null,
            preparedAlbums: List<GalleryAlbum>? = null): GalleryBrowseInventory {
            val catalog = assignments.associateBy { it.downloadId }
            val media = GalleryLibraryState.filter(items, assignments, "all", "", buckets, hiddenFolders)
            return GalleryBrowseInventory(items, assignments, catalog, buckets, media,
                preparedAlbums ?: restored?.albums ?: GalleryLibraryState.albums(items, folders, assignments, buckets, hiddenFolders),
                media.filter { it.mediaType == com.domenota.medialoader.core.model.MediaType.VIDEO },
                media.filter { catalog[it.id]?.isFavorite == true }, hiddenFolders, restored?.receipt)
        }
    }
}
