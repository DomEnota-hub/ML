package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class GalleryStartupCatalogTest {
    private val context get()=RuntimeEnvironment.getApplication()
    private fun row(i:Int,bucket:String="camera")=StartupMedia("r$i","content://media/external/images/media/$i",
        "photo$i.jpg",MediaType.PHOTO,100L+i,i.toLong(),null,bucket,i==2,"gallery-v1:$i","file-stat:$i")
    @Test fun exactGenerationRestoresCountsAndBoundedPagesAcrossInstances()=runBlocking {
        val rows=(1..48).map{row(it,if(it<=40)"camera" else "other").copy(folder=if(it==1)"manual" else null)}
        val albums=listOf(StartupAlbum("device:other","Other","Телефон",8,"r41"),
            StartupAlbum("device:camera","Камера","Телефон",40,"r1"))
        assertTrue(GalleryStartupCatalog(context).write(LibrarySource.PHONE,"stamp",rows,albums){true})
        val result=requireNotNull(GalleryStartupCatalog(context).read(LibrarySource.PHONE,"stamp"){true})
        assertEquals(48,result.total);assertEquals(1,result.favorites)
        assertEquals("r48",result.allCover?.id);assertEquals("r2",result.favoriteCover?.id)
        assertEquals(36,result.first.size);assertEquals(36,result.cameraFirst.size)
        val cache=GalleryStartupCatalog(context)
        assertEquals(rows.drop(36),cache.readPage(LibrarySource.PHONE,"stamp","all",36){true})
        assertEquals(rows.drop(40),cache.readPage(LibrarySource.PHONE,"stamp","device:other",0){true})
        assertEquals(listOf(rows[1]),cache.readPage(LibrarySource.PHONE,"stamp","favorites",0){true})
        assertNull(cache.readPage(LibrarySource.PHONE,"wrong","all",0){true})
        assertNull(cache.readPage(LibrarySource.PHONE,"stamp","all",0){false})
        assertNull(cache.readPage(LibrarySource.PHONE,"stamp","unknown",0){true})
        assertEquals("device:camera",result.cameraKey)
        assertEquals(40,result.albums.single{it.album.key=="device:camera"}.album.count)
        assertEquals("r1",result.albums.single{it.album.key=="device:camera"}.cover?.id)
        assertNull(GalleryStartupCatalog(context).read(LibrarySource.APP,"stamp"){true})
        assertNull(GalleryStartupCatalog(context).read(LibrarySource.PHONE,"changed"){true})
        assertNull(GalleryStartupCatalog(context).read(LibrarySource.PHONE,"stamp"){false})
        // Both sources have independently committed summaries; neither can
        // supply the other's counts, pages or cover after a guard change.
        val appRows = rows.take(2)
        assertTrue(cache.write(LibrarySource.APP,"app-stamp",appRows,
            listOf(StartupAlbum("device:camera","Камера","Приложение",2,appRows.first().id))){true})
        assertEquals(2,cache.read(LibrarySource.APP,"app-stamp"){true}?.total)
        assertEquals(appRows,cache.readPage(LibrarySource.APP,"app-stamp","all",0){true})
        assertEquals(48,cache.read(LibrarySource.PHONE,"stamp"){true}?.total)
        val excluded=setOf("folder:manual","device:other")
        val filtered=requireNotNull(cache.read(LibrarySource.PHONE,"stamp",excluded){true})
        val visible=rows.subList(1,40)
        assertEquals(39,filtered.total)
        assertEquals("r40",filtered.allCover?.id)
        assertEquals(visible.take(36),filtered.first)
        assertEquals(visible.drop(36),cache.readPage(LibrarySource.PHONE,"stamp","all",36,excluded){true})
        assertEquals(rows.take(36),filtered.cameraFirst)
        assertEquals(40,filtered.albums.single{it.album.key=="device:camera"}.album.count)
        assertEquals(rows.drop(40),cache.readPage(LibrarySource.PHONE,"stamp","device:other",0,excluded){true})
        assertEquals(listOf(rows[1]),cache.readPage(LibrarySource.PHONE,"stamp","favorites",0,excluded){true})
        val overlap=cache.read(LibrarySource.PHONE,"stamp",setOf("folder:manual","device:camera")){true}
        assertEquals(8,overlap?.total)
        assertEquals(rows.drop(40),overlap?.first)
        assertNull(cache.read(LibrarySource.PHONE,"app-stamp"){true})
        assertNull(cache.read(LibrarySource.APP,"app-stamp"){false})
        val warmup = com.domenota.medialoader.ui.startupThumbnailCandidates(rows, albums)
        assertTrue(warmup.size <= 48)
        assertEquals(warmup.size, warmup.map { it.id }.distinct().size)
        assertTrue(warmup.any { it.id == "r48" })
        assertTrue(warmup.any { it.id == "r41" })
        assertTrue(com.domenota.medialoader.ui.startupThumbnailCandidates(
            rows.map { it.copy(physical = null) }, albums).isEmpty())
    }
    @Test fun deltaReconcilesRemovedAddedChangedRowsAndRollbackKeepsCommittedGeneration()=runBlocking {
        val cache=GalleryStartupCatalog(context)
        val a=row(1);val b=row(2)
        assertTrue(cache.write(LibrarySource.PHONE,"a",listOf(a,b),
            listOf(StartupAlbum("device:camera","Камера","Телефон",2,a.id))){true})
        val c=row(3,"other");val updated=b.copy(name="renamed.jpg",version="gallery-v1:updated")
        val next=listOf(updated,c)
        val albums=listOf(StartupAlbum("device:camera","Камера","Телефон",1,b.id),
            StartupAlbum("device:other","Other","Телефон",1,c.id))
        var checks=0
        assertFalse(cache.write(LibrarySource.PHONE,"b",next,albums){++checks==1})
        assertEquals(listOf(a,b),cache.read(LibrarySource.PHONE,"a"){true}?.first)
        assertNull(cache.read(LibrarySource.PHONE,"b"){true})
        assertTrue(cache.write(LibrarySource.PHONE,"b",next,albums){true})
        val result=requireNotNull(cache.read(LibrarySource.PHONE,"b"){true})
        assertEquals(next,result.first);assertEquals(1,result.cameraFirst.size)
        assertEquals("gallery-v1:updated",result.cameraFirst.single().version)
        assertNull(cache.read(LibrarySource.PHONE,"a"){true})
    }
    @Test fun headInsertionPreservesPositionsAndMetadataOfUnchangedRows()=runBlocking {
        val cache=GalleryStartupCatalog(context)
        val original=(1..40).map{row(it)}
        assertTrue(cache.write(LibrarySource.PHONE,"old",original,emptyList()){true})
        val next=listOf(row(41))+original
        assertTrue(cache.write(LibrarySource.PHONE,"head",next,emptyList()){true})
        assertEquals(next.take(36),cache.readPage(LibrarySource.PHONE,"head","all",0){true})
        assertEquals(next.drop(36),cache.readPage(LibrarySource.PHONE,"head","all",36){true})
        val edited=original[12].copy(name="changed.jpg")
        val third=listOf(row(42),row(41))+original.map{if(it.id==edited.id)edited else it}
        assertTrue(cache.write(LibrarySource.PHONE,"head2",third,emptyList()){true})
        assertEquals(third.take(36),cache.readPage(LibrarySource.PHONE,"head2","all",0){true})
        assertEquals(third.drop(36),cache.readPage(LibrarySource.PHONE,"head2","all",36){true})
        assertNull(cache.read(LibrarySource.PHONE,"old"){true})
    }
    @Test fun revocationClearsOnlyDerivedGalleryFilesAndInvalidatesRunningWriters()=runBlocking {
        val cache=GalleryStartupCatalog(context)
        assertTrue(cache.write(LibrarySource.PHONE,"stamp",listOf(row(1)),emptyList()){true})
        val original=File(context.filesDir,"original-keep.jpg").apply{writeText("original")}
        val old=GalleryThumbnailDiskFence.generation("gallery-v1:test")
        assertNotNull(old);assertNull(GalleryThumbnailDiskFence.generation("collection-cover"))
        for(quick in listOf(true,false)){
            val dir=GalleryThumbnailDiskFence.directory(context,quick)
            dir.mkdirs();File(dir,"cached.jpg").writeText("cache")
        }
        PersistentProjectionCache.clearAll(context)
        assertNull(cache.read(LibrarySource.PHONE,"stamp"){true})
        assertFalse(GalleryThumbnailDiskFence.current(old))
        assertTrue(GalleryThumbnailDiskFence.current(GalleryThumbnailDiskFence.generation("gallery-v1:test")))
        assertTrue(original.isFile)
        assertFalse(GalleryThumbnailDiskFence.directory(context,true).exists())
        assertFalse(GalleryThumbnailDiskFence.directory(context,false).exists())
    }
    @Test fun invalidRowsNeverReplaceTheCommittedCatalogueAndVersionsTrackContent()=runBlocking {
        val cache=GalleryStartupCatalog(context)
        val valid=row(1)
        assertTrue(cache.write(LibrarySource.APP,"old",listOf(valid),emptyList()){true})
        assertFalse(cache.write(LibrarySource.APP,"new",listOf(valid,valid),emptyList()){true})
        assertFalse(cache.write(LibrarySource.APP,"new",listOf(valid.copy(type=MediaType.AUDIO)),emptyList()){true})
        assertFalse(cache.write(LibrarySource.APP,"new",listOf(valid),listOf(StartupAlbum("folder:f","F","Приложение",1,"missing"))){true})
        assertEquals(listOf(valid),cache.read(LibrarySource.APP,"old"){true}?.first)
        val first=galleryThumbnailVersion(valid.row(),"fingerprint",valid.physical)
        assertTrue(requireNotNull(first).startsWith("gallery-v1:"))
        assertEquals(first,galleryThumbnailVersion(valid.row(),"fingerprint","different-alias"))
        assertNotEquals(first,galleryThumbnailVersion(valid.row(),"new-fingerprint",valid.physical))
        assertNotEquals(first,galleryThumbnailVersion(valid.row().copy(sizeBytes=99),"fingerprint",valid.physical))
        assertNull(galleryThumbnailVersion(valid.row(),null,null))
    }

    @Test fun cancelledRepairKeepsPreviousFenceAndSuccessfulRetryPreservesExclusions()=runBlocking {
        val cache=GalleryStartupCatalog(context)
        val old=listOf(row(1))
        assertTrue(cache.write(LibrarySource.PHONE,"old",old,emptyList()){true})
        val excluded=row(2).copy(folder="excluded")
        val current=listOf(row(3),excluded)
        var calls=0
        try {
            cache.write(LibrarySource.PHONE,"new",current,emptyList()){
                if(++calls==2)throw kotlinx.coroutines.CancellationException("test commit cancellation")
                true
            }
            fail("Expected cancelled repair")
        }catch(_:kotlinx.coroutines.CancellationException){}
        assertEquals(old,cache.read(LibrarySource.PHONE,"old"){true}?.first)
        assertNull(cache.read(LibrarySource.PHONE,"new"){true})
        assertTrue(cache.write(LibrarySource.PHONE,"new",current,emptyList()){true})
        assertNull(cache.read(LibrarySource.PHONE,"old"){true})
        val restored=GalleryStartupCatalog(context).read(LibrarySource.PHONE,"new",setOf("folder:excluded")){true}
        assertEquals(listOf(current.first()),restored?.first)
        assertEquals(1,restored?.total)
        assertEquals(listOf(excluded),cache.readPage(LibrarySource.PHONE,"new","folder:excluded",0){true})
    }
}
