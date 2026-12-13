package com.domenota.medialoader.data.library

import android.app.ActivityManager
import android.content.Context

/** Back off between files, without reducing recognition quality or dropping checkpoints. */
internal object GalleryOcrResourcePolicy {
    fun shouldWait(lowMemory: Boolean, availableBytes: Long, thresholdBytes: Long,
        usedHeap: Long, maxHeap: Long): Boolean = lowMemory ||
        (thresholdBytes > 0 && availableBytes >= 0 && availableBytes <= thresholdBytes) ||
        (maxHeap > 0 && usedHeap.toDouble() / maxHeap >= .8)

    fun interFileDelayMs(viewing: Boolean, scrolling: Boolean): Long = when {
        viewing -> 750L
        scrolling -> 250L
        else -> 0L
    }

    /** Called on IO; system-wide pressure is not proof of an OCR leak. */
    fun memoryPressure(context: Context): Boolean {
        val info = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.let { manager ->
                ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            }
        }.getOrNull()
        val heap = Runtime.getRuntime()
        return shouldWait(info?.lowMemory == true, info?.availMem ?: -1L, info?.threshold ?: 0L,
            heap.totalMemory() - heap.freeMemory(), heap.maxMemory())
    }
}
