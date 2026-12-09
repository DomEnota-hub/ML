package com.domenota.medialoader.data.library

import android.content.Context
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** Exact typed MediaStore locators with a verified store stamp. Current Room
 * rows provide metadata; this stores only identity aliases. Audio retains its
 * existing namespace; visual media has a separate revocable cache. */
internal class AppAudioIdentityCache(context:Context, private val visual:Boolean=false) {
    private val cache=PersistentProjectionCache(context,if(visual)"app-visual-identities" else "app-audio-identities")
    private val slot=if(visual)"visual" else "audio"
    private fun eligible(row:DownloadEntity):Boolean = !row.isPrivate && !row.hidden && row.state==DownloadState.COMPLETED &&
        (visual == (row.mediaType!=MediaType.AUDIO)) && isTypedAddress(row) &&
        (row.sizeBytes?:0)>0 && row.createdAtEpochMillis>0
    companion object {
        fun isTypedAddress(row:DownloadEntity):Boolean {
            val uri=row.savedUri?:return false
            val collection=when(row.mediaType) {
                MediaType.AUDIO -> "/audio/media/"
                MediaType.PHOTO -> "/images/media/"
                MediaType.VIDEO -> "/video/media/"
            }
            return CollectionAddressResolver.isTypedPhoneAddress(uri) && uri.contains(collection)
        }
    }
    private fun key(row:DownloadEntity)=PersistentProjectionCache.digest(JSONArray(listOf(row.id,row.savedUri,row.sizeBytes,row.createdAtEpochMillis)).toString())
    private fun guard(stamp:PhoneStoreStamp,privacy:String):String? = if(stamp.versions==null||stamp.generation==null)null else
        PersistentProjectionCache.digest(JSONArray(listOf(stamp.versions,stamp.generation,privacy)).toString())
    suspend fun read(rows:List<DownloadEntity>,stamp:PhoneStoreStamp,privacy:String,blocked:Set<String>,
        report:(String)->Unit={}):Map<String,Set<String>> {
        val tag=guard(stamp,privacy)?:run{report("STAMP_UNAVAILABLE");return emptyMap()}
        val value=cache.read(slot,tag,report)?:return emptyMap()
        return try { buildMap {
            for(row in rows) if(eligible(row)&&row.id !in blocked){
                val uri=requireNotNull(row.savedUri);val aliases=value.optJSONArray(key(row))?:continue
                val keys=(0 until aliases.length()).mapTo(mutableSetOf()){aliases.getString(it)}
                if(keys.none(blocked::contains)&&PublicMediaIdentity.uriKeys(uri).all(keys::contains)&&keys.any{it.startsWith("file-stat:")})put(uri,keys)
            }
        }.also { report(if(it.isEmpty())"NO_MATCHING_ROWS" else "HIT") } }
        catch(e:CancellationException){throw e}catch(_:Exception){report("INVALID_ROWS");emptyMap()}
    }
    suspend fun write(refs:List<LibraryMediaRef>,stamp:PhoneStoreStamp,privacy:String,blocked:Set<String>,valid:()->Boolean={true}) {
        val tag=guard(stamp,privacy)?:return
        val value=JSONObject()
        for(ref in refs) if(eligible(ref.item)&&!collectionRefBlocked(ref,blocked)&&ref.aliases.any{it.startsWith("file-stat:")})
            value.put(key(ref.item),JSONArray(ref.aliases.filter{it!=ref.key}.sorted()))
        cache.write(slot,tag,value,valid)
    }
}


/** An exact, fully authorized provider generation. The phone cache already
 * validates individual fingerprints (including GENERATION_MODIFIED); reuse
 * that work, not a stale app alias from a different store generation.
 * This snapshot never grants permission to open a file. */
internal data class VerifiedVisualIdentitySnapshot(
    val snapshot:PhoneMediaSnapshot,
    val stamp:PhoneStoreStamp,
    val accessEpoch:Long,
    val privacyTag:String,
) {
    fun matchesGeneration(current:PhoneStoreStamp,epoch:Long,privacy:String):Boolean =
        stamp.versions!=null && stamp.generation!=null && stamp==current &&
            accessEpoch==epoch && privacyTag==privacy
    fun matchingAliases(rows:List<DownloadEntity>,blocked:Set<String>,
        pathKeys:(String)->Set<String> = PublicMediaIdentity::pathKeys):Map<String,Set<String>> {
        val byUri=snapshot.items.groupBy { it.savedUri }
        return buildMap {
            for(row in rows) {
                val uri=row.savedUri?:continue
                if(row.mediaType==MediaType.AUDIO || row.isPrivate || row.hidden ||
                    row.state!=DownloadState.COMPLETED || row.id in blocked ||
                    !AppAudioIdentityCache.isTypedAddress(row) || (row.sizeBytes?:0)<=0)continue
                val indexed=byUri[uri]?.singleOrNull()?:continue
                if(indexed.mediaType!=row.mediaType || indexed.sizeBytes!=row.sizeBytes ||
                    indexed.hidden || indexed.isPrivate || indexed.state!=DownloadState.COMPLETED ||
                    indexed.id in blocked || snapshot.fingerprints[uri].isNullOrBlank())continue
                val keys=snapshot.identities[uri]?:continue
                if(keys.any(blocked::contains) || !keys.containsAll(PublicMediaIdentity.uriKeys(uri)))continue
                // Re-stat the exact indexed path. MediaStore fingerprints can
                // lag an out-of-band file replacement; never reuse an old inode
                // merely because the URI/size or store revision still matches.
                val expected=keys.filterTo(mutableSetOf()){it.startsWith("file-stat:")}
                if(expected.size!=1)continue
                val paths=keys.filter{it.startsWith("file:")}
                if(paths.size!=1)continue
                val current=pathKeys(paths.single().removePrefix("file:"))
                if(current.filterTo(mutableSetOf()){it.startsWith("file-stat:")}!=expected ||
                    current.any(blocked::contains))continue
                put(uri,keys)
            }
        }
    }
}


/** Exact provider address, not a filename/size or a volume/id guess. */
internal data class VisualIdentityTarget(val collection:String,val id:Long,val uri:String,val size:Long)
internal fun visualIdentityTarget(row:DownloadEntity):VisualIdentityTarget? {
    val value=row.savedUri?:return null
    if(row.mediaType==MediaType.AUDIO||row.isPrivate||row.hidden||row.state!=DownloadState.COMPLETED||
        !AppAudioIdentityCache.isTypedAddress(row))return null
    val size=row.sizeBytes?.takeIf{it>0}?:return null
    val uri=android.net.Uri.parse(value)
    val id=uri.lastPathSegment?.toLongOrNull()?.takeIf{it>=0}?:return null
    if(uri.scheme!="content"||uri.authority!="media"||uri.pathSegments.size!=4||
        uri.query!=null||uri.fragment!=null)return null
    val parent=uri.buildUpon().path(uri.path!!.substringBeforeLast('/')).build()
    if(android.content.ContentUris.withAppendedId(parent,id).toString()!=value)return null
    return VisualIdentityTarget(parent.toString(),id,value,size)
}

internal fun verifiedBatchPathAliases(target:VisualIdentityTarget,providerSize:Long?,path:String?,
    blocked:Set<String>,pathKeys:(String)->Set<String> = PublicMediaIdentity::pathKeys):Set<String>? {
    if(providerSize!=target.size||path.isNullOrBlank())return null
    val physical=pathKeys(path)
    val stat=physical.filter{it.startsWith("file-stat:")}.singleOrNull()?:return null
    if(stat.split(':').getOrNull(3)?.toLongOrNull()!=target.size)return null
    val keys=PublicMediaIdentity.uriKeys(target.uri)+physical
    return keys.takeIf{it.none(blocked::contains)}
}
