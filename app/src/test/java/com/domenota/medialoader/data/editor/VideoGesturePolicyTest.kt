package com.domenota.medialoader.data.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoGesturePolicyTest {
    @Test fun gallerySeekAreaIsRestoredTo45Percent() {
        assertEquals(.45f, VideoGesturePolicy.inlineGallerySeekFraction(), .0001f)
    }

    @Test fun playbackIntentKeepsGestureOwnershipDuringBuffering() {
        assertEquals(true, VideoGesturePolicy.playbackOwnsGestures(true, true, false))
        assertEquals(false, VideoGesturePolicy.playbackOwnsGestures(false, true, false))
        assertEquals(false, VideoGesturePolicy.playbackOwnsGestures(true, false, false))
        assertEquals(false, VideoGesturePolicy.playbackOwnsGestures(true, true, true))
    }

    @Test fun galleryPagingRequiresPausedUnlockedSynchronizedUnzoomedState() {
        assertEquals(true, VideoGesturePolicy.galleryCanPage(true, false, false, false))
        assertEquals(false, VideoGesturePolicy.galleryCanPage(true, false, false, true))
        assertEquals(false, VideoGesturePolicy.galleryCanPage(true, false, true, false))
        assertEquals(false, VideoGesturePolicy.galleryCanPage(true, true, false, false))
        assertEquals(false, VideoGesturePolicy.galleryCanPage(false, false, false, false))
    }

    @Test
    fun `small or diagonal drags do not activate player gestures`() {
        assertEquals(VideoGestureMode.NONE,
            VideoGesturePolicy.intentionalMode(20f, 15f, 3f, 300f, 24f))
        assertEquals(VideoGestureMode.NONE,
            VideoGesturePolicy.intentionalMode(20f, 30f, 28f, 300f, 24f))
        assertEquals(VideoGestureMode.SEEK,
            VideoGesturePolicy.intentionalMode(20f, 40f, 8f, 300f, 24f))
        assertEquals(VideoGestureMode.VOLUME,
            VideoGesturePolicy.intentionalMode(280f, 5f, -40f, 300f, 24f))
    }

    @Test
    fun `one vertical gesture can traverse the entire range`() {
        assertEquals(1f, VideoGesturePolicy.guardedLevel(0f, -400f, 400f), 0.001f)
        assertEquals(0f, VideoGesturePolicy.guardedLevel(1f, 400f, 400f), 0.001f)
    }
    @Test fun verticalZonesLeaveCentralNeutralStrip() {
        for (width in listOf(300f, 1080f, 1920f)) {
            val left = width * .40f
            val right = width * (1f - .40f)
            assertEquals(VideoGestureMode.BRIGHTNESS, VideoGesturePolicy.mode(width * .30f, 0f, -100f, width))
            assertEquals(VideoGestureMode.VOLUME, VideoGesturePolicy.mode(width * .70f, 0f, -100f, width))
            assertEquals(VideoGestureMode.BRIGHTNESS, VideoGesturePolicy.mode(left - 1f, 0f, -100f, width))
            assertEquals(VideoGestureMode.VOLUME, VideoGesturePolicy.mode(right + 1f, 0f, -100f, width))
            for (x in listOf(left, width * .50f, right)) {
                assertEquals(VideoGestureMode.NONE, VideoGesturePolicy.mode(x, 0f, -100f, width))
            }
            assertEquals(VideoGestureMode.BRIGHTNESS, VideoGesturePolicy.intentionalMode(width * .30f, 5f, -40f, width, 24f))
            assertEquals(VideoGestureMode.VOLUME, VideoGesturePolicy.intentionalMode(width * .70f, 5f, -40f, width, 24f))
            assertEquals(VideoGestureMode.SEEK, VideoGesturePolicy.intentionalMode(width * .30f, 40f, 5f, width, 24f))
            assertEquals(VideoGestureMode.SEEK, VideoGesturePolicy.intentionalMode(width * .70f, -40f, 5f, width, 24f))
        }
    }
    @Test fun seekOnlyStartsInLowerHalfOfFullViewport() {
        assertEquals(VideoGestureMode.NONE, VideoGesturePolicy.intentionalMode(150f, 100f, 0f, 300f, 24f, startY = 199f, height = 400f))
        assertEquals(VideoGestureMode.SEEK, VideoGesturePolicy.intentionalMode(150f, 100f, 0f, 300f, 24f, startY = 200f, height = 400f))
        assertEquals(VideoGestureMode.NONE, VideoGesturePolicy.intentionalMode(960f, 100f, 0f, 1920f, 24f, startY = 539f, height = 1080f))
        assertEquals(VideoGestureMode.SEEK, VideoGesturePolicy.intentionalMode(960f, 100f, 0f, 1920f, 24f, startY = 540f, height = 1080f))
    }
    @Test fun horizontalMovementSeeksFromEitherSide() {
        assertEquals(VideoGestureMode.SEEK,
            VideoGesturePolicy.mode(30f, 100f, 20f, 300f))
        assertEquals(VideoGestureMode.SEEK,
            VideoGesturePolicy.mode(270f, -100f, 20f, 300f))
    }

    @Test fun verticalMovementUsesStartingSide() {
        assertEquals(VideoGestureMode.BRIGHTNESS,
            VideoGesturePolicy.mode(30f, 10f, -100f, 300f))
        assertEquals(VideoGestureMode.VOLUME,
            VideoGesturePolicy.mode(270f, 10f, -100f, 300f))
        assertEquals(VideoGestureMode.NONE,
            VideoGesturePolicy.mode(150f, 10f, -100f, 300f))
    }

    @Test fun verticalLevelIsClampedAndUpIncreasesIt() {
        assertEquals(0.75f, VideoGesturePolicy.level(0.5f, -100f, 400f), 0.001f)
        assertEquals(0f, VideoGesturePolicy.level(0.5f, 400f, 400f), 0.001f)
        assertEquals(1f, VideoGesturePolicy.level(0.5f, -400f, 400f), 0.001f)
    }
    @Test fun upperSwipeAndLowerSeekAreSeparateInBothOrientations() {
        for (height in listOf(400f, 1080f, 1920f)) {
            assertEquals(GalleryHorizontalMode.SWITCH_VIDEO, VideoGesturePolicy.galleryHorizontalMode(height * .54f, height, true))
            assertEquals(GalleryHorizontalMode.SEEK, VideoGesturePolicy.galleryHorizontalMode(height * .55f, height, true))
            assertEquals(GalleryHorizontalMode.NONE, VideoGesturePolicy.galleryHorizontalMode(height * .1f, height, false))
            assertEquals(GalleryHorizontalMode.SEEK, VideoGesturePolicy.galleryHorizontalMode(height * .9f, height, false))
        }
        assertEquals(GalleryHorizontalMode.NONE, VideoGesturePolicy.galleryHorizontalMode(-1f, 100f, true))
        assertEquals(GalleryHorizontalMode.NONE, VideoGesturePolicy.galleryHorizontalMode(0f, 0f, true))
    }
    @Test fun upperSwipeRequiresIntentionalHorizontalMotion() {
        assertEquals(1, VideoGesturePolicy.gallerySwipeDirection(-80f, 400f, 24f))
        assertEquals(-1, VideoGesturePolicy.gallerySwipeDirection(80f, 400f, 24f))
        assertEquals(null, VideoGesturePolicy.gallerySwipeDirection(47f, 400f, 24f))
        assertEquals(null, VideoGesturePolicy.gallerySwipeDirection(80f, 400f, 24f, 75f))
        assertEquals(null, VideoGesturePolicy.gallerySwipeDirection(Float.NaN, 400f, 24f))
    }
}
