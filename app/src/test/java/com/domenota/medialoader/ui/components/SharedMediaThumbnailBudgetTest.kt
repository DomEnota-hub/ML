package com.domenota.medialoader.ui.components
import android.content.ComponentCallbacks2
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class SharedMediaThumbnailBudgetTest {
    @Suppress("DEPRECATION")
    @Test fun foregroundBackgroundAndPressureResizeActualCacheLimitsWithoutRegrowingInBackground() {
        val mb=1024*1024
        try {
            SharedMediaThumbnailBudget.foreground()
            assertEquals(listOf(12*mb,12*mb,8*mb),SharedMediaThumbnailBudget.limits())
            SharedMediaThumbnailBudget.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(listOf(6*mb,6*mb,4*mb),SharedMediaThumbnailBudget.limits())
            SharedMediaThumbnailBudget.background()
            assertEquals(listOf(3*mb,3*mb,2*mb),SharedMediaThumbnailBudget.limits())
            SharedMediaThumbnailBudget.trim(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertEquals(listOf(3*mb,3*mb,2*mb),SharedMediaThumbnailBudget.limits())
            SharedMediaThumbnailBudget.foreground()
            assertEquals(listOf(12*mb,12*mb,8*mb),SharedMediaThumbnailBudget.limits())
        } finally { SharedMediaThumbnailBudget.foreground() }
    }
    @Test fun viewerPostersAreBoundedAndClosedSessionsRejectLateInsertions() {
        val budget = com.domenota.medialoader.ui.screens.VideoViewerPosterBudget
        val cache = com.domenota.medialoader.ui.screens.VideoViewerPosterCache()
        val key = com.domenota.medialoader.ui.screens.VideoTrimBoundaryPreview.Request("content://media/1", 0L)
        val bitmap = android.graphics.Bitmap.createBitmap(10, 10, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            SharedMediaThumbnailBudget.foreground()
            assertEquals(8 * 1024 * 1024, budget.limitBytes())
            cache.put(key, bitmap)
            assertSame(bitmap, cache.get(key))
            SharedMediaThumbnailBudget.background()
            assertEquals(2 * 1024 * 1024, budget.limitBytes())
            cache.close()
            cache.put(key, bitmap)
            assertNull(cache.get(key))
            assertEquals(0, cache.bytes())
        } finally { cache.close(); bitmap.recycle(); SharedMediaThumbnailBudget.foreground() }
    }
}
