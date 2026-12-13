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
        val changedGeneration=stamp.copy(generation="new")
        // Generation is a refresh trigger, not a public-preview authorization.
        assertEquals(tag,galleryStartupFence(changedGeneration,start))
        assertTrue(galleryStartupStampCompatible(stamp,changedGeneration,false))
        assertFalse(galleryStartupStampCompatible(stamp,changedGeneration,true))
        assertTrue(galleryStartupStampCompatible(stamp,stamp,true))
        assertFalse(galleryStartupStampCompatible(stamp,stamp.copy(versions="new"),false))
        assertFalse(galleryStartupStampCompatible(stamp,stamp.copy(versions=null),false))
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
        // Stable restrictions no longer prohibit the whole public snapshot.
        // Every restriction must change its persisted fence.
        val start=basis()
        val tag=galleryStartupFence(stamp,start)
        val policies=listOf(
            visibility.policy.copy(nomediaHiddenFolders=setOf("f")),
            visibility.policy.copy(snapshot=FolderVisibilitySnapshot(hiddenFolders=setOf("f"))),
            visibility.policy.copy(archiveBlockedIds=setOf("a")),
            visibility.policy.copy(archiveBlockedUris=setOf(requireNotNull(row.savedUri))),
            visibility.policy.copy(archiveBlockedAliases=setOf("uri:${row.savedUri}")),
            visibility.policy.copy(snapshot=FolderVisibilitySnapshot(retiredLocators=setOf("old")))
        )
        for(policy in policies) {
            val guard=visibility.copy(policy=policy)
            assertTrue(galleryStartupEligible(guard))
            assertNotEquals(tag,galleryStartupFence(stamp,start.copy(visibility=guard)))
        }
        val receipt=VisibilityMoveRecord("op","f","old",VisibilityDirection.HIDE,
            "content://media/external/images/media/3","old.jpg",null,
            VisibilityFingerprint(1L,"a".repeat(64)),"token","file:///hidden/old.jpg",VisibilityMovePhase.CLEANED)
        val committed=visibility.copy(policy=visibility.policy.copy(
            snapshot=FolderVisibilitySnapshot(setOf("f"),listOf(receipt))))
        assertTrue(galleryStartupEligible(committed))
        assertNotEquals(tag,galleryStartupFence(stamp,start.copy(visibility=committed)))
        val changedReceipt=receipt.copy(destinationToken="changed")
        val changedSnapshot=committed.policy.snapshot.copy(receipts=listOf(changedReceipt))
        val changedGuard=committed.copy(policy=committed.policy.copy(snapshot=changedSnapshot))
        assertNotEquals(galleryStartupFence(stamp,start.copy(visibility=committed)),
            galleryStartupFence(stamp,start.copy(visibility=changedGuard)))
        assertFalse(galleryStartupEligible(committed.copy(policy=committed.policy.copy(pendingMembers=listOf(receipt)))))
        val hidden=row.copy(id="hidden",savedUri="file:///hidden/secret.jpg")
        val assignments=listOf(CatalogAssignmentEntity(hidden.id,"f",false))
        val folders=listOf(CatalogFolderEntity("f","Hidden","hidden",1L))
        val guard=visibility.copy(policy=visibility.policy.copy(nomediaHiddenFolders=setOf("f")),assignments=assignments)
        val inventory=com.domenota.medialoader.ui.screens.gallery.GalleryBrowseInventory.build(
            listOf(row,hidden),folders,assignments,com.domenota.medialoader.data.library.LibrarySource.PHONE,
            emptyMap(),setOf("f"))
        val ref=com.domenota.medialoader.data.library.LibraryMediaRef(row.id,setOf("file-stat:public"),row,row.id)
        val hiddenRef=com.domenota.medialoader.data.library.LibraryMediaRef(hidden.id,setOf("file-stat:hidden"),hidden,hidden.id)
        val input=start.copy(visibility=guard,folders=folders)
        val payload=galleryStartupPublicPayload(inventory,listOf(ref,hiddenRef),input,PhoneLibraryState())
        assertTrue(payload.complete)
        assertEquals(listOf(row.id),payload.rows.map{it.id})
        assertFalse(payload.albums.any{it.key=="folder:f"||it.coverId==hidden.id})
        val blocked=input.copy(visibility=guard.copy(policy=guard.policy.copy(archiveBlockedAliases=setOf("file-stat:public"))))
        val rejected=galleryStartupPublicPayload(inventory,listOf(ref,hiddenRef),blocked,PhoneLibraryState())
        assertFalse(rejected.complete)
        assertTrue(rejected.rows.isEmpty())
    }
}
