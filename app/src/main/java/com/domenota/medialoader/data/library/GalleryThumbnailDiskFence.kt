package com.domenota.medialoader.data.library

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** Separate no-backup, bounded gallery tiers. A privacy revoke invalidates
 * memory keys immediately and excludes every already running disk writer. */
internal object GalleryThumbnailDiskFence {
    val lock=Any()
    private val epoch=AtomicLong()
    fun generation(token:String?):Long?=epoch.get().takeIf{token?.startsWith("gallery-v1:")==true}
    fun current(value:Long?):Boolean=value==null||epoch.get()==value
    fun directory(context:Context,quick:Boolean):File=File(context.noBackupFilesDir,
        if(quick)"gallery-quick-thumbnails-v1" else "gallery-detail-thumbnails-v1")
    fun clear(context:Context)=synchronized(lock){
        epoch.incrementAndGet()
        check(directory(context,true).deleteRecursively()){"Unable to revoke quick gallery thumbnails"}
        check(directory(context,false).deleteRecursively()){"Unable to revoke detailed gallery thumbnails"}
    }
}
