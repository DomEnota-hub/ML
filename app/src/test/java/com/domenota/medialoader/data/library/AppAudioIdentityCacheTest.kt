package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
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
}
