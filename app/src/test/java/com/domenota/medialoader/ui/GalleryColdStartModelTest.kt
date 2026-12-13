package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.catalog.visibility.*
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.ui.screens.gallery.GalleryBrowseInventory
import org.junit.Assert.*
import org.junit.Test

/** Synthetic metadata only. This measures host work, never Xiaomi startup or decoding. */
class GalleryColdStartModelTest {
    @Test fun incrementalAlbumsMatchFullCatalogAfterCoverDeletionMoveAndAccessEpochChange() {
        val index = com.domenota.medialoader.ui.screens.gallery.GalleryAlbumDeltaIndex()
        var rows = (1..80).map { number -> DownloadEntity("id-$number", "device", "$number.jpg",
            MediaType.PHOTO, DownloadState.COMPLETED, "content://media/external/images/media/$number",
            12, 1000L - number, groupId = "bucket-${number % 2}") }
        fun verify(epoch: Long) {
            val full = GalleryBrowseInventory.build(rows, emptyList(), emptyList(), LibrarySource.PHONE, emptyMap(), emptySet())
            val actual = GalleryBrowseInventory.buildIncremental(rows, emptyList(), emptyList(),
                LibrarySource.PHONE, emptyMap(), emptySet(), index, epoch)
            assertEquals(full.albums, actual.albums)
            assertEquals(full.media, actual.media)
        }
        verify(1)
        rows = rows.drop(1)
        verify(1)
        rows = rows.mapIndexed { i, row -> if (i == 0) row.copy(groupId = "moved-bucket") else row }
        verify(1)
        verify(2)
        val scoped = GalleryBrowseInventory.buildIncremental(rows, emptyList(), emptyList(),
            LibrarySource.PHONE, emptyMap(), setOf("hidden"), index, 2)
        assertEquals(GalleryBrowseInventory.build(rows, emptyList(), emptyList(), LibrarySource.PHONE,
            emptyMap(), setOf("hidden")).albums, scoped.albums)
        verify(2)
    }

    @Test fun fullCatalogMatchesLegacyWithTwelveThousandRowsAndOneThousandHistoryLinks() {
        val phone = (1..12_000).map { number ->
            val type = if (number % 5 == 0) MediaType.VIDEO else MediaType.PHOTO
            val kind = if (type == MediaType.PHOTO) "images" else "video"
            val uri = "content://media/external/$kind/media/$number"
            val album = (number % 65).toString()
            LibraryMediaRef("phone:$number", setOf("uri:$uri", "physical:$number"),
                DownloadEntity("phone:$number", "device", "synthetic-$number", type,
                    DownloadState.COMPLETED, uri, 12, number.toLong(), groupId = "album-$album", bulkMediaKey = album),
                null, album, "album-$album")
        }
        val app = phone.take(1000).map { ref ->
            val id = "history:${ref.key}"
            ref.copy(key = id, appDownloadId = id,
                item = ref.item.copy(id = id, createdAtEpochMillis = ref.item.createdAtEpochMillis - 100))
        }
        val guard = FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
        val legacy = UnifiedMediaLibrary.merge(app, phone, emptySet())
        val index = IncrementalMediaIndex()
        val albums = com.domenota.medialoader.ui.screens.gallery.GalleryAlbumDeltaIndex()
        val samples = ArrayList<Long>()
        repeat(if (System.getProperty("ml.perfBenchmarks") == "true") 3 else 1) {
            val start = System.nanoTime()
            val prepared = index.update(app + phone, emptySet(), 1L)
            val queries = VisualCatalogQueries(LibraryIndex(ready = true, refs = prepared.refs,
                appComplete = true, privacyKeys = emptySet(), visibility = guard), prepared, app)
            val catalog = GalleryBrowseInventory.buildIncremental(queries.display.items, emptyList(), queries.assignments,
                LibrarySource.PHONE, queries.display.deviceAlbums, emptySet(), albums, 1L)
            samples.add(System.nanoTime() - start)
            assertEquals(legacy, queries.index.refs)
            assertEquals(12_000, catalog.media.size)
            assertEquals(65, catalog.albums.size)
            assertEquals(12_000, catalog.albums.sumOf { it.count })
            val byId = catalog.media.associateBy { it.id }
            for (history in app) {
                val row = requireNotNull(byId[history.key])
                assertEquals(history.item.createdAtEpochMillis, row.createdAtEpochMillis)
            }
        }
        println("GALLERY_HOST_MODEL rows=12000 history=1000 albums=65 samplesMs=${samples.map { it / 1_000_000.0 }}")
    }
}
