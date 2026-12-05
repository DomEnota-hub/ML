package com.domenota.medialoader.data.library

import android.content.Context
import android.util.AtomicFile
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
import org.json.JSONObject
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
                val root = file(mode).openRead().bufferedReader().use { JSONObject(it.readText()) }
                if (root.getInt("schema") != (if (mode == AppMode.MUSIC) 2 else 1) || root.getString("access") != access ||
                    root.getString("privacy") != privacy || root.getString("versions") != stamp.versions) return@withLock null
                val entries = root.getJSONArray("entries")
                val identities = mutableMapOf<String, Set<String>>()
                val fingerprints = mutableMapOf<String, String>()
                val items = (0 until entries.length()).map { index ->
                    val row = entries.getJSONObject(index)
                    fun string(key: String): String? = if (row.isNull(key)) null else row.getString(key)
                    fun number(key: String): Long? = if (row.isNull(key)) null else row.getLong(key)
                    val uri = row.getString("uri")
                    val type = MediaType.valueOf(row.getString("type"))
                    require((mode == AppMode.MUSIC && type == MediaType.AUDIO) ||
                        (mode == AppMode.GALLERY && type in setOf(MediaType.PHOTO, MediaType.VIDEO)))
                    val aliases = row.getJSONArray("aliases")
                    identities[uri] = (0 until aliases.length()).mapTo(mutableSetOf()) { aliases.getString(it) }
                    string("fingerprint")?.let { fingerprints[uri] = it }
                    DownloadEntity(row.getString("id"), "device", row.getString("name"), type, DownloadState.COMPLETED,
                        uri, number("size"), row.getLong("date"), previewUrl = uri.takeIf { type != MediaType.AUDIO },
                        groupId = string("album"), bulkMediaKey = string("bucket"), durationMs = number("duration"),
                        sourceAudioTitle = string("title"), sourceAudioArtist = string("artist"))
                }
                CachedPhoneLibrary(PhoneMediaSnapshot(items, identities, fingerprints),
                    PhoneStoreStamp(stamp.versions, if (root.isNull("generation")) null else root.getString("generation")), root.optBoolean("complete", !root.isNull("generation")))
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
        fun privacyTag(keys: Set<String>): String = MessageDigest.getInstance("SHA-256")
            .digest(keys.sorted().joinToString("\u0000").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
