package com.domenota.medialoader.data.library

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.domenota.medialoader.core.database.DownloadEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Derived link candidates in the provider database. A hit still requires the
 * existing exact-generation/physical verification before it becomes a public alias. */
internal class VisualAppLinkCatalog(context: Context) {
    private val file = GalleryStartupCatalog.databaseFile(context)

    suspend fun read(rows: List<DownloadEntity>, stamp: PhoneStoreStamp, privacy: String): VisualCandidateSnapshot =
        withContext(Dispatchers.IO) {
            val empty = VisualCandidateSnapshot(null, emptyMap())
            val version = stamp.versions ?: return@withContext empty
            if (stamp.generation == null) return@withContext empty
            GalleryStartupCatalog.withReadLock("links") {
                if (!file.isFile) return@withReadLock empty
                try {
                    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        val generation = db.rawQuery(
                            "SELECT generation FROM visual_app_link_stamp WHERE slot=1 AND version=? AND privacy=?",
                            arrayOf(version, privacy)
                        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else return@withReadLock empty }
                        val wanted = rows.associateBy { it.id }
                        val aliases = HashMap<String, Set<String>>()
                        val ambiguous = HashSet<String>()
                        db.rawQuery("SELECT id,uri,kind,bytes,created,aliases FROM visual_app_link", null).use { cursor ->
                            while (cursor.moveToNext()) {
                                currentCoroutineContext().ensureActive()
                                val row = wanted[cursor.getString(0)] ?: continue
                                val uri = cursor.getString(1)
                                if (row.savedUri != uri || row.mediaType.name != cursor.getString(2) ||
                                    row.sizeBytes != cursor.getLong(3) || row.createdAtEpochMillis != cursor.getLong(4) ||
                                    row.hidden || row.isPrivate) continue
                                val value = JSONArray(cursor.getString(5))
                                val keys = (0 until value.length()).mapTo(HashSet(), value::getString)
                                if (aliases.put(uri, keys)?.let { it != keys } == true) ambiguous.add(uri)
                            }
                        }
                        ambiguous.forEach(aliases::remove)
                        VisualCandidateSnapshot(generation, aliases)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    empty
                }
            }
        }

    suspend fun write(refs: List<LibraryMediaRef>, stamp: PhoneStoreStamp, privacy: String,
        blocked: Set<String>, valid: () -> Boolean): Boolean = withContext(Dispatchers.IO) {
        val version = stamp.versions ?: return@withContext false
        val generation = stamp.generation ?: return@withContext false
        GalleryStartupCatalog.withWriteLock {
            if (!valid()) return@withWriteLock false
            try {
                SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                    db.beginTransaction()
                    try {
                        db.execSQL("CREATE TABLE IF NOT EXISTS visual_app_link (id TEXT PRIMARY KEY NOT NULL, uri TEXT NOT NULL, kind TEXT NOT NULL, bytes INTEGER NOT NULL, created INTEGER NOT NULL, aliases TEXT NOT NULL)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS visual_app_link_uri ON visual_app_link(uri)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS visual_app_link_stamp (slot INTEGER PRIMARY KEY CHECK(slot=1), version TEXT NOT NULL, generation TEXT NOT NULL, privacy TEXT NOT NULL)")
                        val incoming = LinkedHashMap<String, ContentValues>()
                        for (ref in refs) {
                            currentCoroutineContext().ensureActive()
                            val row = ref.item
                            if (visualIdentityTarget(row) == null || collectionRefBlocked(ref, blocked) ||
                                ref.aliases.none { it.startsWith("file-stat:") }) continue
                            val values = ContentValues().apply {
                                put("id", row.id)
                                put("uri", row.savedUri)
                                put("kind", row.mediaType.name)
                                put("bytes", row.sizeBytes)
                                put("created", row.createdAtEpochMillis)
                                put("aliases", JSONArray(ref.aliases.filter { it != ref.key }.sorted()).toString())
                            }
                            require(incoming.put(row.id, values) == null)
                        }
                        val removed = ArrayList<String>()
                        db.rawQuery("SELECT id,uri,kind,bytes,created,aliases FROM visual_app_link", null).use { cursor ->
                            while (cursor.moveToNext()) {
                                currentCoroutineContext().ensureActive()
                                val id = cursor.getString(0)
                                val next = incoming[id]
                                if (next == null) removed.add(id)
                                else if (next.getAsString("uri") == cursor.getString(1) &&
                                    next.getAsString("kind") == cursor.getString(2) &&
                                    next.getAsLong("bytes") == cursor.getLong(3) &&
                                    next.getAsLong("created") == cursor.getLong(4) &&
                                    next.getAsString("aliases") == cursor.getString(5)) incoming.remove(id)
                            }
                        }
                        for (id in removed) {
                            currentCoroutineContext().ensureActive()
                            db.delete("visual_app_link", "id=?", arrayOf(id))
                        }
                        for (values in incoming.values) {
                            currentCoroutineContext().ensureActive()
                            db.replaceOrThrow("visual_app_link", null, values)
                        }
                        db.replaceOrThrow("visual_app_link_stamp", null, ContentValues().apply {
                            put("slot", 1)
                            put("version", version)
                            put("generation", generation)
                            put("privacy", privacy)
                        })
                        currentCoroutineContext().ensureActive()
                        if (!valid()) return@withWriteLock false
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }
}
