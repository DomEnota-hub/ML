package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import com.domenota.medialoader.ui.screens.gallery.*
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class AppAudioIdentityCacheTest {
    @Test fun exactGenerationAndCurrentRowAreRequiredAndStaleWritersCannotRestoreRevokedCache()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val row=DownloadEntity("audio","local","a.mp3",MediaType.AUDIO,DownloadState.COMPLETED,"content://media/external/audio/media/42",123L,456L)
        val uri=requireNotNull(row.savedUri)
        val keys=PublicMediaIdentity.uriKeys(uri)+"file-stat:1:2:123:4"
        val ref=LibraryMediaRef(row.id,keys+row.id,row,row.id)
        val stamp=PhoneStoreStamp("v1","g1")
        val cache=AppAudioIdentityCache(context)
        cache.write(listOf(ref),stamp,"public",emptySet())
        assertEquals(keys,AppAudioIdentityCache(context).read(listOf(row),stamp,"public",emptySet())[uri])
        assertTrue(cache.read(listOf(row),stamp.copy(generation="g2"),"public",emptySet()).isEmpty())
        assertTrue(cache.read(listOf(row),stamp.copy(generation=null),"public",emptySet()).isEmpty())
        assertTrue(cache.read(listOf(row.copy(sizeBytes=124)),stamp,"public",emptySet()).isEmpty())
        assertTrue(cache.read(listOf(row.copy(isPrivate=true)),stamp,"public",emptySet()).isEmpty())
        assertTrue(cache.read(listOf(row),stamp,"other",emptySet()).isEmpty())
        assertTrue(cache.read(listOf(row),stamp,"public",setOf("file-stat:1:2:123:4")).isEmpty())
        PersistentProjectionCache.clearAll(context)
        cache.write(listOf(ref),stamp,"public",emptySet()){false}
        assertTrue(cache.read(listOf(row),stamp,"public",emptySet()).isEmpty())
        val photo=row.copy(id="photo",mediaType=MediaType.PHOTO,savedUri="content://media/external/images/media/9")
        val video=row.copy(id="video",mediaType=MediaType.VIDEO,savedUri="content://media/external/video/media/10")
        val wrong=photo.copy(id="wrong",savedUri=row.savedUri)
        fun visualRef(r:DownloadEntity)=LibraryMediaRef(r.id,PublicMediaIdentity.uriKeys(requireNotNull(r.savedUri))+
            setOf(r.id,"file-stat:1:2:123:4"),r,r.id)
        val visuals=AppAudioIdentityCache(context,visual=true)
        visuals.write(listOf(photo,video,row,wrong).map(::visualRef),stamp,"public",emptySet())
        val read=AppAudioIdentityCache(context,visual=true).read(listOf(photo,video,row,wrong),stamp,"public",emptySet())
        assertEquals(setOf(photo.savedUri,video.savedUri),read.keys)
        assertTrue(cache.read(listOf(photo,video),stamp,"public",emptySet()).isEmpty())
        assertTrue(visuals.read(listOf(photo,video),stamp.copy(generation="g2"),"public",emptySet()).isEmpty())
        assertTrue(visuals.read(listOf(photo.copy(isPrivate=true),video.copy(hidden=true)),stamp,"public",emptySet()).isEmpty())
        assertTrue(visuals.read(listOf(photo,video),stamp,"public",setOf("file-stat:1:2:123:4")).isEmpty())
        PersistentProjectionCache.clearAll(context)
        visuals.write(listOf(visualRef(photo)),stamp,"public",emptySet()){false}
        assertTrue(visuals.read(listOf(photo),stamp,"public",emptySet()).isEmpty())

        // Provider scan already verified these exact per-file fingerprints,
        // even when an unrelated screenshot invalidated the global app cache.
        val phonePhoto=photo.copy(id="phone:image:9",providerId="device")
        val photoUri=requireNotNull(photo.savedUri)
        val providerKeys=PublicMediaIdentity.uriKeys(photoUri)+setOf("file:/storage/photo.jpg","file-stat:1:2:123:4")
        val fakeStat:(String)->Set<String> = {path->if(path=="/storage/photo.jpg")setOf("file:$path","file-stat:1:2:123:4")else emptySet()}
        val current=stamp.copy(generation="g2")
        val verified=VerifiedVisualIdentitySnapshot(PhoneMediaSnapshot(listOf(phonePhoto),
            mapOf(photoUri to providerKeys),mapOf(photoUri to "unchanged-row-fingerprint")),current,2,"public")
        assertTrue(verified.matchesGeneration(current,2,"public"))
        assertFalse(verified.matchesGeneration(stamp,2,"public"))
        assertFalse(verified.matchesGeneration(current,3,"public"))
        assertFalse(verified.matchesGeneration(current,2,"changed"))
        assertFalse(verified.copy(stamp=current.copy(generation=null)).matchesGeneration(current.copy(generation=null),2,"public"))
        assertEquals(mapOf(photoUri to providerKeys),verified.matchingAliases(listOf(photo,video,row,wrong),emptySet(),fakeStat))
        assertEquals(mapOf(photoUri to providerKeys),verified.matchingAliasesParallel(listOf(photo,video,row,wrong),emptySet(),fakeStat))
        assertTrue(verified.matchingAliasesParallel(listOf(photo),setOf("file-stat:1:2:123:4"),fakeStat).isEmpty())
        assertTrue(verified.matchingAliasesParallel(listOf(photo),emptySet()){setOf("file-stat:1:3:123:4")}.isEmpty())
        assertTrue(verified.matchingAliases(listOf(photo.copy(sizeBytes=124)),emptySet(),fakeStat).isEmpty())
        assertTrue(verified.matchingAliases(listOf(photo.copy(isPrivate=true),photo.copy(hidden=true)),emptySet(),fakeStat).isEmpty())
        assertTrue(verified.matchingAliases(listOf(photo),setOf("file-stat:1:2:123:4"),fakeStat).isEmpty())
        assertTrue(verified.copy(snapshot=verified.snapshot.copy(fingerprints=emptyMap())).matchingAliases(listOf(photo),emptySet(),fakeStat).isEmpty())
        assertTrue(verified.copy(snapshot=verified.snapshot.copy(items=listOf(phonePhoto,phonePhoto))).matchingAliases(listOf(photo),emptySet(),fakeStat).isEmpty())
        assertTrue(verified.copy(snapshot=verified.snapshot.copy(identities=mapOf(photoUri to PublicMediaIdentity.uriKeys(photoUri)))).matchingAliases(listOf(photo),emptySet(),fakeStat).isEmpty())
        assertTrue(verified.matchingAliases(listOf(photo),emptySet()){setOf("file-stat:1:3:123:4")}.isEmpty())
        assertTrue(verified.matchingAliases(listOf(photo),emptySet()){emptySet()}.isEmpty())
        val target=requireNotNull(visualIdentityTarget(photo))
        assertEquals("content://media/external/images/media",target.collection)
        assertEquals(9L,target.id)
        assertNull(visualIdentityTarget(wrong))
        assertNull(visualIdentityTarget(photo.copy(savedUri="$photoUri?other=1")))
        assertNull(visualIdentityTarget(photo.copy(isPrivate=true)))
        assertNull(visualIdentityTarget(photo.copy(sizeBytes=null)))
        assertEquals(providerKeys,verifiedBatchPathAliases(target,123L,"/storage/photo.jpg",emptySet(),fakeStat))
        assertNull(verifiedBatchPathAliases(target,124L,"/storage/photo.jpg",emptySet(),fakeStat))
        assertNull(verifiedBatchPathAliases(target,123L,null,emptySet(),fakeStat))
        assertNull(verifiedBatchPathAliases(target,123L,"/storage/photo.jpg",setOf("file-stat:1:2:123:4"),fakeStat))
        assertNull(verifiedBatchPathAliases(target,123L,"/storage/photo.jpg",emptySet()){setOf("file-stat:1:2:124:4")})
    }

    @Test fun galleryAlbumReceiptRestoresOnlyExactPublicGenerationAndRebindsCover() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val a = DownloadEntity("a","local","a.jpg",MediaType.PHOTO,DownloadState.COMPLETED,
            "content://media/external/images/media/9",123L,456L)
        val b = a.copy(id="b", savedUri="content://media/external/images/media/10")
        val rows = listOf(a,b)
        val folders = listOf(CatalogFolderEntity("f","Folder","f",0),CatalogFolderEntity("empty","Empty","empty",0))
        val assignments = listOf(CatalogAssignmentEntity("a","f",true))
        val buckets = rows.associate { it.id to DeviceAlbum("camera","Camera") }
        val source = LibrarySource.PHONE
        val privacy = emptySet<String>()
        val cache = GalleryAlbumSnapshotCache(context)
        PersistentProjectionCache.clearAll(context)
        try {
            val first = GalleryBrowseInventory.buildCached(rows,folders,assignments,source,buckets,emptySet(),privacy,cache)
            val receipt = requireNotNull(first.albumCacheReceipt)
            assertEquals(GalleryBrowseInventory.build(rows,folders,assignments,source,buckets,emptySet()).albums,first.albums)
            cache.persist(receipt,first,folders){false}
            assertNull(GalleryAlbumSnapshotCache(context).restore(rows,folders,assignments,source,buckets,emptySet(),privacy).albums)
            cache.persist(receipt,first,folders){true}
            val restored = GalleryAlbumSnapshotCache(context).restore(rows,folders,assignments,source,buckets,emptySet(),privacy)
            assertEquals(first.albums,restored.albums)
            assertEquals(receipt.tag,restored.receipt?.tag)
            // Cover is the CURRENT object, not an old serialized URI or name.
            val renamed = a.copy(originalName="new.jpg")
            val rebound = requireNotNull(GalleryAlbumSnapshotCache(context).restore(listOf(renamed,b),
                folders,assignments,source,buckets,emptySet(),privacy).albums)
            assertSame(renamed,rebound.first().cover)
            assertSame(renamed,rebound.single { it.key=="device:camera" }.cover)
            assertEquals(2,rebound.single { it.key=="device:camera" }.count)
            assertEquals(0,rebound.single { it.key=="folder:empty" }.count)
            assertNull(rebound.single { it.key=="folder:empty" }.cover)
            suspend fun miss(current:List<DownloadEntity> = rows,
                currentAssignments:List<CatalogAssignmentEntity> = assignments,
                currentBuckets:Map<String,DeviceAlbum> = buckets,
                guard:Set<String> = privacy, hidden:Set<String> = emptySet(),
                currentSource:LibrarySource = source, currentFolders:List<CatalogFolderEntity> = folders) {
                assertNull(GalleryAlbumSnapshotCache(context).restore(current,currentFolders,currentAssignments,
                    currentSource,currentBuckets,hidden,guard).albums)
            }
            miss(current=listOf(b)); miss(current=rows.reversed())
            miss(current=listOf(a.copy(savedUri="content://media/external/images/media/11"),b))
            miss(current=listOf(a.copy(sizeBytes=124),b))
            miss(current=listOf(a.copy(isPrivate=true),b))
            miss(current=listOf(a.copy(hidden=true),b))
            miss(currentAssignments=emptyList());miss(currentBuckets=mapOf("a" to DeviceAlbum("other","Other")))
            miss(guard=setOf("a"));miss(guard=setOf("other-private"))
            miss(hidden=setOf("f"));miss(currentSource=LibrarySource.APP,currentBuckets=emptyMap())
            miss(currentFolders=folders.reversed())
            val stored = requireNotNull(PersistentProjectionCache(context,"gallery-albums-v1").read("phone",receipt.tag))
            assertFalse(stored.toString().contains("content://"))
            assertFalse(stored.toString().contains("Camera"))
            assertFalse(stored.toString().contains("a.jpg"))
            PersistentProjectionCache(context,"gallery-albums-v1").write("phone",receipt.tag,
                org.json.JSONObject().put("albums",org.json.JSONArray()).put("checksum","corrupt"))
            miss()
            PersistentProjectionCache.clearAll(context)
            miss()
        } finally { PersistentProjectionCache.clearAll(context) }
    }

    @Test fun warmAlbumDeltaPublishesCurrentCoverAndRoundTripsNewCompleteGeneration() = runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val a=DownloadEntity("a","local","a.jpg",MediaType.PHOTO,DownloadState.COMPLETED,
            "content://media/external/images/media/1",123L,456L)
        val b=a.copy(id="b",savedUri="content://media/external/images/media/2")
        val c=a.copy(id="c",savedUri="content://media/external/images/media/3")
        val rows=listOf(a,b,c)
        val folders=listOf(CatalogFolderEntity("f","Folder","f",0))
        val assignments=listOf(CatalogAssignmentEntity("a","f",true))
        val buckets=mapOf("a" to DeviceAlbum("camera","Camera"),"b" to DeviceAlbum("camera","Camera"),
            "c" to DeviceAlbum("other","Other"))
        val cache=GalleryAlbumSnapshotCache(context)
        val privacy=emptySet<String>()
        val source=LibrarySource.PHONE
        PersistentProjectionCache.clearAll(context)
        try {
            val first=GalleryBrowseInventory.buildCached(rows,folders,assignments,source,buckets,emptySet(),privacy,cache,"grant1")
            val nextRows=listOf(b,c)
            val next=GalleryBrowseInventory.buildCached(nextRows,folders,emptyList(),source,buckets,emptySet(),privacy,cache,"grant1")
            assertEquals(GalleryBrowseInventory.build(nextRows,folders,emptyList(),source,buckets,emptySet()).albums,next.albums)
            assertSame(first.albums.single { it.key=="device:other" },next.albums.single { it.key=="device:other" })
            assertSame(b,next.albums.single { it.key=="device:camera" }.cover)
            assertEquals(1,next.albums.single { it.key=="device:camera" }.count)
            assertEquals(0,next.albums.single { it.key=="folder:f" }.count)
            assertEquals(listOf("b","c"),next.media.map { it.id })
            cache.persist(requireNotNull(next.albumCacheReceipt),next,folders){true}
            val restored=GalleryAlbumSnapshotCache(context).restore(nextRows,folders,emptyList(),source,buckets,emptySet(),privacy,"grant1")
            assertEquals(next.albums,restored.albums)
            // Scoped content bypasses disk AND the warm public delta.
            val hidden=GalleryBrowseInventory.buildCached(rows,folders,assignments,source,buckets,setOf("f"),privacy,cache,"grant2")
            assertNull(hidden.albumCacheReceipt)
            assertNull(hidden.albums.single { it.key=="folder:f" }.cover)
            assertEquals(listOf("b","c"),hidden.media.map { it.id })
            assertEquals(1,hidden.albums.single { it.key=="device:camera" }.count)
        } finally { PersistentProjectionCache.clearAll(context) }
    }

    @Test fun visualCandidatesAcrossGenerationNeverSupplyAnUnverifiedAlias() = runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val a=DownloadEntity("a","local","a.jpg",MediaType.PHOTO,DownloadState.COMPLETED,
            "content://media/external/images/media/9",123L,456L)
        val b=a.copy(id="b",savedUri="content://media/external/images/media/10")
        val au=requireNotNull(a.savedUri);val bu=requireNotNull(b.savedUri)
        fun aliases(uri:String,inode:Int)=PublicMediaIdentity.uriKeys(uri)+
            setOf("file:/storage/${uri.substringAfterLast('/')}.jpg","file-stat:1:$inode:123:4")
        val aa=aliases(au,9);val bb=aliases(bu,10)
        val first=PhoneStoreStamp("database","generation1")
        val next=first.copy(generation="generation2")
        val cache=AppAudioIdentityCache(context,visual=true)
        PersistentProjectionCache.clearAll(context)
        try {
            cache.writeVisualCandidates(listOf(LibraryMediaRef(a.id,aa+a.id,a,a.id),
                LibraryMediaRef(b.id,bb+b.id,b,b.id)),first,"privacy",emptySet())
            val receipt=cache.readVisualCandidateSnapshot(listOf(a,b),next,"privacy",emptySet())
            val candidates=receipt.aliases
            assertEquals(mapOf(au to aa,bu to bb),candidates)
            val fakeStat:(String)->Set<String> = { path ->
                val inode=path.substringAfterLast('/').substringBefore('.')
                setOf("file:$path","file-stat:1:$inode:123:4")
            }
            assertEquals(first.generation,receipt.generation)
            assertTrue(receipt.exactAliases(listOf(a,b),next,emptySet(),fakeStat).isEmpty())
            assertEquals(candidates,receipt.exactAliases(listOf(a,b),first,emptySet(),fakeStat))
            assertEquals(setOf(au),receipt.exactAliases(listOf(a,b),first,emptySet()){ path ->
                if(path.endsWith("/10.jpg"))setOf("file:$path","file-stat:1:11:123:4")else fakeStat(path)
            }.keys)
            assertEquals(setOf(bu),receipt.exactAliases(listOf(a,b),first,setOf("file-stat:1:9:123:4"),fakeStat).keys)
            assertTrue(receipt.exactAliases(listOf(a,b),first,emptySet()){emptySet()}.isEmpty())
            val changed=aliases(bu,11)
            val (rebound,hits)=rebindVisualCandidates(candidates,mapOf(au to aa.toSet(),bu to changed))
            assertEquals(1,hits)
            assertSame(candidates[au],rebound[au])
            assertEquals(changed,rebound[bu])
            assertFalse(rebound.getValue(bu).contains("file-stat:1:10:123:4"))
            assertTrue(rebindVisualCandidates(candidates,emptyMap()).first.isEmpty())
            assertEquals(setOf(au),rebindVisualCandidates(candidates,mapOf(au to aa)).first.keys)
            assertTrue(cache.readVisualCandidates(listOf(a,b),next.copy(versions="new"),"privacy",emptySet()).isEmpty())
            assertTrue(cache.readVisualCandidates(listOf(a,b),next.copy(generation=null),"privacy",emptySet()).isEmpty())
            assertTrue(cache.readVisualCandidates(listOf(a,b),next,"private",emptySet()).isEmpty())
            assertTrue(cache.readVisualCandidates(listOf(a.copy(hidden=true),b.copy(isPrivate=true)),next,"privacy",emptySet()).isEmpty())
            assertTrue(cache.readVisualCandidates(listOf(a.copy(sizeBytes=124)),next,"privacy",emptySet()).isEmpty())
            assertTrue(cache.readVisualCandidates(listOf(a),next,"privacy",setOf("file-stat:1:9:123:4")).isEmpty())
            PersistentProjectionCache.clearAll(context)
            cache.writeVisualCandidates(listOf(LibraryMediaRef(a.id,aa+a.id,a,a.id)),first,"privacy",emptySet()){false}
            assertTrue(cache.readVisualCandidates(listOf(a),next,"privacy",emptySet()).isEmpty())
        } finally { PersistentProjectionCache.clearAll(context) }
    }

    @Test fun visualGenerationRetriesOnlySameDatabaseAndNeverAdmitsFailedAttempt() = runBlocking {
        val first=PhoneStoreStamp("db","g1")
        val next=first.copy(generation="g2")
        val third=first.copy(generation="g3")
        var count=0
        val stable=verifiedVisualGeneration(first,{next},{true}) { stamp ->count++;stamp.generation }
        assertEquals(next to "g2",stable)
        assertEquals(2,count)
        count=0
        val unstable=verifiedVisualGeneration(first,{if(count==1)next else third},{true}){count++;it.generation}
        assertNull(unstable);assertEquals(2,count)
        count=0
        assertNull(verifiedVisualGeneration(first,{next.copy(versions="other")},{true}){count++;it.generation})
        assertEquals(1,count)
        var allowed=true
        assertNull(verifiedVisualGeneration(first,{first},{allowed}){allowed=false;it.generation})
        allowed=true
        assertNull(verifiedVisualGeneration(first,{allowed=false;first},{allowed}){it.generation})
        assertNull(verifiedVisualGeneration(first.copy(generation=null),{first},{true}){error("unverified stamp")})
    }

    @Test fun projectionDigestRemainsByteCompatibleWithLegacyCacheKeys() {
        val bytes=ByteArray(256){it.toByte()}
        assertEquals(bytes.joinToString(""){"%02x".format(it)},PersistentProjectionCache.hex(bytes))
        for(value in listOf("","photo","Фотография","a\\b\u0000c","📷")) {
            val old=java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
            assertEquals(old,PersistentProjectionCache.digest(value))
        }
    }
}
