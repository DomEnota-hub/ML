package com.domenota.medialoader.ui.components

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressivePreviewTest {
    @Test fun galleryCellUsesPhysicalPixelsWithoutDoubleSizeDecode(){
        assertEquals(320,thumbnailSideForPixels(270,270))
        assertEquals(448,thumbnailSideForPixels(410,270))
        assertEquals(640,thumbnailSideForPixels(Int.MAX_VALUE,120))
    }
    @Test fun gallerySquareUsesShortSideAndBoundsExtremeAspectRatios(){
        val portrait=gallerySquareDecode(1080,2400,320)!!
        assertEquals(320,portrait.side)
        assertEquals(320,portrait.width)
        assertEquals(711,portrait.height)
        assertEquals(195,portrait.top)
        val landscape=gallerySquareDecode(2400,1080,320)!!
        assertEquals(portrait.height,landscape.width)
        assertEquals(320,landscape.height)
        assertEquals(195,landscape.left)
        assertEquals(100,gallerySquareDecode(100,300,320)!!.side)
        val extreme=gallerySquareDecode(50,Int.MAX_VALUE,640)!!
        assertTrue(extreme.height<=4096)
        assertTrue(extreme.side in 1..640)
        assertNull(gallerySquareDecode(0,100,320))
    }
    @Test fun lowResolutionRemainsVisibleUntilDetailedImageIsReady() = runTest {
        val visible = mutableListOf<String>()
        val detail = CompletableDeferred<String>()
        val job = launch { progressivePreview(null, { "small" }, { detail.await() }, visible::add) }
        runCurrent(); assertEquals(listOf("small"), visible)
        advanceTimeBy(121); runCurrent(); assertEquals(listOf("small"), visible)
        detail.complete("sharp"); job.join()
        assertEquals(listOf("small", "sharp"), visible)
    }
    @Test fun leavingTheCellCancelsExpensiveRefinement() = runTest {
        var fullLoads = 0
        val job = launch { progressivePreview(null, { "small" }, { fullLoads++; "sharp" }, {}) }
        runCurrent(); job.cancelAndJoin(); advanceUntilIdle()
        assertEquals(0, fullLoads)
    }
    @Test fun detailedCacheHitAvoidsBothDecodeStages() = runTest {
        val shown = mutableListOf<String>()
        progressivePreview("cached", { error("no quick decode") }, { error("no full decode") }, shown::add)
        assertEquals(listOf("cached"), shown)
    }
}
