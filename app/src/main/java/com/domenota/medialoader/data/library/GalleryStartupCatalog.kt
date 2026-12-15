package com.domenota.medialoader.data.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A rebuildable, app-private presentation database, not an access certificate.
 * Current privacy/visibility and database identity must be verified by the
 * caller. Ordinary generation changes may leave last-known counts while the
 * canonical gallery refreshes; a visible frame still needs addressed proof.
 * No migration of
 * download history; a broken cache simply falls back to the canonical gallery.
 */
internal data class StartupMedia(
    val id:String, val uri:String, val name:String, val type:MediaType, val size:Long?,
    val date:Long, val folder:String?, val bucket:String?, val favorite:Boolean,
    val version:String?, val physical:String?,
) {
    fun row() = DownloadEntity(id,"device",name,type,DownloadState.COMPLETED,uri,size,date)
}
internal data class StartupAlbum(val key:String,val name:String,val origin:String,val count:Int,val coverId:String?)
internal data class StartupAlbumView(val album:StartupAlbum,val cover:StartupMedia?)
internal data class StartupGallery(
    val albums:List<StartupAlbumView>, val total:Int, val videos:Int, val favorites:Int,
    val allCover:StartupMedia?, val videoCover:StartupMedia?, val favoriteCover:StartupMedia?,
    val first:List<StartupMedia>, val cameraKey:String?, val cameraFirst:List<StartupMedia>,
)
internal fun galleryThumbnailVersion(row:DownloadEntity, fingerprint:String?, physical:String?):String? =
    (fingerprint ?: physical)?.takeIf { it.isNotBlank() }?.let {
        "gallery-v1:"+PersistentProjectionCache.digest(
            org.json.JSONArray(listOf(row.id,row.savedUri,row.sizeBytes,row.createdAtEpochMillis,it)).toString())
    }

internal class GalleryStartupCatalog(context:Context) {
    private val file = databaseFile(context)

    private fun openWrite():SQLiteDatabase {
        val db=SQLiteDatabase.openOrCreateDatabase(file,null)
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS generations (source TEXT PRIMARY KEY NOT NULL, fence TEXT NOT NULL, total INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS media (source TEXT NOT NULL, id TEXT NOT NULL, pos INTEGER NOT NULL, uri TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, bytes INTEGER, created INTEGER NOT NULL, folder TEXT, bucket TEXT, favorite INTEGER NOT NULL, version TEXT, physical TEXT, PRIMARY KEY(source,id))")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_position ON media(source,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_bucket ON media(source,bucket,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_folder ON media(source,folder,pos)")
            // Cover/count queries should not sort the entire public catalogue.
            // Existing snapshots remain readable before the next maintenance write.
            db.execSQL("CREATE INDEX IF NOT EXISTS media_created ON media(source,created DESC,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_kind_created ON media(source,kind,created DESC,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_favorite_created ON media(source,favorite,created DESC,pos)")
            db.execSQL("CREATE TABLE IF NOT EXISTS albums (source TEXT NOT NULL, album_key TEXT NOT NULL, pos INTEGER NOT NULL, name TEXT NOT NULL, origin TEXT NOT NULL, count INTEGER NOT NULL, cover_id TEXT, PRIMARY KEY(source,album_key))")
            return db
        } catch(e:Exception) { db.close(); throw e }
    }

    /** Only full public generations can replace a committed source. Atomic
     * transaction keeps prior records on interruption. Derived cache is bounded
     * to two sources and the maximum supported row count. Never writes originals.
     */
    suspend fun write(source:LibrarySource,fence:String,rows:List<StartupMedia>,albums:List<StartupAlbum>,
        valid:()->Boolean):Boolean=withContext(Dispatchers.IO) {
        withWriteLock {
            if(fence.isBlank()||rows.size>MAX_ROWS||albums.size>MAX_ALBUMS||!valid())return@withWriteLock false
            try {
                require(rows.mapTo(HashSet()){it.id}.size==rows.size && albums.mapTo(HashSet()){it.key}.size==albums.size)
                require(rows.all{it.id.isNotBlank()&&it.uri.isNotBlank()&&it.type!=MediaType.AUDIO})
                val ids=rows.mapTo(HashSet()){it.id}
                require(albums.all{it.count in 0..rows.size&&(it.coverId==null||it.coverId in ids)})
                openWrite().use { db ->
                    val name=source.name
                    // Reconcile complete generations even if their input stamp
                    // matches; the final canonical merge may have finished later.
                    db.beginTransaction()
                    try {
                        // Reconcile rather than rebuilding the durable database
                        // on every MediaStore notification. Only changed rows or
                        // positions are written, and disappeared IDs are removed.
                        val incoming=rows.withIndex().associateBy{it.value.id}
                        val unchanged=HashSet<String>()
                        val identical=HashSet<String>()
                        var uniformShift:Int?=null
                        var mixedShifts=false
                        val removed=ArrayList<String>()
                        db.rawQuery("SELECT pos,id,uri,name,kind,bytes,created,folder,bucket,favorite,version,physical FROM media WHERE source=?",arrayOf(name)).use { cursor ->
                            while(cursor.moveToNext()){
                                currentCoroutineContext().ensureActive()
                                val old=requireNotNull(cursor.media(1))
                                val next=incoming[old.id]
                                if(next==null)removed.add(old.id)
                                else if(next.value==old) {
                                    val shift=next.index-cursor.getInt(0)
                                    identical.add(old.id)
                                    if(shift==0)unchanged.add(old.id)
                                    if(uniformShift==null)uniformShift=shift
                                    else if(uniformShift!=shift)mixedShifts=true
                                }
                            }
                        }
                        removed.forEach{db.delete("media","source=? AND id=?",arrayOf(name,it))}
                        // An insertion at the head shifts every unchanged row by
                        // the same offset. Update the index positions once, not
                        // the metadata and pixel identity of thousands of rows.
                        val shift=uniformShift
                        if(!mixedShifts&&shift!=null&&shift!=0&&identical.isNotEmpty()){
                            db.execSQL("UPDATE media SET pos=pos+? WHERE source=?",arrayOf(shift,name))
                            unchanged.addAll(identical)
                        }
                        com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-startup-sql-delta",
                            "Gallery startup SQL delta · reused=${unchanged.size} · removed=${removed.size} · writes=${rows.size-unchanged.size} · uniformShift=${if(mixedShifts)null else shift}")
                        for((pos,row) in rows.withIndex()) {
                            if(row.id in unchanged)continue
                            currentCoroutineContext().ensureActive()
                            val values=ContentValues().apply {
                                put("source",name);put("id",row.id);put("pos",pos);put("uri",row.uri)
                                put("name",row.name);put("kind",row.type.name);put("bytes",row.size);put("created",row.date)
                                put("folder",row.folder);put("bucket",row.bucket);put("favorite",if(row.favorite)1 else 0)
                                put("version",row.version);put("physical",row.physical)
                            }
                            check(db.insertWithOnConflict("media",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                        }
                        val wantedAlbums=albums.withIndex().associateBy{it.value.key}
                        val unchangedAlbums=HashSet<String>()
                        val removedAlbums=ArrayList<String>()
                        db.rawQuery("SELECT pos,album_key,name,origin,count,cover_id FROM albums WHERE source=?",arrayOf(name)).use { cursor ->
                            while(cursor.moveToNext()){
                                val old=StartupAlbum(cursor.getString(1),cursor.getString(2),cursor.getString(3),cursor.getInt(4),cursor.getString(5))
                                val next=wantedAlbums[old.key]
                                if(next==null)removedAlbums.add(old.key)
                                else if(next.index==cursor.getInt(0)&&next.value==old)unchangedAlbums.add(old.key)
                            }
                        }
                        removedAlbums.forEach{db.delete("albums","source=? AND album_key=?",arrayOf(name,it))}
                        for((pos,album) in albums.withIndex()) {
                            if(album.key in unchangedAlbums)continue
                            currentCoroutineContext().ensureActive()
                            check(db.insertWithOnConflict("albums",null,ContentValues().apply {
                                put("source",name);put("album_key",album.key);put("pos",pos)
                                put("name",album.name);put("origin",album.origin);put("count",album.count);put("cover_id",album.coverId)
                            },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                        }
                        db.insertWithOnConflict("generations",null,ContentValues().apply{
                            put("source",name);put("fence",fence);put("total",rows.size)
                        },SQLiteDatabase.CONFLICT_REPLACE).also { check(it!=-1L) }
                        if(!valid())return@withWriteLock false
                        currentCoroutineContext().ensureActive()
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    true
                }
            } catch(e:CancellationException){throw e}
            catch(_:android.database.sqlite.SQLiteDatabaseCorruptException){
                SQLiteDatabase.deleteDatabase(file);false
            }
            catch(e:Exception){
                com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-sql-write-error",
                    "Gallery startup SQL write · source=$source · result=${e.javaClass.simpleName}")
                false
            }
        }
    }

    private fun Cursor.media(offset:Int=0):StartupMedia? {
        if(isNull(offset))return null
        return StartupMedia(getString(offset),getString(offset+1),getString(offset+2),
            MediaType.valueOf(getString(offset+3)),if(isNull(offset+4))null else getLong(offset+4),
            getLong(offset+5),getString(offset+6),getString(offset+7),getInt(offset+8)!=0,
            getString(offset+9),getString(offset+10)).also { require(it.type!=MediaType.AUDIO) }
    }

    // Exclusions here are presentation settings, not storage restrictions.
    // Only the aggregate All Files grid is filtered; explicit album, video
    // and favorites views keep their normal canonical semantics.
    private fun allMediaFilter(excluded:Set<String>,prefix:String):Pair<String,Array<String>> {
        val folders=excluded.filter{it.startsWith("folder:")}.map{it.removePrefix("folder:")}.sorted()
        val buckets=excluded.filter{it.startsWith("device:")}.map{it.removePrefix("device:")}.sorted()
        val args=ArrayList<String>()
        val clause=buildString {
            fun exclude(column:String,values:List<String>) {
                if(values.isEmpty())return
                append(" AND (").append(prefix).append(column).append(" IS NULL OR ")
                    .append(prefix).append(column).append(" NOT IN (")
                    .append(values.joinToString(","){"?"}).append("))")
                args.addAll(values)
            }
            exclude("folder",folders);exclude("bucket",buckets)
        }
        return clause to args.toTypedArray()
    }

    /** Small startup read: all album summaries, their cover addresses and two
     * bounded first pages. Never materialize the complete 12k-row database in RAM.
     * Each cover address still needs fresh physical verification before decoding.
     */
    suspend fun read(source:LibrarySource,fence:String,excludedFromMedia:Set<String> = emptySet(),valid:()->Boolean):StartupGallery?=withContext(Dispatchers.IO){
        withReadLock("presentation") {
            fun miss(reason:String):StartupGallery? {
                com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-sql-read:$reason",
                    "Gallery startup SQL read · source=$source · result=$reason")
                return null
            }
            if(!file.isFile)return@withReadLock miss("FILE_MISSING")
            if(fence.isBlank()||!valid())return@withReadLock miss("GUARD_REVOKED")
            try {
                openExistingForQuery(file).use { db ->
                    val name=source.name
                    val total=db.rawQuery("SELECT total FROM generations WHERE source=? AND fence=?",arrayOf(name,fence)).use {
                        if(it.moveToFirst())it.getInt(0) else {
                            val exists=db.rawQuery("SELECT 1 FROM generations WHERE source=?",arrayOf(name)).use { row->row.moveToFirst() }
                            return@withReadLock miss(if(exists)"FENCE_MISMATCH" else "SOURCE_NOT_COMMITTED")
                        }
                    }
                    require(total in 0..MAX_ROWS)
                    val actual=db.rawQuery("SELECT COUNT(*) FROM media WHERE source=?",arrayOf(name)).use{it.moveToFirst();it.getInt(0)}
                    require(actual==total)
                    val columns="m.id,m.uri,m.name,m.kind,m.bytes,m.created,m.folder,m.bucket,m.favorite,m.version,m.physical"
                    val albums=ArrayList<StartupAlbumView>()
                    db.rawQuery("SELECT a.album_key,a.name,a.origin,a.count,a.cover_id,$columns FROM albums a LEFT JOIN media m ON m.source=a.source AND m.id=a.cover_id WHERE a.source=? ORDER BY a.pos",arrayOf(name)).use{
                        while(it.moveToNext()){
                            require(albums.size<MAX_ALBUMS)
                            val album=StartupAlbum(it.getString(0),it.getString(1),it.getString(2),it.getInt(3),it.getString(4))
                            val cover=it.media(5)
                            require(album.count in 0..total&&(album.coverId==null||album.coverId==cover?.id))
                            albums.add(StartupAlbumView(album,cover))
                        }
                    }
                    fun page(where:String,args:Array<String>,limit:Int,order:String="m.pos"):List<StartupMedia> =
                        db.rawQuery("SELECT $columns FROM media m WHERE m.source=? $where ORDER BY $order LIMIT $limit",arrayOf(name,*args)).use {
                            buildList { while(it.moveToNext()) add(requireNotNull(it.media())) }
                        }
                    fun count(where:String,args:Array<String> = emptyArray()):Int=
                        db.rawQuery("SELECT COUNT(*) FROM media m WHERE m.source=? $where",arrayOf(name,*args)).use{it.moveToFirst();it.getInt(0)}
                    val (allClause,allArgs)=allMediaFilter(excludedFromMedia,"m.")
                    val camera=albums.firstOrNull{isCameraAlbum(it.album.key,it.album.name)}?.album?.key
                    val snapshot=StartupGallery(albums,if(allArgs.isEmpty())total else count(allClause,allArgs),count("AND kind='VIDEO'"),count("AND favorite=1"),
                        page(allClause,allArgs,1,"m.created DESC,m.pos").firstOrNull(),
                        page("AND m.kind='VIDEO'",emptyArray(),1,"m.created DESC,m.pos").firstOrNull(),
                        page("AND m.favorite=1",emptyArray(),1,"m.created DESC,m.pos").firstOrNull(),
                        page(allClause,allArgs,PAGE),
                        camera,camera?.let{page("AND m.bucket=?",arrayOf(it.removePrefix("device:")),PAGE)}.orEmpty())
                    if(valid())snapshot else miss("GUARD_REVOKED_AFTER_READ")
                }
            } catch(e:CancellationException){throw e}
            catch(_:android.database.sqlite.SQLiteDatabaseCorruptException){
                miss("CORRUPT") // Exclusive writer/clear owns recovery.
            }
            catch(e:Exception){miss("READ_ERROR_${e.javaClass.simpleName}")}
        }
    }

    /** Read one bounded page under the same committed generation as the album
     * summaries. Arbitrary SQL is never supplied by a caller. */
    suspend fun readPage(source:LibrarySource,fence:String,selection:String,offset:Int,
        excludedFromMedia:Set<String> = emptySet(),valid:()->Boolean):List<StartupMedia>?=withContext(Dispatchers.IO){
        withReadLock("presentation") {
            if(!file.isFile || fence.isBlank() || offset !in 0..MAX_ROWS || !valid())return@withReadLock null
            val (clause,args)=when {
                selection=="all" -> allMediaFilter(excludedFromMedia,"")
                selection=="videos" -> "AND kind='VIDEO'" to emptyArray()
                selection=="favorites" -> "AND favorite=1" to emptyArray()
                selection.startsWith("device:") && selection.length>7 -> "AND bucket=?" to arrayOf(selection.removePrefix("device:"))
                selection.startsWith("folder:") && selection.length>7 -> "AND folder=?" to arrayOf(selection.removePrefix("folder:"))
                else -> return@withReadLock null
            }
            try {
                openExistingForQuery(file).use { db ->
                    val name=source.name
                    val admitted=db.rawQuery("SELECT total FROM generations WHERE source=? AND fence=?",arrayOf(name,fence)).use{
                        it.moveToFirst() && it.getInt(0) in 0..MAX_ROWS
                    }
                    if(!admitted)return@withReadLock null
                    val rows=db.rawQuery("SELECT id,uri,name,kind,bytes,created,folder,bucket,favorite,version,physical FROM media WHERE source=? $clause ORDER BY pos LIMIT $PAGE OFFSET ?",arrayOf(name,*args,offset.toString())).use {
                        buildList { while(it.moveToNext())add(requireNotNull(it.media())) }
                    }
                    rows.takeIf{valid()}
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){null}
        }
    }

    companion object {
        private const val MAX_ROWS=100_000
        private const val MAX_ALBUMS=4096
        private const val PAGE=36
        // Parallel query connections; mutations and revocation stay exclusive.
        // OPEN_READWRITE on an existing file permits SQLite itself to roll back
        // a hot journal after process death. It does not create a missing cache.
        // Admission turnstile prevents a continuous stream of readers starving a writer.
        private val databaseMutex = Mutex()
        private val openMonitor = Any()

        // Serialize connection opening/recovery, not the subsequent queries.
        // Query callers never mutate tables; no CREATE_IF_NECESSARY flag.
        internal fun openExistingForQuery(file:File):SQLiteDatabase = synchronized(openMonitor) {
            SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE)
        }

        /** Start recovery before Compose, without publishing any media or
         * bypassing the later access/privacy/fence proof. */
        internal suspend fun warmExisting(context:Context)=withContext(Dispatchers.IO) {
            withReadLock("warm-open") {
                val target=databaseFile(context)
                if(!target.isFile)return@withReadLock
                val started=android.os.SystemClock.elapsedRealtime()
                try {
                    openExistingForQuery(target).use { db ->
                        db.rawQuery("SELECT name FROM sqlite_master LIMIT 1",null).use{it.moveToFirst()}
                    }
                    com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-db-warm-open",
                        "Gallery SQL warm open · result=READY · ms=${android.os.SystemClock.elapsedRealtime()-started}")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-db-warm-error",
                        "Gallery SQL warm open · result=${e.javaClass.simpleName}")
                }
            }
        }
        private val admission = Mutex()
        private val readersMutex = Mutex()
        private var readers = 0

        internal suspend fun <T> withReadLock(label:String, block:suspend ()->T):T {
            val started=android.os.SystemClock.elapsedRealtime()
            admission.withLock {
                readersMutex.withLock {
                    if(readers==0)databaseMutex.lock()
                    readers++
                }
            }
            val acquired=android.os.SystemClock.elapsedRealtime()
            try { return block() }
            finally {
                withContext(NonCancellable) {
                    readersMutex.withLock {
                        readers--
                        if(readers==0)databaseMutex.unlock()
                    }
                }
                com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-db-read:$label",
                    "Gallery SQL timing · route=$label · waitMs=${acquired-started} · workMs=${android.os.SystemClock.elapsedRealtime()-acquired}")
            }
        }
        internal suspend fun <T> withWriteLock(block:suspend ()->T):T =
            admission.withLock { databaseMutex.withLock { block() } }
        internal fun databaseFile(context: Context) =
            File(context.applicationContext.noBackupFilesDir, "gallery-startup-v1.sqlite")
        internal fun isCameraAlbum(key:String,name:String):Boolean =
            key.startsWith("device:")&&name.trim().lowercase(java.util.Locale.ROOT).replace('ё','е')
                .replace(Regex("[_\\s-]+")," ") in setOf("camera","камера","camera roll")
        suspend fun clear(context:Context)=withContext(Dispatchers.IO){
            withWriteLock {
                val target = databaseFile(context)
                // Database is derived and is never the canonical history DB.
                SQLiteDatabase.deleteDatabase(target)
                check(!target.exists()){"Unable to revoke gallery startup cache"}
            }
        }
    }
}
