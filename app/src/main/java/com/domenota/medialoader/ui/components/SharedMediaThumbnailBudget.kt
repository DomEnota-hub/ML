package com.domenota.medialoader.ui.components

import android.content.ComponentCallbacks2
import com.domenota.medialoader.data.preview.RemoteImageLoader
import com.domenota.medialoader.ui.screens.VideoThumbnailMemoryCache

/** Shared decoded-image caches only. Never recycle a bitmap still held by a view,
 * evict original files, change playback or interrupt a transfer. Lower limits also
 * bound in-flight cache insertions after the Activity goes to the background. */
internal object SharedMediaThumbnailBudget {
    @Synchronized fun foreground()=apply(1,true)
    @Synchronized fun background()=apply(4,false)
    @Suppress("DEPRECATION")
    @Synchronized fun trim(level:Int) {
        when {
            level>=ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level==ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> apply(4,false)
            level>=ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> apply(2,false)
        }
    }
    private fun apply(divisor:Int,allowGrowth:Boolean) {
        resizeLocalThumbnailMemory(divisor,allowGrowth)
        RemoteImageLoader.resizeMemory(divisor,allowGrowth)
        VideoThumbnailMemoryCache.resizeMemory(divisor,allowGrowth)
        com.domenota.medialoader.ui.screens.VideoViewerPosterBudget.resize(divisor,allowGrowth)
    }
    internal fun limits():List<Int> = listOf(localThumbnailMemoryLimitBytes(),
        RemoteImageLoader.memoryLimitBytes(),VideoThumbnailMemoryCache.memoryLimitBytes())
}
