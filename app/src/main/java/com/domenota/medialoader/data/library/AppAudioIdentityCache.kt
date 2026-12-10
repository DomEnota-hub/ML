package com.domenota.medialoader.data.library

import android.content.Context
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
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
        return readRows(value, rows, blocked, report)
    }

    // A generation change does not erase every receipt. These rows are ONLY
    // candidates, under the same database version and privacy fence. They may
    // be used only when a live exact provider lookup and current stat agree.
    private fun rowGuard(stamp: PhoneStoreStamp, privacy: String): String? =
        if (!visual || stamp.versions == null || stamp.generation == null) null
        else PersistentProjectionCache.digest(JSONArray(listOf("visual-rows-v1",stamp.versions,privacy)).toString())

    suspend fun readVisualCandidates(rows: List<DownloadEntity>, stamp: PhoneStoreStamp,
        privacy: String, blocked: Set<String>, report: (String) -> Unit = {}): Map<String,Set<String>> =
        readVisualCandidateSnapshot(rows,stamp,privacy,blocked,report).aliases

    suspend fun readVisualCandidateSnapshot(rows: List<DownloadEntity>, stamp: PhoneStoreStamp,
        privacy: String, blocked: Set<String>, report: (String) -> Unit = {}): VisualCandidateSnapshot {
        val empty=VisualCandidateSnapshot(null,emptyMap())
        val tag=rowGuard(stamp,privacy)?:run { report("STAMP_UNAVAILABLE");return empty }
        val value=cache.read("visual-rows",tag,report)?:return empty
        return VisualCandidateSnapshot(value.optString("verifiedGeneration").takeIf { it.isNotBlank() },
            readRows(value,rows,blocked,report))
    }

    private fun readRows(value: JSONObject, rows: List<DownloadEntity>, blocked: Set<String>,
        report: (String) -> Unit): Map<String,Set<String>> {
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
        writeRows(slot,tag,refs,blocked,valid)
    }
    suspend fun writeVisualCandidates(refs: List<LibraryMediaRef>, stamp: PhoneStoreStamp,
        privacy: String, blocked: Set<String>, valid: () -> Boolean = {true}) {
        val tag=rowGuard(stamp,privacy)?:return
        writeRows("visual-rows",tag,refs,blocked,valid,stamp.generation)
    }
    private suspend fun writeRows(target: String, tag: String, refs: List<LibraryMediaRef>,
        blocked: Set<String>, valid: () -> Boolean, generation: String? = null) {
        val value=JSONObject()
        if(generation!=null)value.put("verifiedGeneration",generation)
        for(ref in refs) if(eligible(ref.item)&&!collectionRefBlocked(ref,blocked)&&ref.aliases.any{it.startsWith("file-stat:")})
            value.put(key(ref.item),JSONArray(ref.aliases.filter{it!=ref.key}.sorted()))
        cache.write(target,tag,value,valid)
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
    private fun requestedRows(rows:List<DownloadEntity>):Map<String?,List<DownloadEntity>> {
        val requested=rows.mapNotNullTo(HashSet()) { it.savedUri }
        return snapshot.items.filter { it.savedUri in requested }.groupBy { it.savedUri }
    }
    fun matchingAliases(rows:List<DownloadEntity>,blocked:Set<String>,
        pathKeys:(String)->Set<String> = PublicMediaIdentity::pathKeys):Map<String,Set<String>> =
        matchingIndexedAliases(rows,requestedRows(rows),blocked,pathKeys)

    suspend fun matchingAliasesParallel(rows:List<DownloadEntity>,blocked:Set<String>,
        pathKeys:(String)->Set<String> = PublicMediaIdentity::pathKeys):Map<String,Set<String>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val byUri=requestedRows(rows)
            val chunks=rows.chunked(((rows.size+3)/4).coerceAtLeast(1))
            kotlinx.coroutines.coroutineScope {
                chunks.map { chunk -> async { matchingIndexedAliases(chunk,byUri,blocked,pathKeys) } }
                    .awaitAll().fold(linkedMapOf<String,Set<String>>()) { result, part -> result.apply { putAll(part) } }
            }
        }

    private fun matchingIndexedAliases(rows:List<DownloadEntity>,byUri:Map<String?,List<DownloadEntity>>,
        blocked:Set<String>,pathKeys:(String)->Set<String>):Map<String,Set<String>> {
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

/** A receipt never introduces an alias: only exact equality with the current
 * provider's verified alias set permits reusing its immutable set. */
internal fun rebindVisualCandidates(candidates: Map<String,Set<String>>,
    verified: Map<String,Set<String>>): Pair<Map<String,Set<String>>,Int> {
    var hits=0
    val current=verified.mapValues { (uri, keys) ->
        candidates[uri]?.takeIf { it==keys }?.also { hits++ } ?: keys
    }
    return current to hits
}

/** Retry a generation race once with a fresh provider receipt, never publish
 * candidates from the failed attempt. Privacy/access failure is terminal. */
internal suspend fun <T> verifiedVisualGeneration(
    initial: PhoneStoreStamp?, readStamp: suspend () -> PhoneStoreStamp?,
    valid: () -> Boolean, prepare: suspend (PhoneStoreStamp) -> T,
): Pair<PhoneStoreStamp,T>? {
    var stamp=initial
    repeat(2) {
        val current=stamp?.takeIf { it.versions!=null && it.generation!=null } ?: return null
        if (!valid()) return null
        val value=prepare(current)
        if (!valid()) return null
        val after=readStamp()
        if (!valid()) return null
        if (after==current) return current to value
        // A recreated database is not an unrelated generation change.
        if (after?.versions!=current.versions) return null
        stamp=after
    }
    return null
}

internal data class VisualCandidateSnapshot(val generation: String?, val aliases: Map<String,Set<String>>) {
    /** Fast exact-generation route: the provider stamp proves the row
     * address is current; the current stat must still prove the physical
     * path. On a changed generation this route is NOT available. */
    suspend fun exactAliases(rows: List<DownloadEntity>, stamp: PhoneStoreStamp, blocked: Set<String>,
        pathKeys: (String)->Set<String> = PublicMediaIdentity::pathKeys): Map<String,Set<String>> {
        if(generation==null||stamp.generation!=generation||stamp.versions==null)return emptyMap()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val result=HashMap<String,Set<String>>()
            val targets=rows.filter{it.id !in blocked}.mapNotNull(::visualIdentityTarget)
                .groupBy{it.uri}.values.mapNotNull{it.distinct().singleOrNull()}
            val chunks=targets.chunked(((targets.size+3)/4).coerceAtLeast(1))
            val verified=kotlinx.coroutines.coroutineScope {
                chunks.map { chunk -> async {
                    buildMap<String,Set<String>> {
                        for(target in chunk){
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val cached=aliases[target.uri]
                            val path=cached?.filter{it.startsWith("file:")}?.singleOrNull()?.removePrefix("file:")
                            val live=verifiedBatchPathAliases(target,target.size,path,blocked,pathKeys)
                            if(cached!=null && cached==live)put(target.uri,cached)
                        }
                    }
                } }.awaitAll()
            }
            verified.forEach(result::putAll)
            result
        }
    }
}
