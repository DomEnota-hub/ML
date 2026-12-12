package com.domenota.medialoader.data.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Provider metadata in the gallery database, independent of history and presentation.
 * A stored snapshot is evidence of a complete provider query, not permission to display
 * any of its rows. Callers must still prove live access and apply the public deny rules.
 */
internal class VisualProviderCatalog(context: Context) {
    private val file = GalleryStartupCatalog.databaseFile(context)

    suspend fun read(access: String, privacy: String, stamp: PhoneStoreStamp): CachedPhoneLibrary? =
        readSnapshot(access, privacy, stamp, forReconciliation = false)

    /** An older generation is only a seed for matching row fingerprints against a new provider query. */
    suspend fun readForReconciliation(access: String, privacy: String, stamp: PhoneStoreStamp): CachedPhoneLibrary? =
        readSnapshot(access, privacy, stamp, forReconciliation = true)

    suspend fun readAddresses(access: String, privacy: String, stamp: PhoneStoreStamp,
        addresses: Set<String>): CachedPhoneLibrary? =
        if (addresses.isEmpty()) null else readSnapshot(access, privacy, stamp,
            forReconciliation = false, addresses = addresses)

    private suspend fun readSnapshot(
        access: String, privacy: String, stamp: PhoneStoreStamp, forReconciliation: Boolean,
        addresses: Set<String>? = null,
    ): CachedPhoneLibrary? = withContext(Dispatchers.IO) {
            fun miss(reason:String):CachedPhoneLibrary? {
                com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-provider-read:$reason",
                    "Gallery provider SQL read · result=$reason · reconcile=$forReconciliation · addressed=${addresses!=null}")
                return null
            }
            val version = stamp.versions ?: return@withContext miss("VERSION_UNAVAILABLE")
            val generation = stamp.generation ?: return@withContext miss("GENERATION_UNAVAILABLE")
            GalleryStartupCatalog.withReadLock("provider") {
                if (!file.isFile) return@withReadLock miss("FILE_MISSING")
                try {
                    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        val (total, storedGeneration) = db.rawQuery(
                            "SELECT total, generation FROM visual_provider_stamp WHERE slot=1 AND access=? AND privacy=? AND version=?",
                            arrayOf(access, privacy, version)
                        ).use { cursor ->
                            if (!cursor.moveToFirst()) return@withReadLock miss("ACCESS_PRIVACY_OR_VERSION_MISMATCH")
                            cursor.getInt(0) to cursor.getString(1)
                        }
                        if (storedGeneration != generation &&
                            !(forReconciliation && generationsAdvance(storedGeneration, generation))) {
                            // Log whether the provider advanced or reset; never
                            // treat an older receipt as permission to use aliases.
                            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-provider-generation",
                                "Gallery provider generation changed · advanced=${generationsAdvance(storedGeneration,generation)} · addressed=${addresses!=null}")
                            return@withReadLock miss("GENERATION_MISMATCH")
                        }
                        require(total in 0..MAX_ROWS)
                        val rows = ArrayList<DownloadEntity>(minOf(total, addresses?.size ?: total))
                        val identities = HashMap<String, Set<String>>()
                        val fingerprints = HashMap<String, String>()
                        suspend fun readRows(selection: String, args: Array<String>?) {
                            db.rawQuery("SELECT $COLUMNS FROM visual_provider $selection", args).use { cursor ->
                                while (cursor.moveToNext()) {
                                    currentCoroutineContext().ensureActive()
                                    check(rows.size < total)
                                    val record = cursor.record()
                                    val uri = requireNotNull(record.row.savedUri)
                                    require(identities.put(uri, record.aliases) == null)
                                    record.fingerprint?.let { fingerprints[uri] = it }
                                    rows.add(record.row)
                                }
                            }
                        }
                        if (addresses == null) {
                            readRows("ORDER BY created DESC, legacy_id, uri", null)
                            check(rows.size == total)
                        } else {
                            for (batch in addresses.chunked(256)) {
                                val placeholders = batch.joinToString(",") { "?" }
                                readRows("WHERE uri IN ($placeholders)", batch.toTypedArray())
                            }
                        }
                        CachedPhoneLibrary(PhoneMediaSnapshot(rows, identities, fingerprints),
                            PhoneStoreStamp(version, storedGeneration), complete = addresses == null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: SQLiteDatabaseCorruptException) {
                    miss("CORRUPT") // Exclusive writer/clear owns recovery.
                } catch (e: Exception) {
                    miss("READ_ERROR_${e.javaClass.simpleName}")
                }
            }
        }

    suspend fun replace(
        access: String,
        privacy: String,
        stamp: PhoneStoreStamp,
        snapshot: PhoneMediaSnapshot,
        valid: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val version = stamp.versions ?: return@withContext false
        val generation = stamp.generation ?: return@withContext false
        if (snapshot.items.size > MAX_ROWS) return@withContext false
        GalleryStartupCatalog.withWriteLock {
            if (!valid()) return@withWriteLock false
            try {
                val incoming = LinkedHashMap<String, Record>()
                for (row in snapshot.items) {
                    currentCoroutineContext().ensureActive()
                    val uri = requireNotNull(row.savedUri)
                    require(row.providerId == "device" && row.state == DownloadState.COMPLETED)
                    require(row.mediaType in VISUAL_TYPES && !row.hidden && !row.isPrivate)
                    require(incoming.put(uri, Record(row, requireNotNull(snapshot.identities[uri]),
                        snapshot.fingerprints[uri])) == null)
                }
                SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                    db.beginTransaction()
                    try {
                        createTables(db)
                        val removed = ArrayList<String>()
                        db.rawQuery("SELECT $COLUMNS FROM visual_provider", null).use { cursor ->
                            while (cursor.moveToNext()) {
                                currentCoroutineContext().ensureActive()
                                val old = cursor.record()
                                val uri = requireNotNull(old.row.savedUri)
                                val next = incoming[uri]
                                if (next == null) removed.add(uri)
                                else if (old == next) incoming.remove(uri)
                            }
                        }
                        for (uri in removed) {
                            currentCoroutineContext().ensureActive()
                            db.delete("visual_provider", "uri=?", arrayOf(uri))
                        }
                        for (record in incoming.values) {
                            currentCoroutineContext().ensureActive()
                            check(db.replaceOrThrow("visual_provider", null, record.values()) != -1L)
                        }
                        db.replaceOrThrow("visual_provider_stamp", null, ContentValues().apply {
                            put("slot", 1)
                            put("access", access)
                            put("privacy", privacy)
                            put("version", version)
                            put("generation", generation)
                            put("total", snapshot.items.size)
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
            } catch (_: SQLiteDatabaseCorruptException) {
                SQLiteDatabase.deleteDatabase(file)
                false
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Compare immutable provider snapshots on the IO worker, then touch only
     * changed addresses in SQLite. Cold/missing receipts use the full writer. */
    suspend fun replaceKnownSnapshot(
        access: String, privacy: String, before: PhoneStoreStamp?, after: PhoneStoreStamp,
        previous: PhoneMediaSnapshot?, snapshot: PhoneMediaSnapshot, valid: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        if (before != null && previous != null) {
            val old = previous.items.associateBy { requireNotNull(it.savedUri) }
            val next = snapshot.items.associateBy { requireNotNull(it.savedUri) }
            if (old.size == previous.items.size && next.size == snapshot.items.size) {
                val changed = next.filter { (uri, row) -> old[uri] != row ||
                    previous.identities[uri] != snapshot.identities[uri] ||
                    previous.fingerprints[uri] != snapshot.fingerprints[uri] }
                val upserts = PhoneMediaSnapshot(changed.values.toList(),
                    snapshot.identities.filterKeys(changed::containsKey),
                    snapshot.fingerprints.filterKeys(changed::containsKey))
                val removed = old.keys - next.keys
                if (changed.size + removed.size <= maxOf(32, next.size / 4) &&
                    applyDelta(access, privacy, before, after, previous.items.size, upserts, removed, valid))
                    return@withContext true
            }
        }
        replace(access, privacy, after, snapshot, valid)
    }

    /** Apply a delta from a fully observed provider generation. A typed callback
     * alone is never proof of a complete new generation. The baseline receipt
     * must match exactly; a missed/cleared cache falls back to replace(). */
    suspend fun applyDelta(
        access: String, privacy: String, before: PhoneStoreStamp, after: PhoneStoreStamp,
        expectedTotal: Int, upserts: PhoneMediaSnapshot, removed: Set<String>, valid: () -> Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val version = after.versions ?: return@withContext false
        val generation = after.generation ?: return@withContext false
        if (before.versions != version || before.generation == null ||
            !generationsAdvance(before.generation, generation)) return@withContext false
        GalleryStartupCatalog.withWriteLock {
            if (!valid() || !file.isFile) return@withWriteLock false
            try {
                val incoming = LinkedHashMap<String, Record>()
                for (row in upserts.items) {
                    currentCoroutineContext().ensureActive()
                    val uri = requireNotNull(row.savedUri)
                    require(uri !in removed && row.providerId == "device" && row.state == DownloadState.COMPLETED)
                    require(row.mediaType in VISUAL_TYPES && !row.hidden && !row.isPrivate)
                    require(incoming.put(uri, Record(row, requireNotNull(upserts.identities[uri]),
                        upserts.fingerprints[uri])) == null)
                }
                require(incoming.size <= MAX_ROWS && removed.size <= MAX_ROWS)
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.beginTransaction()
                    try {
                        var total = db.rawQuery(
                            "SELECT total FROM visual_provider_stamp WHERE slot=1 AND access=? AND privacy=? AND version=? AND generation=?",
                            arrayOf(access, privacy, version, before.generation)
                        ).use { cursor ->
                            if (!cursor.moveToFirst()) return@withWriteLock false
                            cursor.getInt(0)
                        }
                        require(total in 0..MAX_ROWS && total == expectedTotal)
                        for (uri in removed) {
                            currentCoroutineContext().ensureActive()
                            total -= db.delete("visual_provider", "uri=?", arrayOf(uri))
                        }
                        for ((uri, record) in incoming) {
                            currentCoroutineContext().ensureActive()
                            val exists = db.rawQuery("SELECT 1 FROM visual_provider WHERE uri=?", arrayOf(uri))
                                .use { it.moveToFirst() }
                            check(db.replaceOrThrow("visual_provider", null, record.values()) != -1L)
                            if (!exists) total++
                        }
                        require(total in 0..MAX_ROWS)
                        check(db.update("visual_provider_stamp", ContentValues().apply {
                            put("generation", generation)
                            put("total", total)
                        }, "slot=1", null) == 1)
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
            } catch (_: SQLiteDatabaseCorruptException) {
                SQLiteDatabase.deleteDatabase(file)
                false
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun generationsAdvance(before: String, after: String): Boolean =
        providerGenerationFloor(before, after) != null

    private fun createTables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS visual_provider (
                uri TEXT PRIMARY KEY NOT NULL, legacy_id TEXT NOT NULL, kind TEXT NOT NULL,
                name TEXT NOT NULL, bytes INTEGER, created INTEGER NOT NULL, album TEXT,
                bucket TEXT, duration INTEGER, fingerprint TEXT, aliases TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE INDEX IF NOT EXISTS visual_provider_date
            ON visual_provider(created DESC, legacy_id, uri)
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS visual_provider_stamp (
                slot INTEGER PRIMARY KEY CHECK(slot=1), access TEXT NOT NULL, privacy TEXT NOT NULL,
                version TEXT NOT NULL, generation TEXT NOT NULL, total INTEGER NOT NULL
            )
        """.trimIndent())
    }

    // Legacy IDs are annotations for the compatibility reader. The unique key
    // of this table is the entire typed provider address, never the number alone.
    private data class Record(val row: DownloadEntity, val aliases: Set<String>, val fingerprint: String?) {
        fun values() = ContentValues().apply {
            put("uri", row.savedUri)
            put("legacy_id", row.id)
            put("kind", row.mediaType.name)
            put("name", row.originalName)
            put("bytes", row.sizeBytes)
            put("created", row.createdAtEpochMillis)
            put("album", row.groupId)
            put("bucket", row.bulkMediaKey)
            put("duration", row.durationMs)
            put("fingerprint", fingerprint)
            put("aliases", JSONArray(aliases.sorted()).toString())
        }
    }

    private fun Cursor.record(): Record {
        val uri = getString(0)
        val type = MediaType.valueOf(getString(2))
        require(type in VISUAL_TYPES)
        val array = JSONArray(getString(10))
        return Record(
            DownloadEntity(getString(1), "device", getString(3), type, DownloadState.COMPLETED,
                uri, nullableLong(4), getLong(5), previewUrl = uri, groupId = getString(6),
                bulkMediaKey = getString(7), durationMs = nullableLong(8)),
            (0 until array.length()).mapTo(linkedSetOf(), array::getString),
            getString(9)
        )
    }

    private fun Cursor.nullableLong(index: Int): Long? = if (isNull(index)) null else getLong(index)

    companion object {
        private const val MAX_ROWS = 100_000
        private const val COLUMNS = "uri,legacy_id,kind,name,bytes,created,album,bucket,duration,fingerprint,aliases"
        private val VISUAL_TYPES = setOf(MediaType.PHOTO, MediaType.VIDEO)
    }
}
