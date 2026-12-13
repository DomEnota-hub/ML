package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.library.*
import org.junit.Assert.*
import org.junit.Test

class LibraryDisplayInventoryTest {
    private fun row(id: String, type: MediaType = MediaType.PHOTO) = DownloadEntity(id, "device", id,
        type, DownloadState.COMPLETED, "content://media/$id", 1, 0)
    @Test fun derivedListsPreserveMembershipOrderAndStableIdentity() {
        val a = LibraryMediaRef("a", setOf("a"), row("a"), "a")
        val b = LibraryMediaRef("b", setOf("b", "alias"), row("b", MediaType.AUDIO), null, "bucket", null)
        val c = LibraryMediaRef("c", setOf("c"), row("c", MediaType.AUDIO), null)
        val inventory = LibraryDisplayInventory.build(listOf(a,b,c), listOf(ExternalMediaEntry(b,"f",false)))
        assertEquals(listOf("a","b","c"), inventory.items.map { it.id })
        assertEquals(listOf("b","c"), inventory.audio.map { it.id })
        assertEquals(listOf("a","b"), inventory.appItems.map { it.id })
        assertEquals(listOf("b"), inventory.appAudio.map { it.id })
        val visual = GalleryDisplayInventory.build(listOf(a), emptyList())
        assertEquals(listOf("a"),visual.items.map { it.id })
        assertEquals(listOf(a),visual.refs)
        assertEquals(listOf("a"),visual.appItems.map { it.id })
        assertTrue(visual.deviceAlbums.isEmpty())
        assertSame(inventory.items, inventory.items)
        assertSame(LibraryDisplayInventory.EMPTY, LibraryDisplayInventory.build(emptyList(), emptyList()))
        assertSame(GalleryDisplayInventory.EMPTY, GalleryDisplayInventory.build(emptyList(), emptyList()))

        // Compare both display paths on the SAME already admitted snapshot.
        // Removal-only scopes model guard/recovery withholding without promoting
        // a hidden/private row or changing the identity merge.
        val photo = LibraryMediaRef("p", setOf("p","phone-alias"), row("p"), null, "camera", "Camera")
        val video = LibraryMediaRef("v", setOf("v"), row("v",MediaType.VIDEO), null, "other", null)
        val blocked = LibraryMediaRef("hidden",setOf("hidden"),row("hidden").copy(hidden=true),null)
        val secret = LibraryMediaRef("private",setOf("private"),row("private").copy(isPrivate=true),null)
        val raw = listOf(a,b,c,photo,video,blocked,secret)
        val external = listOf(ExternalMediaEntry(b,"music",false),ExternalMediaEntry(photo,"folder",true))
        val admitted = UnifiedMediaLibrary.merge(raw,emptyList(),emptySet())
        assertFalse(admitted.any { it.item.hidden || it.item.isPrivate })
        for (mask in 0 until (1 shl admitted.size)) {
            val same = admitted.filterIndexed { i,_ -> mask and (1 shl i) != 0 }
            val old = LibraryDisplayInventory.build(same,external)
            val visualRefs = same.filter { it.item.mediaType != MediaType.AUDIO }
            val next = GalleryDisplayInventory.build(visualRefs,external)
            assertEquals(old.items.filter { it.mediaType != MediaType.AUDIO },next.items)
            assertEquals(old.appItems.filter { it.mediaType != MediaType.AUDIO },next.appItems)
            assertEquals(visualRefs,next.refs)
            val oldBuckets = same.mapNotNull { ref -> ref.deviceAlbumId?.let {
                ref.key to com.domenota.medialoader.ui.screens.gallery.DeviceAlbum(it,ref.deviceAlbumName ?: "Без альбома")
            } }.toMap().filterKeys { key -> next.items.any { it.id == key } }
            assertEquals(oldBuckets,next.deviceAlbums)
            for (source in LibrarySource.entries) {
                val oldRows = if (source == LibrarySource.APP) old.appItems.filter { it.mediaType != MediaType.AUDIO }
                    else old.items.filter { it.mediaType != MediaType.AUDIO }
                val nextRows = if (source == LibrarySource.APP) next.appItems else next.items
                val buckets = if (source == LibrarySource.APP) emptyMap() else oldBuckets
                val nextBuckets = if (source == LibrarySource.APP) emptyMap() else next.deviceAlbums
                assertEquals(com.domenota.medialoader.ui.screens.gallery.GalleryLibraryState.albums(
                    oldRows,emptyList(),emptyList(),buckets),
                    com.domenota.medialoader.ui.screens.gallery.GalleryLibraryState.albums(
                        nextRows,emptyList(),emptyList(),nextBuckets))
            }
        }
    }
    @Test fun galleryBridgeRetainsOnlyUnchangedPreviouslyAdmittedRows() {
        val a=LibraryMediaRef("a",setOf("a"),row("a"),"a")
        val b=LibraryMediaRef("b",setOf("b"),row("b"),null)
        val c=LibraryMediaRef("c",setOf("c"),row("c"),null)
        val old=GalleryDisplayInventory.build(listOf(a,b),emptyList())
        assertSame(old,old.retainCurrent(listOf(c,a,b),emptyList()))
        assertEquals(listOf(a),old.retainCurrent(listOf(a,c),emptyList()).refs)
        assertEquals(listOf(a),old.retainCurrent(listOf(a,b.copy(item=b.item.copy(savedUri="content://media/changed"))),emptyList()).refs)
        assertTrue(old.retainCurrent(emptyList(),emptyList()).items.isEmpty())
    }
    @Test fun indexedAndSessionRowsKeepHistoryAliasesAndRejectBlockedAndPrivateRows() {
        val a = row("app:a")
        val ref = LibraryMediaRef(a.id, setOf("phone:image:7", "app:a"), a, a.id)
        val blocked = row("blocked")
        val hidden = LibraryMediaRef(blocked.id, setOf("phone:image:9"), blocked, null)
        val indexed = PublicLibraryRows.indexed(listOf(a, row("private").copy(isPrivate=true)), listOf(ref,hidden)) {
            it.id !in setOf("blocked", "phone:image:9")
        }
        assertEquals(listOf("app:a", "phone:image:7"), indexed.map { it.id })
        assertSame(a, indexed[0])
        assertSame(indexed, PublicLibraryRows.mergeSession(indexed, emptyList()) { true })
        assertSame(indexed, PublicLibraryRows.mergeSession(indexed, listOf(a,blocked)) { it.id != "blocked" })
        val session = row("audio",MediaType.AUDIO)
        assertEquals(indexed + session, PublicLibraryRows.mergeSession(indexed,listOf(session,session,blocked,row("secret").copy(isPrivate=true))) { it.id != "blocked" })
    }
}
