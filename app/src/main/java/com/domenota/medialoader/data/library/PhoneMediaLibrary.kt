package com.domenota.medialoader.data.library

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal data class PhoneMediaSnapshot(val items: List<DownloadEntity>, val identities: Map<String, Set<String>>,
    val fingerprints: Map<String, String> = emptyMap())

/** Aggregate measurements only: no locators, names or file contents. */
internal data class PhoneScanMetrics(
    val rows:Int=0, val identityReused:Int=0, val identityFallbacks:Int=0,
    val queryMs:Long=0, val identityMs:Long=0, val progressMs:Long=0,
) {
    fun logFields()="rows=$rows · reused=$identityReused · fallback=$identityFallbacks · queryMs=$queryMs · identityMs=$identityMs · progressMs=$progressMs"
}

/** Resolve cursor columns once per collection rather than for every row. */
internal class PhoneMediaColumns(private val cursor:Cursor) {
    private val indices = listOf("_id","_display_name","_size","date_added","_data","date_modified",
        MediaStore.MediaColumns.GENERATION_MODIFIED,"duration","title","artist","relative_path",
        "volume_name","bucket_display_name","bucket_id").associateWith(cursor::getColumnIndex)
    private fun index(name:String):Int? = indices[name]?.takeIf{it>=0&&!cursor.isNull(it)}
    fun raw(name:String):String? = index(name)?.let(cursor::getString)
    fun string(name:String):String? = raw(name)?.trim()?.takeIf{it.isNotEmpty()&&it!="<unknown>"}
    fun number(name:String):Long? = index(name)?.let(cursor::getLong)
}

/** Ephemeral metadata only: no history imports, file reads, or media mutations. */
class PhoneMediaLibrary(context: Context) {
    private val context = context.applicationContext

    suspend fun scan(mode: AppMode): List<DownloadEntity> = scanSnapshot(mode).items

    internal suspend fun scanSnapshot(mode: AppMode, previous: PhoneMediaSnapshot? = null,
        protectedPhysicalKeys: Set<String> = emptySet(),
        onProgress: (suspend (PhoneMediaSnapshot) -> Unit)? = null,
    ): PhoneMediaSnapshot = scanSnapshotImpl(mode,previous,protectedPhysicalKeys,false,onProgress,null)

    internal suspend fun scanSnapshotMeasured(mode:AppMode,previous:PhoneMediaSnapshot?,
        protectedPhysicalKeys:Set<String>,onProgress:(suspend (PhoneMediaSnapshot)->Unit)?,
        onMetrics:(PhoneScanMetrics)->Unit):PhoneMediaSnapshot =
        scanSnapshotImpl(mode,previous,protectedPhysicalKeys,true,onProgress,onMetrics)

    internal suspend fun scanCompleteAudioSnapshot(protectedPhysicalKeys:Set<String>):PhoneMediaSnapshot =
        scanSnapshotImpl(AppMode.MUSIC,null,protectedPhysicalKeys,true,null,null)

    private suspend fun scanSnapshotImpl(mode:AppMode,previous:PhoneMediaSnapshot?,
        protectedPhysicalKeys:Set<String>,requireComplete:Boolean,
        onProgress:(suspend (PhoneMediaSnapshot)->Unit)?,onMetrics:((PhoneScanMetrics)->Unit)?,
        changedAfter: Long? = null):PhoneMediaSnapshot = withContext(Dispatchers.IO) {
        com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
            com.domenota.medialoader.core.logging.LibraryWork.MEDIASTORE_SCAN)
        val editedAudio = if(mode==AppMode.MUSIC) AudioEditedTags.marked(context) else emptySet()
        var queryNanos=0L
        var identityNanos=0L
        var progressNanos=0L
        var rowsVisited=0
        var reusedCount=0
        var fallbackCount=0
        val identities = mutableMapOf<String, Set<String>>()
        val fingerprints = mutableMapOf<String, String>()
        val types = when (mode) {
            AppMode.GALLERY -> listOf(MediaType.PHOTO, MediaType.VIDEO)
            AppMode.MUSIC -> listOf(MediaType.AUDIO)
            AppMode.DOWNLOADER -> emptyList()
        }
        val scannedAccess = mutableMapOf<MediaType, Int>()
        val completedRows = mutableListOf<DownloadEntity>()
        // Each visual progress snapshot starts downstream catalog work. The
        // first page can arrive early, and the next snapshot is the final one.
        val progressPolicy = PhoneScanProgressPolicy(firstPageOnly = mode == AppMode.GALLERY)
        val items = types.flatMap { type ->
            coroutineContext.ensureActive()
            val access = accessLevel(type)
            if (access == 0) return@flatMap emptyList()
            scannedAccess[type] = access
            val uri = when (type) {
                MediaType.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                MediaType.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                MediaType.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val projection = mutableListOf("_id", "_display_name", "_size", "date_added", "_data", "date_modified")
            if (Build.VERSION.SDK_INT >= 30) projection += MediaStore.MediaColumns.GENERATION_MODIFIED
            if (type != MediaType.PHOTO) projection += "duration"
            if (type == MediaType.AUDIO) {
                projection += listOf("title", "artist")
                if (Build.VERSION.SDK_INT >= 29) projection += listOf("relative_path", "volume_name")
            }
            else projection += listOf("bucket_display_name", "bucket_id")
            val rows = mutableListOf<DownloadEntity>()
            // Resolve changed physical identities in bounded batches. An
            // unchanged fingerprint never enters this queue. No per-row
            // coroutine or shared mutable map is used by the workers.
            val pending = ArrayList<Pair<String,String?>>(32)
            suspend fun flushIdentities() {
                if(pending.isEmpty())return
                val started=android.os.SystemClock.elapsedRealtimeNanos()
                val identity=com.domenota.medialoader.data.playback.PublicMediaIdentity
                val checked=coroutineScope {
                    pending.chunked((pending.size+3)/4).map { chunk -> async {
                        chunk.map { (address,path) ->
                            coroutineContext.ensureActive()
                            val pathKeys=path?.let(identity::pathKeys).orEmpty()
                            val fallback=protectedPhysicalKeys.isNotEmpty() &&
                                pathKeys.none{it.startsWith("file-stat:")}
                            val keys=if(fallback) identity.capture(context,address)+pathKeys
                                else identity.uriKeys(address)+pathKeys
                            Triple(address,keys,fallback)
                        }
                    } }.awaitAll().flatten()
                }
                for((address,keys,fallback) in checked) {
                    identities[address]=keys
                    if(fallback)fallbackCount++
                }
                pending.clear()
                identityNanos+=android.os.SystemClock.elapsedRealtimeNanos()-started
            }
            try {
                com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
                    com.domenota.medialoader.core.logging.LibraryWork.MEDIASTORE_QUERY)
                val queryStart=android.os.SystemClock.elapsedRealtimeNanos()
                val cursorResult=context.contentResolver.query(uri, projection.toTypedArray(),
                    changedAfter?.let { "${MediaStore.MediaColumns.GENERATION_MODIFIED}>?" },
                    changedAfter?.let { arrayOf(it.toString()) }, "date_added DESC, _id DESC")
                queryNanos+=android.os.SystemClock.elapsedRealtimeNanos()-queryStart
                if(requireComplete)check(cursorResult!=null){"MediaStore unavailable"}
                cursorResult?.use { cursor ->
                    val columns=PhoneMediaColumns(cursor)
                    while (cursor.moveToNext()) {
                        coroutineContext.ensureActive()
                        rowsVisited++
                        val indexedRow = mapRow(columns, type, uri)
                        val row = if (type == MediaType.AUDIO) AudioEditedTags.read(context, indexedRow, editedAudio) else indexedRow
                        val savedUri = requireNotNull(row.savedUri)
                        val path = columns.raw("_data")?.takeIf { it.isNotBlank() }
                        val modified = columns.number("date_modified")
                        val generation = if (Build.VERSION.SDK_INT >= 30) columns.number(MediaStore.MediaColumns.GENERATION_MODIFIED) else null
                        val fingerprint = buildString {
                            append(path); append('\u0000'); append(row.savedUri); append('\u0000')
                            append(row.originalName); append('\u0000'); append(row.sizeBytes); append('\u0000')
                            append(row.createdAtEpochMillis); append('\u0000'); append(row.groupId); append('\u0000')
                            append(row.bulkMediaKey); append('\u0000'); append(row.durationMs); append('\u0000')
                            append(row.sourceAudioArtist); append('\u0000'); append(row.sourceAudioTitle); append('\u0000')
                            append(modified); append('\u0000'); append(generation)
                        }
                        if (changedAfter != null) check(generation != null && generation > changedAfter) {
                            "Provider did not honor the generation query"
                        }
                        val oldFingerprint=previous?.fingerprints?.get(savedUri)
                        val reusable = (modified != null || generation != null) && oldFingerprint == fingerprint
                        fingerprints[savedUri] = if(reusable) requireNotNull(oldFingerprint) else fingerprint
                        val identityStart=android.os.SystemClock.elapsedRealtimeNanos()
                        val reused=previous?.identities?.get(savedUri)?.takeIf{reusable}
                        if(reused!=null) {
                            identities[savedUri]=reused
                            reusedCount++
                        } else pending.add(savedUri to path)
                        identityNanos+=android.os.SystemClock.elapsedRealtimeNanos()-identityStart
                        if(pending.size>=32)flushIdentities()
                        rows += row
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (onProgress != null &&
                            progressPolicy.shouldPublish(completedRows.size + rows.size, now) &&
                            scannedAccess.all { (kind, level) -> accessLevel(kind) >= level }
                        ) {
                            // First page appears promptly. Audio retains throttled
                            // intermediate snapshots.
                            flushIdentities()
                            if(!scannedAccess.all { (kind, level) -> accessLevel(kind) >= level })
                                throw SecurityException("MediaStore access changed during identity validation")
                            val progressStart=android.os.SystemClock.elapsedRealtimeNanos()
                            onProgress(PhoneMediaSnapshot(completedRows + rows, identities.toMap(), fingerprints.toMap()))
                            progressNanos+=android.os.SystemClock.elapsedRealtimeNanos()-progressStart
                        }
                    }
                }
                flushIdentities()
                // A revocation during a scan must not publish the rows gathered before it.
                if(requireComplete)check(accessLevel(type)>=access){"MediaStore access changed"}
                if (accessLevel(type) >= access) rows.also { completedRows += it } else emptyList()
            } catch (denied: SecurityException) {
                if(requireComplete)throw denied
                emptyList()
            }
        }
        // Recheck each permission once after the scan, rather than a Binder check for every row.
        if(requireComplete)check(scannedAccess.all{(type,access)->accessLevel(type)>=access}){"MediaStore access changed"}
        val allowed = scannedAccess.filter { (type, access) -> accessLevel(type) >= access }.keys
        val validated = items.filter { it.mediaType in allowed }
            .sortedWith(compareByDescending<DownloadEntity> { it.createdAtEpochMillis }.thenBy { it.id })
        val activeUris = validated.mapNotNullTo(hashSetOf()) { it.savedUri }
        onMetrics?.invoke(PhoneScanMetrics(rowsVisited,reusedCount,fallbackCount,
            queryNanos/1_000_000,identityNanos/1_000_000,progressNanos/1_000_000))
        PhoneMediaSnapshot(validated, identities.filterKeys { it in activeUris }, fingerprints.filterKeys { it in activeUris })
    }

    /** Observer callbacks alone cannot qualify a complete generation. Changed
     * metadata, addressed existence, scalar counts and the live stamp must agree. */
    internal suspend fun scanVisualDelta(previous: PhoneMediaSnapshot, before: PhoneStoreStamp,
        after: PhoneStoreStamp, addresses: Set<String>, protectedPhysicalKeys: Set<String>,
        onMetrics: (PhoneScanMetrics) -> Unit = {},
        valid: suspend () -> Boolean = { storeStamp() == after }): PhoneMediaSnapshot? = withContext(Dispatchers.IO) {
        fun miss(reason: String): PhoneMediaSnapshot? {
            com.domenota.medialoader.core.logging.AppLog.i("Library", "Gallery delta fallback · reason=$reason")
            return null
        }
        if (Build.VERSION.SDK_INT < 30 || before.versions == null || before.versions != after.versions)
            return@withContext miss("PROVIDER_VERSION")
        val floor = providerGenerationFloor(before.generation, after.generation) ?: return@withContext miss("GENERATION")
        val kinds = listOf(MediaType.PHOTO, MediaType.VIDEO)
        fun fullAccess() = kinds.all { accessLevel(it) == 2 }
        if (!fullAccess() || previous.items.any { row ->
                row.savedUri?.let { previous.fingerprints[it]?.substringAfterLast('\u0000')?.toLongOrNull()?.takeIf { generation -> generation >= 0 } } == null
            }) return@withContext miss("ACCESS_OR_FINGERPRINT")
        try {
            val changed = scanSnapshotImpl(AppMode.GALLERY, previous, protectedPhysicalKeys,
                true, null, onMetrics, changedAfter = floor)
            val priorUris = previous.items.mapNotNullTo(hashSetOf()) { it.savedUri }
            val changedUris = changed.items.mapNotNullTo(hashSetOf()) { it.savedUri }
            val removed = linkedSetOf<String>()
            val candidates = addresses.filter { it in priorUris && it !in changedUris }
            for ((parent, targets) in candidates.groupBy { it.substringBeforeLast('/') }) {
                val collection = Uri.parse(parent)
                val segments = collection.pathSegments
                check(collection.scheme == "content" && collection.authority == "media" && segments.size == 3 &&
                    segments[1] in setOf("images", "video") && segments[2] == "media")
                for (batch in targets.chunked(256)) {
                    coroutineContext.ensureActive()
                    val ids = batch.map { requireNotNull(it.substringAfterLast('/').toLongOrNull()).toString() }
                    val found = linkedSetOf<String>()
                    com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
                        com.domenota.medialoader.core.logging.LibraryWork.MEDIASTORE_QUERY)
                    val cursor = context.contentResolver.query(collection, arrayOf("_id"),
                        "_id IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray(), null)
                        ?: return@withContext miss("QUERY_UNAVAILABLE")
                    cursor.use {
                        while (it.moveToNext()) {
                            coroutineContext.ensureActive()
                            val id = it.getLong(it.getColumnIndexOrThrow("_id")).toString()
                            check(id in ids && found.add(id))
                        }
                    }
                    batch.filterTo(removed) { it.substringAfterLast('/') !in found }
                }
            }
            val counts = kinds.associateWith { kind ->
                val uri = if (kind == MediaType.PHOTO) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
                    com.domenota.medialoader.core.logging.LibraryWork.MEDIASTORE_QUERY)
                val cursor = context.contentResolver.query(uri, arrayOf("COUNT(_id)"), null, null, null)
                    ?: return@withContext miss("QUERY_UNAVAILABLE")
                cursor.use {
                    check(it.columnCount == 1 && it.moveToFirst() && !it.isNull(0) && it.getType(0) == Cursor.FIELD_TYPE_INTEGER)
                    val total = it.getLong(0)
                    check(total >= 0 && !it.moveToNext())
                    total
                }
            }
            coroutineContext.ensureActive()
            if (!fullAccess() || !valid()) return@withContext miss("VALIDATION_CHANGED")
            mergeVisualProviderDelta(previous, changed, removed, counts) ?: miss("COUNTS_OR_IDENTITIES")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { miss("QUERY_ERROR_${e.javaClass.simpleName}") }
    }

    /** Batch the exact typed app locators when no current per-file phone
     * snapshot has arrived yet. Same path/stat identity as capture(), without
     * 1,000 individual provider round-trips. The caller rechecks store stamp,
     * privacy and access before admitting any aliases; all misses fall back. */
    internal suspend fun batchVisualAppAliases(rows:List<DownloadEntity>,blocked:Set<String>, budgetMs:Long=Long.MAX_VALUE):Map<String,Set<String>> =
        withContext(Dispatchers.IO) {
            if(accessLevel(MediaType.PHOTO)!=2||accessLevel(MediaType.VIDEO)!=2)return@withContext emptyMap()
            val targets=rows.filter{it.id !in blocked}.mapNotNull(::visualIdentityTarget)
                .groupBy{it.uri}.values.mapNotNull{same->same.distinct().singleOrNull()}
            val result=mutableMapOf<String,Set<String>>()
            val started=android.os.SystemClock.elapsedRealtime()
            fun budgetExpired()=android.os.SystemClock.elapsedRealtime()-started>=budgetMs
            batches@ for((collection,group) in targets.groupBy{it.collection}) {
                for(batch in group.chunked(128)) {
                    coroutineContext.ensureActive()
                    if(budgetExpired())break@batches
                    if(accessLevel(MediaType.PHOTO)!=2||accessLevel(MediaType.VIDEO)!=2)return@withContext emptyMap()
                    val byId=batch.associateBy{it.id}
                    val providerRows=mutableMapOf<Long,Pair<Long?,String?>?>()
                    try {
                        context.contentResolver.query(Uri.parse(collection),arrayOf("_id","_size","_data"),
                            "_id IN (${batch.joinToString(","){"?"}})",batch.map{it.id.toString()}.toTypedArray(),null)?.use{cursor->
                            val columns=PhoneMediaColumns(cursor)
                            while(cursor.moveToNext()) {
                                coroutineContext.ensureActive()
                                val id=columns.number("_id")?:continue
                                if(id !in byId)continue
                                if(providerRows.containsKey(id))providerRows[id]=null
                                else providerRows[id]=columns.number("_size") to columns.raw("_data")
                            }
                        }
                    }catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch(_:Exception){continue}
                    // Close the provider cursor before issuing raw-path stats.
                    // Bounded parallelism: no thousand-coroutine fan-out or
                    // serial FUSE round trips while holding the cursor.
                    // Four bounded workers per cursor batch, rather than a
                    // barrier and four new coroutines for every four stat calls.
                    // Each address still gets its own current path/stat proof.
                    val workers=providerRows.entries.chunked(((providerRows.size+3)/4).coerceAtLeast(1))
                    val checked=coroutineScope {
                        workers.map { groupRows -> async {
                            buildMap<String,Set<String>> {
                                for((id,fields) in groupRows) {
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    if(budgetExpired())break
                                    val target=byId.getValue(id)
                                    fields?.let { verifiedBatchPathAliases(target,it.first,it.second,blocked) }
                                        ?.let { put(target.uri,it) }
                                }
                            }
                        } }.awaitAll()
                    }
                    checked.forEach(result::putAll)
                }
            }
            if(accessLevel(MediaType.PHOTO)!=2||accessLevel(MediaType.VIDEO)!=2)emptyMap()else result
        }

    /** A collection member can be opened without enumerating the phone library.
     * Only a concrete MediaStore URI with a matching typed ID is queried. */
    internal suspend fun lookupCollectionAddress(value: String): AddressedFile = withContext(Dispatchers.IO) {
        val uri = Uri.parse(value)
        val path = uri.pathSegments
        val type = if (uri.scheme == "content" && uri.authority == "media" && path.size == 4 &&
            path[2] == "media" && path[3].toLongOrNull() != null) when (path[1]) {
            "images" -> MediaType.PHOTO
            "video" -> MediaType.VIDEO
            "audio" -> MediaType.AUDIO
            else -> null
        } else null
        if (type == null || accessLevel(type) == 0)
            return@withContext AddressedFile(null, com.domenota.medialoader.data.storage.SavedFileStatus.INACCESSIBLE)
        val before = accessLevel(type)
        try {
            val projection = mutableListOf("_id", "_display_name", "_size", "date_added", "_data")
            if (type != MediaType.PHOTO) projection += "duration"
            if (type == MediaType.AUDIO) {
                projection += listOf("title", "artist")
                if (Build.VERSION.SDK_INT >= 29) projection += listOf("relative_path", "volume_name")
            } else projection += listOf("bucket_display_name", "bucket_id")
            val parent = uri.buildUpon().path(uri.path!!.substringBeforeLast('/')).build()
            val indexed = context.contentResolver.query(uri, projection.toTypedArray(), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) mapRow(cursor, type, parent).takeIf { it.savedUri == value && !cursor.moveToNext() } else null
            }
            coroutineContext.ensureActive()
            if (accessLevel(type) < before)
                return@withContext AddressedFile(null, com.domenota.medialoader.data.storage.SavedFileStatus.INACCESSIBLE)
            if (indexed == null) {
                val presence = com.domenota.medialoader.data.storage.SavedFilePresence.check(context, value)
                return@withContext AddressedFile(null, if (presence == com.domenota.medialoader.data.storage.SavedFileStatus.MISSING && before == 2)
                    presence else com.domenota.medialoader.data.storage.SavedFileStatus.UNCHECKED)
            }
            val row = if (type == MediaType.AUDIO) AudioEditedTags.read(context, indexed, AudioEditedTags.marked(context)) else indexed
            val status = com.domenota.medialoader.data.storage.SavedFilePresence.check(context, value)
            val keys = com.domenota.medialoader.data.playback.PublicMediaIdentity.capture(context, value)
            if (accessLevel(type) < before) return@withContext AddressedFile(null, com.domenota.medialoader.data.storage.SavedFileStatus.INACCESSIBLE)
            AddressedFile(LibraryMediaRef(row.id, keys + row.id, row, null,
                row.bulkMediaKey ?: row.groupId, row.groupId), status)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: SecurityException) { AddressedFile(null, com.domenota.medialoader.data.storage.SavedFileStatus.INACCESSIBLE) }
        catch (_: Exception) { AddressedFile(null, com.domenota.medialoader.data.storage.SavedFileStatus.UNCHECKED) }
    }

    /** Database version protects against recycled IDs after a MediaStore rebuild. */
    internal suspend fun storeStamp(): PhoneStoreStamp = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val volumes = MediaStore.getExternalVolumeNames(context).sorted()
                if (volumes.isEmpty()) PhoneStoreStamp(null, null) else {
                    val versions = volumes.joinToString("|") {
                        val version = MediaStore.getVersion(context, it)
                        require(!version.isNullOrBlank())
                        "$it:$version"
                    }
                    val generation = try { volumes.joinToString("|") { "$it:${MediaStore.getGeneration(context, it)}" } }
                        catch (_: Exception) { null }
                    PhoneStoreStamp(versions, generation)
                }
            } else if (Build.VERSION.SDK_INT >= 29) PhoneStoreStamp(MediaStore.getVersion(context), null)
            else PhoneStoreStamp(null, null)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { PhoneStoreStamp(null, null) }
    }

    private fun accessLevel(type: MediaType): Int {
        fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val sdk = Build.VERSION.SDK_INT
        val fullPermission = when {
            sdk < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
            type == MediaType.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
            type == MediaType.PHOTO -> Manifest.permission.READ_MEDIA_IMAGES
            else -> Manifest.permission.READ_MEDIA_VIDEO
        }
        return when {
            granted(fullPermission) -> 2
            sdk >= 34 && type != MediaType.AUDIO && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> 1
            else -> 0
        }
    }

    companion object {
        fun permissions(mode: AppMode, sdk: Int = Build.VERSION.SDK_INT): Array<String> = when {
            mode == AppMode.DOWNLOADER -> emptyArray()
            sdk < 33 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            mode == AppMode.MUSIC -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            sdk >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            else -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        }

        internal fun canRead(type: MediaType, sdk: Int, granted: (String) -> Boolean): Boolean {
            if (sdk < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE)
            val permission = when (type) {
                MediaType.PHOTO -> Manifest.permission.READ_MEDIA_IMAGES
                MediaType.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                MediaType.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
            }
            return granted(permission) || (sdk >= 34 && type != MediaType.AUDIO && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        }

        /** Missing metadata has no current item grant to verify. Selected-only visual
         * access must not reveal historical thumbnails of a different selection. */
        internal fun canReadMissingMetadata(type: MediaType, sdk: Int, granted: (String) -> Boolean): Boolean {
            if (sdk < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE)
            return granted(when (type) {
                MediaType.PHOTO -> Manifest.permission.READ_MEDIA_IMAGES
                MediaType.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
                MediaType.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
            })
        }

        internal fun mapRow(cursor: Cursor, type: MediaType, collection: Uri): DownloadEntity =
            mapRow(PhoneMediaColumns(cursor),type,collection)

        private fun mapRow(columns:PhoneMediaColumns,type:MediaType,collection:Uri):DownloadEntity {
            fun string(name:String)=columns.string(name)
            fun number(name:String)=columns.number(name)
            val mediaId = requireNotNull(number("_id"))
            val kind = when (type) { MediaType.PHOTO -> "image"; MediaType.VIDEO -> "video"; MediaType.AUDIO -> "audio" }
            val uri = ContentUris.withAppendedId(collection, mediaId).toString()
            return DownloadEntity(
                id = "phone:$kind:$mediaId",
                providerId = "device",
                originalName = string("_display_name") ?: string("title") ?: "$kind-$mediaId",
                mediaType = type,
                state = DownloadState.COMPLETED,
                savedUri = uri,
                sizeBytes = number("_size")?.takeIf { it >= 0 },
                createdAtEpochMillis = (number("date_added") ?: 0L) * 1000,
                previewUrl = if (type != MediaType.AUDIO) uri else null,
                groupId = if (type != MediaType.AUDIO) string("bucket_display_name") else
                    string("relative_path")?.let { "${string("volume_name").orEmpty()}:$it" }
                        ?: string("_data")?.substringBeforeLast('/', ""),
                bulkMediaKey = if (type != MediaType.AUDIO) number("bucket_id")?.toString() else null,
                sourceAudioArtist = if (type == MediaType.AUDIO) string("artist") else null,
                sourceAudioTitle = if (type == MediaType.AUDIO) string("title") else null,
                durationMs = if (type != MediaType.PHOTO) number("duration")?.takeIf { it >= 0 } else null,
            )
        }
    }
}
