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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A rebuildable, app-private presentation database, not an access certificate.
 * The current privacy/visibility, catalog and exact MediaStore stamp must be
 * verified by the caller before a snapshot can be displayed. No migration of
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
        "${row.id}|${row.sizeBytes}|${row.createdAtEpochMillis}|$it"
    }

internal class GalleryStartupCatalog(context:Context) {
    private val app=context.applicationContext
    private val file=File(app.noBackupFilesDir,"gallery-startup-v1.sqlite")

    private fun openWrite():SQLiteDatabase {
        val db=SQLiteDatabase.openOrCreateDatabase(file,null)
        try {
            db.execSQL("CREATE TABLE IF NOT EXISTS generations (source TEXT PRIMARY KEY NOT NULL, fence TEXT NOT NULL, total INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS media (source TEXT NOT NULL, id TEXT NOT NULL, pos INTEGER NOT NULL, uri TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, bytes INTEGER, created INTEGER NOT NULL, folder TEXT, bucket TEXT, favorite INTEGER NOT NULL, version TEXT, physical TEXT, PRIMARY KEY(source,id))")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_position ON media(source,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_bucket ON media(source,bucket,pos)")
            db.execSQL("CREATE INDEX IF NOT EXISTS media_folder ON media(source,folder,pos)")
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
        mutex.withLock {
            if(fence.isBlank()||rows.size>MAX_ROWS||albums.size>MAX_ROWS||!valid())return@withLock false
            try {
                require(rows.mapTo(HashSet()){it.id}.size==rows.size && albums.mapTo(HashSet()){it.key}.size==albums.size)
                require(rows.all{it.id.isNotBlank()&&it.uri.isNotBlank()&&it.type!=MediaType.AUDIO})
                val ids=rows.mapTo(HashSet()){it.id}
                require(albums.all{it.count in 0..rows.size&&(it.coverId==null||it.coverId in ids)})
                openWrite().use { db ->
                    val name=source.name
                    // A previously committed exact generation needs no rewrite.
                    val same=db.rawQuery("SELECT fence,total FROM generations WHERE source=?",arrayOf(name)).use {
                        it.moveToFirst()&&it.getString(0)==fence&&it.getInt(1)==rows.size
                    }
                    if(same)return@withLock valid()
                    db.beginTransaction()
                    try {
                        db.delete("media","source=?",arrayOf(name))
                        db.delete("albums","source=?",arrayOf(name))
                        for((pos,row) in rows.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            val values=ContentValues().apply {
                                put("source",name);put("id",row.id);put("pos",pos);put("uri",row.uri)
                                put("name",row.name);put("kind",row.type.name);put("bytes",row.size);put("created",row.date)
                                put("folder",row.folder);put("bucket",row.bucket);put("favorite",if(row.favorite)1 else 0)
                                put("version",row.version);put("physical",row.physical)
                            }
                            db.insertOrThrow("media",null,values)
                        }
                        for((pos,album) in albums.withIndex()) {
                            currentCoroutineContext().ensureActive()
                            db.insertOrThrow("albums",null,ContentValues().apply {
                                put("source",name);put("album_key",album.key);put("pos",pos)
                                put("name",album.name);put("origin",album.origin);put("count",album.count);put("cover_id",album.coverId)
                            })
                        }
                        db.insertWithOnConflict("generations",null,ContentValues().apply{
                            put("source",name);put("fence",fence);put("total",rows.size)
                        },SQLiteDatabase.CONFLICT_REPLACE).also { check(it!=-1L) }
                        if(!valid())return@withLock false
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    true
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){false}
        }
    }

    private fun Cursor.media(offset:Int=0):StartupMedia? {
        if(isNull(offset))return null
        return StartupMedia(getString(offset),getString(offset+1),getString(offset+2),
            MediaType.valueOf(getString(offset+3)),if(isNull(offset+4))null else getLong(offset+4),
            getLong(offset+5),getString(offset+6),getString(offset+7),getInt(offset+8)!=0,
            getString(offset+9),getString(offset+10)).also { require(it.type!=MediaType.AUDIO) }
    }

    /** Small startup read: all album summaries, their cover addresses and two
     * bounded first pages. Never materialize the complete 12k-row database in RAM.
     * Each cover address still needs fresh physical verification before decoding.
     */
    suspend fun read(source:LibrarySource,fence:String,valid:()->Boolean):StartupGallery?=withContext(Dispatchers.IO){
        mutex.withLock {
            if(!file.isFile||fence.isBlank()||!valid())return@withLock null
            try {
                SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use { db ->
                    val name=source.name
                    val total=db.rawQuery("SELECT total FROM generations WHERE source=? AND fence=?",arrayOf(name,fence)).use {
                        if(it.moveToFirst())it.getInt(0) else return@withLock null
                    }
                    require(total in 0..MAX_ROWS)
                    val actual=db.rawQuery("SELECT COUNT(*) FROM media WHERE source=?",arrayOf(name)).use{it.moveToFirst();it.getInt(0)}
                    require(actual==total)
                    val columns="m.id,m.uri,m.name,m.kind,m.bytes,m.created,m.folder,m.bucket,m.favorite,m.version,m.physical"
                    val albums=ArrayList<StartupAlbumView>()
                    db.rawQuery("SELECT a.album_key,a.name,a.origin,a.count,a.cover_id,$columns FROM albums a LEFT JOIN media m ON m.source=a.source AND m.id=a.cover_id WHERE a.source=? ORDER BY a.pos",arrayOf(name)).use{
                        while(it.moveToNext()){
                            require(albums.size<MAX_ROWS)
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
                    fun count(where:String):Int=db.rawQuery("SELECT COUNT(*) FROM media WHERE source=? $where",arrayOf(name)).use{it.moveToFirst();it.getInt(0)}
                    val camera=albums.firstOrNull{isCameraAlbum(it.album.key,it.album.name)}?.album?.key
                    val snapshot=StartupGallery(albums,total,count("AND kind='VIDEO'"),count("AND favorite=1"),
                        page("",emptyArray(),1,"m.created DESC,m.pos").firstOrNull(),
                        page("AND m.kind='VIDEO'",emptyArray(),1,"m.created DESC,m.pos").firstOrNull(),
                        page("AND m.favorite=1",emptyArray(),1,"m.created DESC,m.pos").firstOrNull(),
                        page("",emptyArray(),PAGE),
                        camera,camera?.let{page("AND m.bucket=?",arrayOf(it.removePrefix("device:")),PAGE)}.orEmpty())
                    snapshot.takeIf{valid()}
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){null}
        }
    }

    companion object {
        private const val MAX_ROWS=100_000
        private const val PAGE=36
        private val mutex=Mutex()
        internal fun isCameraAlbum(key:String,name:String):Boolean =
            key.startsWith("device:")&&name.trim().lowercase(java.util.Locale.ROOT).replace('ё','е')
                .replace(Regex("[_\\s-]+")," ") in setOf("camera","камера","camera roll")
        suspend fun clear(context:Context)=withContext(Dispatchers.IO){
            mutex.withLock {
                val target=File(context.applicationContext.noBackupFilesDir,"gallery-startup-v1.sqlite")
                // Database is derived and is never the canonical history DB.
                SQLiteDatabase.deleteDatabase(target)
                check(!target.exists()){"Unable to revoke gallery startup cache"}
            }
        }
    }
}
