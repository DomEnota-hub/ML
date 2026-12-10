package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.catalog.visibility.*
import com.domenota.medialoader.data.library.PhoneStoreStamp
import org.junit.Assert.*
import org.junit.Test

class GalleryStartupFenceTest {
    private val stamp=PhoneStoreStamp("database","generation")
    private val row=DownloadEntity("a","device","a.jpg",MediaType.PHOTO,DownloadState.COMPLETED,
        "content://media/external/images/media/1",1,100)
    private val visibility=FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()),emptyList(),emptyList())
    private fun basis(rows:Map<String,DownloadEntity> = mapOf(row.id to row))=GalleryStartupBasis(
        emptySet(),visibility,CollectionHistorySnapshot(rows,emptySet(),emptySet(),emptyList()),emptyList(),1L,5L,2L)
    @Test fun exactDurableGenerationFenceRejectsMetadataPrivacyAndStampChanges() {
        val start=basis()
        val tag=galleryStartupFence(stamp,start)
        assertEquals(tag,galleryStartupFence(stamp,start.copy(epoch=9L,archiveRevision=11L)))
        assertNotEquals(tag,galleryStartupFence(stamp.copy(generation="new"),start))
        assertNotEquals(tag,galleryStartupFence(stamp.copy(versions="new"),start))
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(privacyGeneration=6L)))
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(privacy=setOf("a"))))
        val archived=com.domenota.medialoader.data.archive.SimpleArchiveRecord("a",requireNotNull(row.savedUri),
            MediaType.PHOTO,"a.jpg",com.domenota.medialoader.data.archive.ArchiveEntrySource.GALLERY,1L,100L)
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(archive=listOf(archived))))
        assertNotEquals(tag,galleryStartupFence(stamp,basis(mapOf("a" to row.copy(sizeBytes=2)))))
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(folders=listOf(CatalogFolderEntity("f","F","f",1)))))
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(visibility=visibility.copy(assignments=listOf(CatalogAssignmentEntity("a",null,true))))))
        val other=row.copy(id="b")
        assertEquals(galleryStartupFence(stamp,basis(linkedMapOf("a" to row,"b" to other))),
            galleryStartupFence(stamp,basis(linkedMapOf("b" to other,"a" to row))))
    }
    @Test fun unknownHiddenAndArchiveScopesFallBackToCanonicalAdmission() {
        assertTrue(galleryStartupEligible(visibility))
        assertFalse(galleryStartupEligible(visibility.copy(policy=visibility.policy.copy(unknownPending=true))))
        assertFalse(galleryStartupEligible(visibility.copy(policy=visibility.policy.copy(pendingFolder="f"))))
        assertFalse(galleryStartupEligible(visibility.copy(policy=visibility.policy.copy(nomediaHiddenFolders=setOf("f")))))
        assertFalse(galleryStartupEligible(visibility.copy(policy=visibility.policy.copy(archiveBlockedIds=setOf("a")))))
        assertFalse(galleryStartupEligible(visibility.copy(policy=visibility.policy.copy(snapshot=FolderVisibilitySnapshot(retiredLocators=setOf("old"))))))
    }
}
