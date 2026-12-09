package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.ui.screens.gallery.*
import org.junit.Assert.*
import org.junit.Test

class GalleryBrowseInventoryTest {
    private fun row(id:String, type:MediaType=MediaType.PHOTO) = DownloadEntity(id,"device",id,type,
        DownloadState.COMPLETED,"content://media/$id",1,0)
    @Test fun preparedSnapshotMatchesAllSelectionsAndNeverPublishesHiddenMembers() {
        val public = listOf(row("public"),row("video",MediaType.VIDEO))
        val secret = row("secret")
        val ref = LibraryMediaRef(secret.id,setOf(secret.id),secret,null)
        val folders = listOf(CatalogFolderEntity("hidden","Hidden","hidden",0))
        val assignments = listOf(CatalogAssignmentEntity(secret.id,"hidden",true),CatalogAssignmentEntity("public",null,true))
        val hidden = setOf("hidden")
        assertSame(public,GalleryBrowseInventory.withScopedItems(public,listOf(ref),emptyList(),hidden){"hidden"})
        assertSame(public,GalleryBrowseInventory.withScopedItems(public,listOf(ref),assignments,hidden){"wrong"})
        val items = GalleryBrowseInventory.withScopedItems(public,listOf(ref),assignments,hidden){"hidden"}
        val buckets = items.associate { it.id to DeviceAlbum("camera","Camera") }
        val inventory = GalleryBrowseInventory.build(items,folders,assignments,LibrarySource.PHONE,buckets,hidden)
        for (selection in listOf("all","videos","favorites","device:camera","folder:hidden")) {
            for (query in listOf("","secret","public","  "))
                assertEquals(GalleryLibraryState.filter(items,assignments,selection,query,buckets,hidden),inventory.select(selection,query))
        }
        assertSame(inventory.media,inventory.select("all",""))
        assertSame(inventory.videos,inventory.select("videos",""))
        assertSame(inventory.favorites,inventory.select("favorites",""))
        assertEquals(listOf("secret"),inventory.select("folder:hidden","").map { it.id })
        assertNull(inventory.albums.single { it.key == "folder:hidden" }.cover)
        assertEquals(2,inventory.albums.single { it.key == "device:camera" }.count)
    }
    @Test fun appSourceDoesNotInventDeviceAlbumAndPhoneFallbackRemainsEquivalent() {
        val row = row("a").copy(groupId="device-folder")
        val app = GalleryBrowseInventory.build(listOf(row),emptyList(),emptyList(),LibrarySource.APP,emptyMap(),emptySet())
        assertTrue(app.buckets.isEmpty());assertTrue(app.albums.isEmpty())
        val phone = GalleryBrowseInventory.build(listOf(row),emptyList(),emptyList(),LibrarySource.PHONE,emptyMap(),emptySet())
        assertEquals(DeviceAlbum("device-folder","device-folder"),phone.buckets.getValue("a"))
        assertEquals("device:device-folder",phone.albums.single().key)
    }

    @Test fun gridCacheReusesExactGenerationAndNeverExpandsExcludedOrScopedRows(){
        val a=row("a").copy(createdAtEpochMillis=1000);val b=row("b").copy(createdAtEpochMillis=2000)
        val folder=CatalogFolderEntity("hidden","Hidden","hidden",0)
        val assignment=CatalogAssignmentEntity("b","hidden",true)
        val browse=GalleryBrowseInventory.build(listOf(a,b),listOf(folder),listOf(assignment),LibrarySource.PHONE,mapOf("a" to DeviceAlbum("camera","Camera")),setOf("hidden"))
        val key=GalleryGridKey("all","",false,0,GalleryAlbumFileSort.entries.first(),emptySet(),java.time.LocalDate.of(2026,11,16),java.time.ZoneId.of("UTC"))
        val first=browse.prepareGrid(key)
        assertEquals(listOf("a"),first.queue);assertSame(first,browse.prepareGrid(key))
        val scoped=browse.prepareGrid(key.copy(selection="folder:hidden",detail=true))
        assertEquals(listOf("b"),scoped.queue);assertSame(first,browse.cachedGrid(key))
        val other=GalleryBrowseInventory.build(listOf(b),listOf(folder),listOf(assignment),LibrarySource.PHONE,emptyMap(),setOf("hidden"))
        assertNull(other.cachedGrid(key));assertTrue(other.prepareGrid(key).queue.isEmpty())
        val excluded=browse.prepareGrid(key.copy(excluded=setOf("device:camera")))
        assertTrue(excluded.queue.isEmpty())
        val albumKey=key.copy(tab=1)
        val overview=browse.prepareGrid(albumKey)
        assertEquals(listOf("a"),overview.allVisible.map { it.id })
        assertTrue(overview.queue.isEmpty())
        assertTrue(overview.sections.isEmpty())
        assertTrue(overview.visible.isEmpty())
        assertNull(overview.dateRange)
        assertEquals(browse.prepareGrid(albumKey.copy(excluded=setOf("device:camera"))),
            overview.retainAllowed(albumKey) { false })
    }
    @Test fun hideFiltersOnlyAffectedRowsAndCarriesWarmGridWithMatchingCountsAndCover() {
        val moving=row("moving");val safe=row("safe")
        val folders=listOf(CatalogFolderEntity("f","Folder","f",0))
        val assignments=listOf(CatalogAssignmentEntity(moving.id,"f",true),CatalogAssignmentEntity(safe.id,"f",true))
        for(source in LibrarySource.entries) {
            val browse=GalleryBrowseInventory.build(listOf(moving,safe),folders,assignments,source,
                mapOf("moving" to DeviceAlbum("camera","Camera"),"safe" to DeviceAlbum("camera","Camera")),emptySet())
            val key=GalleryGridKey("all","",false,0,GalleryAlbumFileSort.entries.first(),emptySet(),java.time.LocalDate.of(2026,11,18),java.time.ZoneId.of("UTC"))
            browse.prepareGrid(key)
            assertSame(browse,browse.retainAllowed { true })
            val hidden=browse.retainAllowed { it.id!="moving" }
            assertEquals(listOf("safe"),hidden.media.map { it.id })
            assertEquals(listOf("safe"),hidden.favorites.map { it.id })
            assertEquals(1,hidden.albums.single { it.key=="folder:f" }.count)
            assertEquals("safe",hidden.albums.single { it.key=="folder:f" }.cover?.id)
            val warm=requireNotNull(hidden.cachedGrid(key))
            assertEquals(listOf("safe"),warm.queue)
            assertEquals(listOf("safe"),warm.sections.values.flatten().map { it.id })
            assertEquals(hidden.prepareGrid(key).labels,warm.labels)
            // SHOW cannot recreate an unverified URI out of an older read model.
            assertSame(hidden,hidden.retainAllowed { true })
            assertEquals(listOf("safe"),hidden.items.map { it.id })
            val emptied=hidden.retainAllowed { false }
            assertTrue(emptied.albums.none { it.key.startsWith("device:") })
            assertEquals(0,emptied.albums.single { it.key=="folder:f" }.count)
        }
    }


    @Test fun preparedDayCountsTrackOnlySelectedPublicAddressesAndRemoval() {
        val zone=java.time.ZoneId.of("UTC")
        val day=java.time.LocalDate.of(2026,11,24)
        val today=day.atStartOfDay(zone).toInstant().toEpochMilli()
        val rows=listOf(row("a").copy(createdAtEpochMillis=today),
            row("b").copy(createdAtEpochMillis=today+1000),
            row("c").copy(createdAtEpochMillis=today-1000))
        val browse=GalleryBrowseInventory.build(rows,emptyList(),emptyList(),LibrarySource.PHONE,emptyMap(),emptySet())
        val key=GalleryGridKey("all","",false,0,GalleryAlbumFileSort.entries.first(),emptySet(),day,zone)
        val grid=browse.prepareGrid(key)
        assertEquals(setOf("a","b"),grid.dayIds.getValue(day).toSet())
        assertEquals(mapOf(day to 2,day.minusDays(1) to 1),grid.daySizes)
        assertEquals(mapOf(day to 2,day.minusDays(1) to 1),grid.selectionCounts(setOf("a","b","c","missing")))
        assertTrue(grid.selectionCounts(emptySet()).isEmpty())
        assertSame(grid,grid.retainAllowed(key,browse::containsAddress))
        val changed=GalleryBrowseInventory.build(listOf(rows[0],rows[1].copy(savedUri="content://media/replaced")),
            emptyList(),emptyList(),LibrarySource.PHONE,emptyMap(),emptySet())
        val safe=grid.retainAllowed(key,changed::containsAddress)
        assertEquals(listOf("a"),safe.queue)
        assertEquals(mapOf(day to 1),safe.selectionCounts(setOf("a","b","c")))
        assertFalse(changed.containsAddress(rows[1]))
    }
    @Test fun removalOnlyGridDatesAndLabelsMatchFreshBuildForEverySort() {
        val day = 86_400_000L
        val rows = listOf(row("a").copy(createdAtEpochMillis = day * 2),
            row("b").copy(createdAtEpochMillis = day), row("c").copy(createdAtEpochMillis = day * 2),
            row("d").copy(createdAtEpochMillis = 0))
        fun browse(items: List<DownloadEntity>) = GalleryBrowseInventory.build(items, emptyList(), emptyList(), LibrarySource.APP, emptyMap(), emptySet())
        val original = browse(rows)
        val kept = rows.filter { it.id != "a" && it.id != "b" }
        for (sort in GalleryAlbumFileSort.entries) {
            val key = GalleryGridKey("all", "", true, 0, sort, emptySet(), java.time.LocalDate.of(2026, 12, 5), java.time.ZoneId.of("UTC"))
            val actual = original.prepareGrid(key).retainAllowed(key) { it.id in kept.map { row -> row.id } }
            val expected = browse(kept).prepareGrid(key)
            assertEquals(expected, actual)
            assertEquals(expected.dayIds, actual.dayIds)
        }
    }

    @Test fun retainedScopesOnlyRemoveRowsAndNeverPromoteOrRevealMovedMembers() {
        val moving=row("moving");val scoped=row("scoped");val safe=row("safe")
        val folders=listOf(CatalogFolderEntity("f","Hidden","f",0))
        val assignments=listOf(CatalogAssignmentEntity(scoped.id,"f",true))
        val buckets=listOf(moving,scoped,safe).associate { it.id to DeviceAlbum("camera","Camera") }
        val previous=GalleryBrowseInventory.build(listOf(moving,scoped,safe),folders,assignments,
            LibrarySource.PHONE,buckets,setOf("f"))
        val bridged=previous.retainCurrentScopes(mapOf("safe" to safe.savedUri),
            mapOf("moving" to (moving.savedUri to "f"),"scoped" to (scoped.savedUri to "f")))
        assertEquals(listOf("safe"),bridged.media.map { it.id })
        assertEquals(listOf("scoped"),bridged.select("folder:f","").map { it.id })
        assertNull(bridged.albums.single { it.key=="folder:f" }.cover)
        assertEquals(1,bridged.albums.single { it.key=="device:camera" }.count)
        // Showing a formerly hidden folder is not proof of a new public locator.
        val showing=previous.retainCurrentScopes(mapOf("moving" to moving.savedUri,
            "scoped" to scoped.savedUri,"safe" to safe.savedUri),emptyMap())
        assertEquals(listOf("moving","safe"),showing.media.map { it.id })
        assertTrue(showing.select("folder:f","").isEmpty())
        assertNull(showing.albumCacheReceipt)
        val replaced=previous.retainCurrentScopes(mapOf("safe" to "content://media/replaced"),
            mapOf("scoped" to (scoped.savedUri to "different-folder")))
        assertTrue(replaced.items.isEmpty())
    }

    @Test fun incrementalAlbumsMatchFreshCountsCoversMembershipAndStableOrder() {
        val delta=GalleryAlbumDeltaIndex()
        val folders=listOf(CatalogFolderEntity("f","Folder","f",0),CatalogFolderEntity("empty","Empty","empty",0))
        val camera=listOf(row("camera-a"),row("camera-b"))
        val other=listOf(row("other-a"),row("other-b"))
        var rows=camera+other
        var assignments=listOf(CatalogAssignmentEntity("camera-a","f",true))
        var buckets=rows.associate { it.id to DeviceAlbum(it.id.substringBefore("-"),"Same") }
        fun full()=GalleryLibraryState.albums(rows,folders,assignments,buckets)
        fun check(fence:String="access1"):GalleryAlbumDeltaIndex.Update {
            val next=requireNotNull(delta.update(fence,rows,folders,assignments,buckets))
            assertEquals(full(),next.albums)
            return next
        }
        val initial=full()
        delta.seed("access1",rows,folders,assignments,buckets,initial)
        rows=rows.filterNot { it.id=="camera-a" }
        val deleted=check()
        assertEquals(2,deleted.affectedAlbums)
        assertEquals("camera-b",deleted.albums.single { it.key=="device:camera" }.cover?.id)
        assertEquals(0,deleted.albums.single { it.key=="folder:f" }.count)
        assertSame(initial.single { it.key=="device:other" },deleted.albums.single { it.key=="device:other" })
        val added=row("new")
        rows=listOf(added)+rows
        buckets=buckets+(added.id to DeviceAlbum("other","Same"))
        assignments=listOf(CatalogAssignmentEntity(added.id,"f",false))
        val inserted=check()
        assertEquals(listOf("device:other","device:camera"),inserted.albums.filter { it.key.startsWith("device:") }.map { it.key })
        assertSame(added,inserted.albums.single { it.key=="device:other" }.cover)
        val renamed=added.copy(originalName="renamed.jpg")
        rows=rows.map { if(it.id==renamed.id)renamed else it }
        buckets=buckets+(renamed.id to DeviceAlbum("new-bucket","New"))
        val moved=check()
        assertEquals(3,moved.affectedAlbums)
        assertEquals(1,moved.albums.single { it.key=="device:new-bucket" }.count)
        assertSame(renamed,moved.albums.single { it.key=="folder:f" }.cover)
        assignments=assignments.map { it.copy(isFavorite=true) }
        assertEquals(0,check().affectedAlbums)
        rows=rows.reversed()
        assertNull(delta.update("access1",rows,folders,assignments,buckets))
        delta.seed("access1",rows,folders,assignments,buckets,full())
        assertNull(delta.update("revoked",rows,folders,assignments,buckets))
        assertNull(delta.update("access1",rows,folders,assignments,buckets))

        val random=kotlin.random.Random(732)
        rows=(0 until 180).map { row("row-$it") }
        assignments=rows.filterIndexed { i,_->i%5==0 }.map { CatalogAssignmentEntity(it.id,"f",false) }
        buckets=rows.associate { it.id to DeviceAlbum("bucket-${it.id.substringAfter("-").toInt()%9}","same") }
        delta.seed("access1",rows,folders,assignments,buckets,full())
        repeat(100) { step ->
            val id="row-${random.nextInt(200)}"
            val item=rows.firstOrNull { it.id==id }
            if(item==null) {
                rows=listOf(row(id))+rows
                buckets=buckets+(id to DeviceAlbum("bucket-${step%9}","same"))
            } else when(step%3) {
                0 -> rows=rows.filterNot { it.id==id }
                1 -> buckets=buckets+(id to DeviceAlbum("bucket-${step%9}","same"))
                else -> rows=rows.map { if(it.id==id)it.copy(originalName="renamed-$step")else it }
            }
            check()
        }
    }
}
