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
}
