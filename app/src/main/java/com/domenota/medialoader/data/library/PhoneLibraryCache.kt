package com.domenota.medialoader.data.library

import android.content.Context
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStreamWriter
import java.security.MessageDigest

internal data class PhoneStoreStamp(val versions: String?, val generation: String?)
internal data class CachedPhoneLibrary(val snapshot: PhoneMediaSnapshot, val stamp: PhoneStoreStamp, val complete: Boolean = true)

/** Rebuildable metadata, never media bytes. Not included in Android backup/restore. */
internal class PhoneLibraryCache(context: Context) {
    private val directory = File(context.applicationContext.noBackupFilesDir, "phone-library-v1")
    private fun file(mode: AppMode) = AtomicFile(File(directory, "${mode.name.lowercase()}.json"))

    suspend fun read(mode: AppMode, access: String, privacy: String, stamp: PhoneStoreStamp): CachedPhoneLibrary? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (stamp.versions == null) return@withLock null
            try {
                // Match the existing streaming writer: do not materialize
                // the complete JSON text, JSONObject tree and DownloadEntities
                // at once for a 12k-row library.
                java.io.BufferedReader(java.io.InputStreamReader(file(mode).openRead(), Charsets.UTF_8), 64 * 1024).use { input ->
                    JsonReader(input).use { json ->
                        var schema: Int? = null
                        var savedAccess: String? = null
                        var savedPrivacy: String? = null
                        var versions: String? = null
                        var generation: String? = null
                        var complete: Boolean? = null
                        var hasEntries=false
                        val items=ArrayList<DownloadEntity>()
                        val identities=HashMap<String,Set<String>>()
                        val fingerprints=HashMap<String,String>()
                        fun string(): String? = if(json.peek()==JsonToken.NULL){json.nextNull();null}else json.nextString()
                        fun number(): Long? = if(json.peek()==JsonToken.NULL){json.nextNull();null}else json.nextLong()
                        json.beginObject()
                        while(json.hasNext()) when(json.nextName()) {
                            "schema" -> schema=json.nextInt()
                            "access" -> savedAccess=string()
                            "privacy" -> savedPrivacy=string()
                            "versions" -> versions=string()
                            "generation" -> generation=string()
                            "complete" -> complete=json.nextBoolean()
                            "entries" -> {
                                require(!hasEntries)
                                hasEntries=true
                                // Current writer always emits guards before entries.
                                // Reject mismatched headers without allocating any rows.
                                if(schema!=null&&schema!=(if(mode==AppMode.MUSIC)2 else 1)||
                                    savedAccess!=null&&savedAccess!=access||
                                    savedPrivacy!=null&&savedPrivacy!=privacy||
                                    versions!=null&&versions!=stamp.versions)return@withLock null
                                json.beginArray()
                                while(json.hasNext()) {
                                    currentCoroutineContext().ensureActive()
                                    var id:String?=null
                                    var uri:String?=null
                                    var name:String?=null
                                    var type:MediaType?=null
                                    var size:Long?=null
                                    var date:Long?=null
                                    var album:String?=null
                                    var bucket:String?=null
                                    var duration:Long?=null
                                    var title:String?=null
                                    var artist:String?=null
                                    var fingerprint:String?=null
                                    var aliases:Set<String>?=null
                                    json.beginObject()
                                    while(json.hasNext())when(json.nextName()) {
                                        "id" -> id=string()
                                        "uri" -> uri=string()
                                        "name" -> name=string()
                                        "type" -> type=MediaType.valueOf(requireNotNull(string()))
                                        "size" -> size=number()
                                        "date" -> date=number()
                                        "album" -> album=string()
                                        "bucket" -> bucket=string()
                                        "duration" -> duration=number()
                                        "title" -> title=string()
                                        "artist" -> artist=string()
                                        "fingerprint" -> fingerprint=string()
                                        "aliases" -> {
                                            val keys=HashSet<String>()
                                            json.beginArray()
                                            while(json.hasNext())keys.add(json.nextString())
                                            json.endArray()
                                            aliases=keys
                                        }
                                        else -> json.skipValue()
                                    }
                                    json.endObject()
                                    val address=requireNotNull(uri)
                                    val kind=requireNotNull(type)
                                    require((mode==AppMode.MUSIC&&kind==MediaType.AUDIO)||
                                        (mode==AppMode.GALLERY&&(kind==MediaType.PHOTO||kind==MediaType.VIDEO)))
                                    require(identities.put(address,requireNotNull(aliases))==null)
                                    fingerprint?.let { fingerprints[address]=it }
                                    items.add(DownloadEntity(requireNotNull(id),"device",requireNotNull(name),
                                        kind,DownloadState.COMPLETED,address,size,requireNotNull(date),
                                        previewUrl=address.takeIf{kind!=MediaType.AUDIO},groupId=album,
                                        bulkMediaKey=bucket,durationMs=duration,sourceAudioTitle=title,sourceAudioArtist=artist))
                                }
                                json.endArray()
                            }
                            else -> json.skipValue()
                        }
                        json.endObject()
                        require(json.peek()==JsonToken.END_DOCUMENT)
                        if(!hasEntries||schema!=(if(mode==AppMode.MUSIC)2 else 1)||
                            savedAccess!=access||savedPrivacy!=privacy||versions!=stamp.versions)return@withLock null
                        CachedPhoneLibrary(PhoneMediaSnapshot(items,identities,fingerprints),
                            PhoneStoreStamp(stamp.versions,generation),complete ?: (generation!=null))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
    }

    suspend fun write(mode: AppMode, access: String, privacy: String, stamp: PhoneStoreStamp, snapshot: PhoneMediaSnapshot, complete: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            directory.mkdirs()
            val target = file(mode)
            val output = target.startWrite()
            try {
                // Same schema and AtomicFile transaction, but no full in-memory
                // JSONArray + serialized String + UTF-8 copy for 10k+ rows.
                val json=JsonWriter(OutputStreamWriter(output,Charsets.UTF_8).buffered(64*1024))
                fun string(name:String,value:String?){if(value!=null)json.name(name).value(value)}
                fun number(name:String,value:Long?){if(value!=null)json.name(name).value(value)}
                json.beginObject()
                json.name("schema").value(if(mode==AppMode.MUSIC)2L else 1L)
                string("access",access);string("privacy",privacy)
                string("versions",stamp.versions);string("generation",stamp.generation)
                json.name("entries").beginArray()
                for(row in snapshot.items) {
                    currentCoroutineContext().ensureActive()
                    val uri=row.savedUri?:continue
                    if(row.isPrivate||row.hidden)continue
                    json.beginObject()
                    string("id",row.id);string("uri",uri);string("name",row.originalName)
                    string("type",row.mediaType.name);number("size",row.sizeBytes);number("date",row.createdAtEpochMillis)
                    string("album",row.groupId);string("bucket",row.bulkMediaKey);number("duration",row.durationMs)
                    string("title",row.sourceAudioTitle);string("artist",row.sourceAudioArtist)
                    json.name("aliases").beginArray()
                    for(alias in snapshot.identities[uri].orEmpty())json.value(alias)
                    json.endArray()
                    string("fingerprint",snapshot.fingerprints[uri])
                    json.endObject()
                }
                json.endArray()
                json.name("complete").value(complete)
                json.endObject()
                json.flush()
                currentCoroutineContext().ensureActive()
                target.finishWrite(output)
            } catch (e: Exception) { target.failWrite(output); throw e }
        }
    }

    suspend fun clear(mode: AppMode) = withContext(Dispatchers.IO) { mutex.withLock { file(mode).delete() } }

    companion object {
        private val mutex = Mutex()
        fun privacyTag(keys: Set<String>): String = PersistentProjectionCache.hex(MessageDigest.getInstance("SHA-256")
            .digest(keys.sorted().joinToString("\u0000").toByteArray(Charsets.UTF_8)))
    }
}
