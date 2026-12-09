package com.domenota.medialoader.ui.screens.gallery

import android.content.Context
import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.data.library.LibrarySource
import com.domenota.medialoader.data.library.PersistentProjectionCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Rebuildable album structure, NOT a media/access certificate.
 * The caller supplies an already admitted, complete public visual generation.
 * The disk contains counts and positions only: no names, paths, URIs, media IDs,
 * thumbnails, or hidden-folder contents. Every cover is rebound to a current row.
 * A changed source, membership, ordering, bucket, assignment, or privacy guard
 * invalidates the entire receipt. Partial/explicit-hidden scopes bypass the cache.
 */
internal class GalleryAlbumSnapshotCache(context: Context) {
    private val app = context.applicationContext
    private val storage = PersistentProjectionCache(app, "gallery-albums-v1")
    @Volatile private var lastReadTag: String? = null
    private val delta = GalleryAlbumDeltaIndex()

    private data class WarmFence(val source: LibrarySource, val privacy: Set<String>,
        val epoch: Long, val blocked: Set<String>, val admission: Any?)
    private fun fence(receipt: Receipt, privacy: Set<String>, admission: Any?) =
        WarmFence(receipt.source, privacy, receipt.privacyEpoch, receipt.inFlightBlocked, admission)
    private fun count(work: com.domenota.medialoader.core.logging.LibraryWork) =
        com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(work)

    internal data class Receipt(
        val source: LibrarySource, val tag: String, val privacyEpoch: Long,
        val inFlightBlocked: Set<String>,
    )
    internal data class Restored(val receipt: Receipt?, val albums: List<GalleryAlbum>?)

    private fun stillValid(receipt: Receipt): Boolean =
        DuplicatePrivacyGuard.generation(app) == receipt.privacyEpoch &&
            DuplicatePrivacyGuard.currentBlockedKeys() == receipt.inFlightBlocked

    suspend fun restore(
        items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
        assignments: List<CatalogAssignmentEntity>, source: LibrarySource,
        buckets: Map<String, DeviceAlbum>, hiddenFolders: Set<String>, privacy: Set<String>,
        admission: Any? = null,
    ): Restored = withContext(Dispatchers.IO) {
        if (hiddenFolders.isNotEmpty() || items.isEmpty() ||
            items.any { !publicVisual(it) || it.id in privacy || "app:${it.id}" in privacy ||
                it.savedUri in privacy || "uri:${it.savedUri}" in privacy } ||
            items.mapTo(HashSet()) { it.id }.size != items.size ||
            folders.mapTo(HashSet()) { it.id }.size != folders.size
        ) {
            delta.clear()
            return@withContext Restored(null, null)
        }
        val epoch = DuplicatePrivacyGuard.generation(app)
        val inFlight = DuplicatePrivacyGuard.currentBlockedKeys()
        // A durable acknowledged exclusion may remain in the process-wide
        // blocked set. Only an unacknowledged in-flight change prevents a seed.
        if (!privacy.containsAll(inFlight)) {
            delta.clear()
            return@withContext Restored(null, null)
        }
        val receipt = Receipt(source, fingerprint(items, folders, assignments, source, buckets, privacy, epoch),
            epoch, inFlight)
        val warm = delta.update(fence(receipt, privacy, admission), items, folders, assignments, buckets)
        if (warm != null) {
            if (!stillValid(receipt)) { delta.clear(); return@withContext Restored(null, null) }
            count(if (warm.affectedAlbums == 0) com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_REUSE
                else com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_DELTA)
            return@withContext Restored(receipt, warm.albums)
        }
        val payload = withTimeoutOrNull(120L) {
            storage.read(source.name.lowercase(), receipt.tag)
        }
        val albums = payload?.let { decode(it, items, folders, assignments, buckets) }
            ?.takeIf { stillValid(receipt) }
        lastReadTag = receipt.tag.takeIf { albums != null }
        if (albums != null) {
            delta.seed(fence(receipt, privacy, admission), items, folders, assignments, buckets, albums)
            count(com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_REUSE)
        }
        Restored(receipt.takeIf(::stillValid), albums)
    }

    /** A cold miss builds from current live data; seed only that exact admitted
     * generation, never a partial or explicit-hidden inventory. */
    fun rememberFull(receipt: Receipt?, inventory: GalleryBrowseInventory,
        folders: List<CatalogFolderEntity>, privacy: Set<String>, admission: Any?) {
        count(com.domenota.medialoader.core.logging.LibraryWork.GALLERY_ALBUM_FULL)
        if (receipt == null || !stillValid(receipt)) { delta.clear(); return }
        delta.seed(fence(receipt, privacy, admission), inventory.items, folders,
            inventory.assignments, inventory.buckets, inventory.albums)
    }

    /** Called only after a complete generation has already been published.
     * Disk maintenance never delays first paint. */
    suspend fun persist(receipt: Receipt, inventory: GalleryBrowseInventory,
        folders: List<CatalogFolderEntity>, valid: () -> Boolean) = withContext(Dispatchers.IO) {
        if (lastReadTag == receipt.tag || !valid() || !stillValid(receipt)) return@withContext
        val rowPositions = inventory.items.mapIndexed { index, row -> row.id to index }.toMap()
        val folderPositions = folders.mapIndexed { index, folder -> folder.id to index }.toMap()
        val values = JSONArray()
        for (album in inventory.albums) {
            val cover = album.cover?.let { rowPositions[it.id] ?: return@withContext } ?: -1
            val folder = album.key.startsWith("folder:")
            val position = if (folder) folderPositions[album.key.removePrefix("folder:")] ?: return@withContext
                else if (album.key.startsWith("device:") && cover >= 0) cover else return@withContext
            values.put(JSONArray().put(if (folder) 0 else 1).put(position).put(album.count).put(cover))
        }
        val payload = JSONObject().put("albums", values)
            .put("checksum", PersistentProjectionCache.digest(values.toString()))
        try {
            storage.write(receipt.source.name.lowercase(), receipt.tag, payload) {
                valid() && stillValid(receipt)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A missing/corrupt cache never blocks the live catalogue. */ }
    }

    private fun decode(payload: JSONObject, items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
        assignments: List<CatalogAssignmentEntity>, buckets: Map<String, DeviceAlbum>): List<GalleryAlbum>? =
        try {
            val rows = payload.getJSONArray("albums")
            require(payload.getString("checksum") == PersistentProjectionCache.digest(rows.toString()))
            require(rows.length() in folders.size..(folders.size + items.size))
            val catalog = assignments.associateBy { it.downloadId }
            val result = ArrayList<GalleryAlbum>(rows.length())
            val keys = HashSet<String>()
            var folderTotal = 0L
            var deviceTotal = 0L
            for (index in 0 until rows.length()) {
                val row = rows.getJSONArray(index)
                require(row.length() == 4)
                val kind = row.getInt(0)
                val position = row.getInt(1)
                val count = row.getInt(2)
                val coverIndex = row.getInt(3)
                require(count in 0..items.size)
                require(coverIndex == -1 || coverIndex in items.indices)
                val cover = items.getOrNull(coverIndex)
                require((count == 0) == (cover == null))
                require(cover == null || publicVisual(cover))
                val album = if (index < folders.size) {
                    require(kind == 0 && position == index)
                    val folder = folders[position]
                    require(cover == null || catalog[cover.id]?.folderId == folder.id)
                    folderTotal += count
                    GalleryAlbum("folder:${folder.id}", folder.name, "Приложение", count, cover)
                } else {
                    require(kind == 1 && count > 0 && position == coverIndex)
                    val bucket = requireNotNull(buckets[requireNotNull(cover).id])
                    deviceTotal += count
                    GalleryAlbum("device:${bucket.id}", bucket.name, "Телефон", count, cover)
                }
                require(keys.add(album.key))
                result.add(album)
            }
            require(folderTotal <= items.size && deviceTotal <= items.size)
            require(result.drop(folders.size).zipWithNext().all { (a,b) -> a.name.lowercase() <= b.name.lowercase() })
            result
        } catch (_: Exception) { null }

    companion object {
        private fun publicVisual(row: DownloadEntity): Boolean =
            !row.isPrivate && !row.hidden && row.state == DownloadState.COMPLETED &&
                (row.mediaType == MediaType.PHOTO || row.mediaType == MediaType.VIDEO) && !row.savedUri.isNullOrBlank()

        /** Length-prefixed fields; no delimiter ambiguity or raw identifiers on disk. */
        private fun fingerprint(items: List<DownloadEntity>, folders: List<CatalogFolderEntity>,
            assignments: List<CatalogAssignmentEntity>, source: LibrarySource,
            buckets: Map<String, DeviceAlbum>, privacy: Set<String>, epoch: Long): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val length = ByteBuffer.allocate(4)
            fun int(value: Int) { length.clear(); length.putInt(value); digest.update(length.array()) }
            fun field(value: String?) {
                val bytes = value?.toByteArray(Charsets.UTF_8)
                int(bytes?.size ?: -1)
                if (bytes != null) digest.update(bytes)
            }
            field("gallery-albums-v1"); field(source.name); field(epoch.toString())
            int(privacy.size); privacy.sorted().forEach(::field)
            int(items.size)
            for (row in items) {
                field(row.id); field(row.savedUri); field(row.mediaType.name)
                field(row.groupId); field(row.createdAtEpochMillis.toString()); field(row.sizeBytes?.toString())
                val bucket = buckets[row.id]
                field(bucket?.id); field(bucket?.name)
            }
            int(folders.size); folders.forEach { field(it.id); field(it.name) }
            int(assignments.size); assignments.forEach {
                field(it.downloadId); field(it.folderId); int(if (it.isFavorite) 1 else 0)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
