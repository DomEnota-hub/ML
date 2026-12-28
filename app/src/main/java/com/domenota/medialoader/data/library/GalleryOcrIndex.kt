package com.domenota.medialoader.data.library

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.BatteryManager
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.editor.LocalTextOcr
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.logging.OcrFileDiagnostic
import kotlinx.coroutines.CancellationException
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import com.domenota.medialoader.data.storage.HistoricalRecoverySignals
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Immutable worker result. Equality is intentionally referential on the UI;
 * semantic comparison of the potentially large work key belongs on Default. */
internal class GalleryOcrPreparedInputs(val photos: List<LibraryMediaRef>,
    val fingerprints: Map<String,String>, private val key: Map<List<Any?>,Int>) {
    fun sameContent(other: GalleryOcrPreparedInputs): Boolean = key == other.key
}

internal object GalleryOcrPolicy {
    const val MAX_TEXT = 16384
    const val BATCH = 8
    // Limit uncommitted recognition work if access or catalogue changes.
    const val CHECKPOINT_BATCH = 4
    fun hash(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(64) {
            val hex = "0123456789abcdef"
            bytes.forEach { b -> val n = b.toInt() and 255; append(hex[n ushr 4]); append(hex[n and 15]) }
        }
    }
    fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
    fun photoInputs(refs:List<LibraryMediaRef>, fingerprints:Map<String,String>):Pair<List<LibraryMediaRef>,Map<String,String>> {
        val photos=refs.filter{it.item.mediaType==MediaType.PHOTO}
        val relevant=buildMap { photos.forEach { ref -> ref.item.savedUri?.let { uri -> fingerprints[uri]?.let{put(uri,it)} } } }
        return photos to relevant
    }
    fun prepareInputs(refs: List<LibraryMediaRef>, fingerprints: Map<String,String>): GalleryOcrPreparedInputs {
        val (photos, relevant) = photoInputs(refs, fingerprints)
        return GalleryOcrPreparedInputs(photos, relevant, workKey(photos, relevant))
    }
    // Order, display title, favorites and unrelated media do not identify OCR
    // inputs. Keep the complete access/identity fields and duplicate multiplicity.
    fun workKey(photos: List<LibraryMediaRef>, fingerprints: Map<String,String>): Map<List<Any?>,Int> =
        photos.groupingBy { ref -> listOf<Any?>(ref.key, ref.appDownloadId, ref.aliases,
            ref.item.id, ref.item.savedUri, ref.item.sizeBytes, ref.item.state,
            ref.item.mediaType, ref.item.isPrivate, ref.item.hidden,
            ref.item.savedUri?.let(fingerprints::get)) }.eachCount()

    private val statPattern = Regex("file-stat:(-?[0-9]+):([0-9]+):([0-9]+):(-?[0-9]+)")
    fun physicalHashes(aliases: Set<String>): Set<String> = aliases.mapNotNullTo(linkedSetOf()) { alias ->
        statPattern.matchEntire(alias)?.groupValues
            ?.takeIf { it[2].toLongOrNull()?.let { inode -> inode != 0L } == true }
            ?.let { hash("inode:${it[1]}:${it[2]}") }
    }

    fun publicPhoto(ref: LibraryMediaRef, blocked: Set<String>): Boolean =
        ref.item.mediaType == MediaType.PHOTO && ref.item.state == DownloadState.COMPLETED &&
            !ref.item.isPrivate && !ref.item.hidden && !ref.item.savedUri.isNullOrBlank() &&
            (ref.aliases + ref.key + ref.item.id + listOfNotNull(ref.appDownloadId, ref.appDownloadId?.let { "app:$it" }))
                .none(blocked::contains)
}

internal data class GalleryOcrCandidate(
    val ref: LibraryMediaRef, val key: String, val version: String,
    val stats: Set<String>, val providerModified: String?, val providerGeneration: String?,
) {
    fun same(other: LibraryMediaRef): Boolean = other.key == ref.key &&
        other.item.savedUri == ref.item.savedUri && other.item.sizeBytes == ref.item.sizeBytes &&
        GalleryOcrPolicy.publicPhoto(other, emptySet()) &&
        (stats.isEmpty() || other.aliases.any(stats::contains))
    fun identityHashes(): Set<String> = (ref.aliases + ref.key + ref.item.id +
        listOfNotNull(ref.appDownloadId, ref.appDownloadId?.let { "app:$it" }, ref.item.savedUri))
        .mapTo(linkedSetOf(), GalleryOcrPolicy::hash)
    fun identityRecord(): String = JSONObject()
        .put("aliases", JSONArray(identityHashes().toList()))
        .put("physical", JSONArray(GalleryOcrPolicy.physicalHashes(ref.aliases).toList())).toString()
    fun admitted(context: Context, epoch: Long): Boolean =
        !HistoricalRecoverySignals.isRunning.value &&
            DuplicatePrivacyGuard.accepts(context, epoch, ref.appDownloadId ?: ref.key,
                ref.aliases + ref.key + ref.item.id)
    suspend fun stillSame(context: Context): Boolean = withContext(Dispatchers.IO) {
        val uri = requireNotNull(ref.item.savedUri)
        if (stats.isNotEmpty() && PublicMediaIdentity.capture(context, uri).none(stats::contains))
            return@withContext false
        if (providerModified == null && providerGeneration == null) return@withContext stats.isNotEmpty()
        val parsed = Uri.parse(uri)
        if (parsed.authority != "media") return@withContext false
        val columns = buildList {
            if (providerModified != null) add("date_modified")
            if (providerGeneration != null) add("generation_modified")
        }
        try {
            context.contentResolver.query(parsed, columns.toTypedArray(), null, null, null)?.use { cursor ->
                cursor.moveToFirst() && columns.all { name ->
                    val i = cursor.getColumnIndex(name)
                    i >= 0 && !cursor.isNull(i) &&
                        cursor.getLong(i).toString() == (if (name == "date_modified") providerModified else providerGeneration)
                }
            } == true
        } catch (_: Exception) { false }
    }
}

internal enum class OcrFailureReason { VALIDATION, SOURCE_CHANGED, READ, CHECKPOINT }
internal enum class OcrReadStage { READ, DECODE, RECOGNIZE, UNSUPPORTED }
internal class GalleryOcrReadException(val stage: OcrReadStage, cause: Exception) : Exception(cause)

/** Retry budget scoped to the live access fence and exact source version.
 * READ counts may be restored from the guarded OCR index after process restart.
 * A changed source or explicit retry starts a fresh budget. */
internal class OcrRetryBudget(private val limit: Int = 2) {
    private data class Failure(val version: String, val attempts: Int, val reason: OcrFailureReason)
    private val failures = mutableMapOf<String, Failure>()
    fun retain(catalog: GalleryOcrCatalog) {
        failures.entries.removeAll { (key, failure) -> catalog.byKey[key]?.version != failure.version }
    }
    fun canTry(candidate: GalleryOcrCandidate): Boolean =
        (failures[candidate.key]?.takeIf { it.version == candidate.version }?.attempts ?: 0) < limit
    fun record(candidate: GalleryOcrCandidate, reason: OcrFailureReason) {
        val old = failures[candidate.key]?.takeIf { it.version == candidate.version }
        failures[candidate.key] = Failure(candidate.version, (old?.attempts ?: 0) + 1, reason)
    }
    fun restoreReadFailure(candidate: GalleryOcrCandidate, attempts: Int) {
        val old=failures[candidate.key]?.takeIf { it.version==candidate.version }
        if(attempts>0 && attempts>(old?.attempts?:0))
            failures[candidate.key]=Failure(candidate.version,attempts.coerceAtMost(limit),OcrFailureReason.READ)
    }
    fun clear(key: String) { failures.remove(key) }
    fun reset() { failures.clear() }
    fun counts(): Map<OcrFailureReason,Int> = failures.values.groupingBy { it.reason }.eachCount()
}

internal class GalleryOcrCatalog(refs: List<LibraryMediaRef>, fingerprints: Map<String, String>, blocked: Set<String>) {
    private val public = refs.filter { GalleryOcrPolicy.publicPhoto(it, blocked) }
    val candidates: List<GalleryOcrCandidate> = public.mapNotNull { ref ->
        val uri = requireNotNull(ref.item.savedUri)
        val stats = ref.aliases.filter { it.startsWith("file-stat:") }.toSet()
        val fingerprint = fingerprints[uri]
        val values = fingerprint?.split('\u0000').orEmpty()
        val provider = if (Uri.parse(uri).authority == "media" && values.size >= 12) values.takeLast(2) else emptyList()
        val modified = provider.getOrNull(0)?.takeIf { it.toLongOrNull() != null }
        val generation = provider.getOrNull(1)?.takeIf { it.toLongOrNull() != null }
        if (stats.isEmpty() && modified == null && generation == null) return@mapNotNull null
        val key = GalleryOcrPolicy.hash(ref.appDownloadId?.let { "app:$it" } ?: "phone:" + ref.key)
        val version = GalleryOcrPolicy.hash(listOf(uri, ref.item.sizeBytes, stats.sorted(), fingerprint).joinToString("\u0000"))
        GalleryOcrCandidate(ref, key, version, stats, modified, generation)
    }.groupBy { it.key }.values.mapNotNull { it.singleOrNull() }
    val byKey = candidates.associateBy { it.key }
    val unverified = public.size - candidates.size
}

/** Derived metadata in noBackup, with bounded text and transactional checkpoints.
 * The shared privacy lock also protects writes from concurrent private moves. */
internal class GalleryOcrIndex(context: Context, name: String = FILE) {
    private val context = context.applicationContext
    private val file = File(this.context.noBackupFilesDir, name)
    fun exists(): Boolean = file.exists()
    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null).also { db ->
        try {
            db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE IF NOT EXISTS image_ocr (k TEXT PRIMARY KEY, v TEXT NOT NULL, body TEXT NOT NULL, aliases TEXT)")
            db.execSQL("CREATE TABLE IF NOT EXISTS image_ocr_read_failure (k TEXT PRIMARY KEY, v TEXT NOT NULL, attempts INTEGER NOT NULL, aliases TEXT)")
            val columns = db.rawQuery("PRAGMA table_info(image_ocr)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            if ("aliases" !in columns) db.execSQL("ALTER TABLE image_ocr ADD COLUMN aliases TEXT")
            val failureColumns = db.rawQuery("PRAGMA table_info(image_ocr_read_failure)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
            if ("aliases" !in failureColumns) db.execSQL("ALTER TABLE image_ocr_read_failure ADD COLUMN aliases TEXT")
        } catch (failure: Throwable) { db.close(); throw failure }
    }
    private fun requireCurrent(epoch: Long, active: () -> Boolean) {
        check(active() && !HistoricalRecoverySignals.isRunning.value &&
            DuplicatePrivacyGuard.generation(context) == epoch) { "Доступ изменился" }
    }
    suspend fun reconcile(catalog: GalleryOcrCatalog, epoch: Long, active: () -> Boolean): Set<String> =
        withContext(Dispatchers.IO) {
            synchronized(DuplicatePrivacyGuard.lock) {
                requireCurrent(epoch, active)
                open().use { db ->
                    val ready = linkedSetOf<String>()
                    val stale = mutableListOf<String>()
                    val legacy = mutableListOf<String>()
                    db.rawQuery("SELECT k,v,aliases IS NULL FROM image_ocr", null).use { cursor ->
                        while (cursor.moveToNext()) {
                            val key = cursor.getString(0)
                            val candidate = catalog.byKey[key]
                            if (candidate != null && candidate.version == cursor.getString(1) && candidate.admitted(context, epoch)) {
                                ready += key
                                if(cursor.getInt(2)!=0)legacy += key
                            } else stale += key
                        }
                    }
                    db.beginTransaction()
                    try {
                        stale.forEach { db.delete("image_ocr", "k=?", arrayOf(it)) }
                        // Backfill only exact current/admitted legacy checkpoints. No OCR rerun.
                        legacy.forEach { key ->
                            val candidate = requireNotNull(catalog.byKey[key])
                            db.execSQL("UPDATE image_ocr SET aliases=? WHERE k=? AND aliases IS NULL",
                                arrayOf(candidate.identityRecord(), key))
                        }
                        requireCurrent(epoch, active)
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    ready
                }
            }
        }
    suspend fun checkpoint(rows: List<Pair<GalleryOcrCandidate, String>>, epoch: Long, active: () -> Boolean): Set<String> =
        withContext(Dispatchers.IO) {
            synchronized(DuplicatePrivacyGuard.lock) {
                requireCurrent(epoch, active)
                val written = linkedSetOf<String>()
                open().use { db ->
                    db.beginTransaction()
                    try {
                        rows.forEach { (candidate, body) ->
                            if (candidate.admitted(context, epoch)) {
                                db.execSQL("INSERT OR REPLACE INTO image_ocr(k,v,body,aliases) VALUES(?,?,?,?)",
                                    arrayOf(candidate.key, candidate.version, GalleryOcrPolicy.normalized(body).take(GalleryOcrPolicy.MAX_TEXT),
                                        candidate.identityRecord()))
                                db.delete("image_ocr_read_failure","k=?",arrayOf(candidate.key))
                                written += candidate.key
                            }
                        }
                        requireCurrent(epoch, active)
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                }
                written
            }
        }
    // Failure receipts contain only hashed identity/version and a bounded count.
    // Never mark an unreadable image as recognized.
    suspend fun readFailures(catalog: GalleryOcrCatalog, epoch: Long, active: () -> Boolean,
        reset: Boolean = false): Map<String,Int> = withContext(Dispatchers.IO) {
        synchronized(DuplicatePrivacyGuard.lock) {
            requireCurrent(epoch,active)
            open().use { db ->
                db.beginTransaction()
                try {
                    if(reset)db.delete("image_ocr_read_failure",null,null)
                    val result=mutableMapOf<String,Int>()
                    val stale=mutableListOf<String>()
                    val legacy = mutableListOf<String>()
                    db.rawQuery("SELECT k,v,attempts,aliases IS NULL FROM image_ocr_read_failure",null).use { cursor ->
                        while(cursor.moveToNext()){
                            val key=cursor.getString(0)
                            val candidate=catalog.byKey[key]
                            val attempts=cursor.getInt(2)
                            // An absent row may be a temporary source/access change.
                            // Hashed receipts are not searchable text or read authority.
                            // Do not discard them merely because a catalogue omits the row.
                            if (attempts !in 1..2) stale += key
                            else if (candidate != null) {
                                if (candidate.version != cursor.getString(1) || !candidate.admitted(context,epoch))
                                    stale += key
                                else {
                                    result[key] = attempts
                                    if (cursor.getInt(3) != 0) legacy += key
                                }
                            }
                        }
                    }
                    stale.forEach { db.delete("image_ocr_read_failure","k=?",arrayOf(it)) }
                    legacy.forEach { key ->
                        val candidate = requireNotNull(catalog.byKey[key])
                        db.execSQL("UPDATE image_ocr_read_failure SET aliases=? WHERE k=? AND aliases IS NULL",
                            arrayOf(candidate.identityRecord(), key))
                    }
                    requireCurrent(epoch,active)
                    db.setTransactionSuccessful()
                    result
                } finally { db.endTransaction() }
            }
        }
    }
    suspend fun recordReadFailure(candidate: GalleryOcrCandidate, epoch: Long,
        stage: OcrReadStage? = null, active: () -> Boolean): Int =
        withContext(Dispatchers.IO) {
            synchronized(DuplicatePrivacyGuard.lock) {
                requireCurrent(epoch,active)
                if(!candidate.admitted(context,epoch))return@synchronized 0
                open().use { db ->
                    db.beginTransaction()
                    try {
                        val previous=db.rawQuery("SELECT attempts FROM image_ocr_read_failure WHERE k=? AND v=?",
                            arrayOf(candidate.key,candidate.version)).use { cursor ->
                            if(cursor.moveToFirst())cursor.getInt(0).coerceIn(0,2) else 0
                        }
                        val attempts=if(stage==OcrReadStage.UNSUPPORTED)2 else (previous+1).coerceAtMost(2)
                        db.execSQL("INSERT OR REPLACE INTO image_ocr_read_failure(k,v,attempts,aliases) VALUES(?,?,?,?)",
                            arrayOf(candidate.key,candidate.version,attempts,candidate.identityRecord()))
                        requireCurrent(epoch,active)
                        db.setTransactionSuccessful()
                        attempts
                    } finally { db.endTransaction() }
                }.also { attempts ->
                    // Explicit user diagnostic: a public basename only, no URI,
                    // exception text, recognized content or private metadata.
                    if (stage != null && active() && candidate.admitted(context,epoch) &&
                        GalleryOcrPolicy.publicPhoto(candidate.ref,DuplicatePrivacyGuard.currentBlockedKeys())) {
                        val name = OcrFileDiagnostic.basename(candidate.ref.item.originalName)
                        AppLog.w("OCR","OCR_FILE_FAILURE · stage=$stage · attempt=$attempts · file=$name")
                    }
                }
            }
        }
    suspend fun search(catalog: GalleryOcrCatalog, query: String, epoch: Long, active: () -> Boolean): List<GalleryOcrCandidate> =
        withContext(Dispatchers.IO) {
            val term = GalleryOcrPolicy.normalized(query.take(512))
            if (term.isEmpty() || !file.exists()) return@withContext emptyList()
            synchronized(DuplicatePrivacyGuard.lock) {
                requireCurrent(epoch, active)
                if (!file.exists()) return@synchronized emptyList()
                open().use { db ->
                    db.rawQuery("SELECT k,v FROM image_ocr WHERE instr(body,?)>0", arrayOf(term)).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                val candidate = catalog.byKey[cursor.getString(0)]
                                if (candidate != null && candidate.version == cursor.getString(1) &&
                                    candidate.admitted(context, epoch)) add(candidate)
                            }
                        }
                    }
                }
            }
        }
    companion object {
        private const val FILE = "gallery-ocr-v1.db"
        private val identityHashPattern = Regex("[0-9a-f]{64}")
        private val privacyInvalidations = MutableStateFlow(0L)
        val invalidations = privacyInvalidations.asStateFlow()
        /** Called before a private move, under the same lock as every OCR writer.
         * Keep only rows with proven unrelated identity; missing/corrupt/legacy
         * metadata is never proof. Unknown source retains the original full purge. */
        fun clearForPrivacy(context: Context, id: String? = null, identities: Set<String> = emptySet()) =
            synchronized(DuplicatePrivacyGuard.lock) {
                val store = GalleryOcrIndex(context)
                val physical = GalleryOcrPolicy.physicalHashes(identities)
                if (id.isNullOrBlank() || physical.isEmpty()) {
                    SQLiteDatabase.deleteDatabase(store.file)
                    check(!store.file.exists() && !File(store.file.path + "-journal").exists() &&
                        !File(store.file.path + "-wal").exists()) { "Не удалось очистить публичный OCR-индекс" }
                } else if (store.file.exists()) {
                    val revoked = (identities + id).mapTo(hashSetOf(), GalleryOcrPolicy::hash)
                    store.open().use { db ->
                        db.beginTransaction()
                        try {
                            // Both checkpoints and failure receipts carry the same
                            // hashed identity proof. An unrelated private move must
                            // not reset an exhausted public file's retry budget.
                            for (table in listOf("image_ocr", "image_ocr_read_failure")) {
                            val remove = mutableListOf<String>()
                            db.rawQuery("SELECT k,aliases FROM $table", null).use { cursor ->
                                while (cursor.moveToNext()) {
                                    val keep = runCatching {
                                        val record = JSONObject(cursor.getString(1))
                                        fun hashes(name: String): Set<String> {
                                            val values = record.getJSONArray(name)
                                            require(values.length() in 1..256)
                                            return (0 until values.length()).mapTo(hashSetOf()) { values.getString(it) }
                                                .also { require(it.all { key -> identityHashPattern.matches(key) }) }
                                        }
                                        hashes("aliases").none(revoked::contains) &&
                                            hashes("physical").none(physical::contains)
                                    }.getOrDefault(false)
                                    if (!keep) remove += cursor.getString(0)
                                }
                            }
                            if (remove.isNotEmpty()) db.compileStatement("DELETE FROM $table WHERE k=?").use { statement ->
                                for (key in remove) {
                                    statement.bindString(1, key)
                                    statement.executeUpdateDelete()
                                }
                            }
                            }
                            db.setTransactionSuccessful()
                        } finally { db.endTransaction() }
                    }
                }
                privacyInvalidations.value++
            }
    }
}

internal object GalleryOcrReader {
    private const val EDGE = 2048
    fun charging(context: Context): Boolean = context.getSystemService(BatteryManager::class.java)?.isCharging == true
    suspend fun read(context: Context, candidate: GalleryOcrCandidate): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(requireNotNull(candidate.ref.item.savedUri))
        // SVG is not a raster input for the existing decoder. Only an explicit
        // provider MIME type is conclusive; unknown MIME keeps the normal path.
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (mime.equals("image/svg+xml", ignoreCase=true))
            throw GalleryOcrReadException(OcrReadStage.UNSUPPORTED,IllegalArgumentException("Unsupported vector image"))
        val bitmap = try {
            decode(context, uri)
        } catch (e: CancellationException) { throw e }
        catch (e: SecurityException) { throw e }
        catch (e: Exception) {
            val stage = when {
                Build.VERSION.SDK_INT >= 28 && e is ImageDecoder.DecodeException ->
                    if (e.error == ImageDecoder.DecodeException.SOURCE_EXCEPTION) OcrReadStage.READ else OcrReadStage.DECODE
                e is java.io.IOException -> OcrReadStage.READ
                else -> OcrReadStage.DECODE
            }
            throw GalleryOcrReadException(stage,e)
        }
        val bytes = bitmap.allocationByteCount.toLong()
        com.domenota.medialoader.core.logging.MediaResourceCounters.ocrAllocated(bytes)
        try {
            currentCoroutineContext().ensureActive()
            try { LocalTextOcr.readIndexPage(context, bitmap).text }
            catch (e: CancellationException) { throw e }
            catch (e: SecurityException) { throw e }
            catch (e: Exception) { throw GalleryOcrReadException(OcrReadStage.RECOGNIZE,e) }
        } finally {
            bitmap.recycle()
            com.domenota.medialoader.core.logging.MediaResourceCounters.ocrReleased(bytes)
        }
    }
    private fun decode(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val w = info.size.width; val h = info.size.height
                require(w > 0 && h > 0)
                val scale = minOf(1.0, EDGE.toDouble() / maxOf(w, h))
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        require(options.outWidth > 0 && options.outHeight > 0)
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > EDGE) sample *= 2
        val raw = requireNotNull(resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        })
        val orientation = try { resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } } catch (_: Exception) { null }
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> matrix.setScale(1f, -1f)
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(-90f)
        }
        if (matrix.isIdentity) return raw
        return try { Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also {
            if (it !== raw) raw.recycle()
        } } catch (failure: Throwable) { raw.recycle(); throw failure }
    }
}
