package com.domenota.medialoader.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlayerUiPolicyTest {
    @Test fun unknownVideoGeometryCannotOverrideConfirmedContentAspect() {
        val p = VideoPlayerUiPolicy
        org.junit.Assert.assertNull(p.validAspectRatio(0, 1080, 1f))
        org.junit.Assert.assertNull(p.validAspectRatio(1920, 0, 1f))
        org.junit.Assert.assertNull(p.validAspectRatio(1920, 1080, Float.NaN))
        org.junit.Assert.assertNull(p.validAspectRatio(1920, 1080, 0f))
        org.junit.Assert.assertEquals(16f / 9f, requireNotNull(p.validAspectRatio(1920, 1080, 1f)), .0001f)
        org.junit.Assert.assertEquals(9f / 16f, requireNotNull(p.validAspectRatio(1080, 1920, 1f)), .0001f)
    }

    @Test fun speedMenuAndCycleIncludeQuarterSpeedWithoutDroppingExistingOptions() {
        val policy = VideoPlayerUiPolicy
        val speeds = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f)
        org.junit.Assert.assertEquals(speeds, policy.playbackSpeeds)
        speeds.forEachIndexed { index, speed ->
            org.junit.Assert.assertEquals(speeds[(index + 1) % speeds.size], policy.nextPlaybackSpeed(speed))
        }
        org.junit.Assert.assertEquals(1f, policy.nextPlaybackSpeed(Float.NaN))
        org.junit.Assert.assertEquals(1f, policy.nextPlaybackSpeed(0f))
        org.junit.Assert.assertEquals(.5f, policy.nextPlaybackSpeed(.3f))
    }

    @Test fun nativeControllerOwnsTheThreeSecondTimeout() {
        assertTrue(VideoPlayerUiPolicy.NATIVE_CONTROLLER_TIMEOUT_MS == 3_000)
    }

    @Test fun playingVideoHidesVisibleControlsAfterTimeout() {
        assertTrue(VideoPlayerUiPolicy.shouldScheduleHide(
            isPlaying = true, chromeVisible = true, controlsLocked = false))
        assertFalse(VideoPlayerUiPolicy.shouldScheduleHide(
            isPlaying = false, chromeVisible = true, controlsLocked = false))
        assertFalse(VideoPlayerUiPolicy.shouldScheduleHide(
            isPlaying = true, chromeVisible = false, controlsLocked = false))
    }

    @Test fun endedVideoMustRestartFromBeginning() {
        assertTrue(VideoPlayerUiPolicy.shouldRestartFromBeginning(playbackEnded = true))
        assertFalse(VideoPlayerUiPolicy.shouldRestartFromBeginning(playbackEnded = false))
    }
    
    @Test fun previousRestartsPastThreeSecondsButOpensPreviousNearBeginning() {
        val policy = VideoPlayerUiPolicy
        assertTrue(policy.previousAction(3001L, true) == VideoPlayerUiPolicy.PreviousAction.RESTART)
        assertTrue(policy.previousAction(150_000L, true) == VideoPlayerUiPolicy.PreviousAction.RESTART)
        assertTrue(policy.previousAction(3000L, true) == VideoPlayerUiPolicy.PreviousAction.OPEN_PREVIOUS)
        assertTrue(policy.previousAction(0L, true) == VideoPlayerUiPolicy.PreviousAction.OPEN_PREVIOUS)
        assertTrue(policy.previousAction(2999L, false) == VideoPlayerUiPolicy.PreviousAction.RESTART)
        assertTrue(policy.previousAction(-1L, true) == VideoPlayerUiPolicy.PreviousAction.RESTART)
    }

    @Test fun adjacentVideoFollowsCurrentAlbumOrderSkippingPhotosWithoutWrapping() {
        val video = com.domenota.medialoader.core.model.MediaType.VIDEO
        val photo = com.domenota.medialoader.core.model.MediaType.PHOTO
        val items = listOf(video, photo, video, video, photo, video)
        val policy = VideoPlayerUiPolicy
        org.junit.Assert.assertEquals(2, policy.adjacentVideoIndex(items, 0, 1))
        org.junit.Assert.assertEquals(0, policy.adjacentVideoIndex(items, 2, -1))
        org.junit.Assert.assertEquals(3, policy.adjacentVideoIndex(items, 2, 1))
        org.junit.Assert.assertEquals(5, policy.adjacentVideoIndex(items, 3, 1))
        org.junit.Assert.assertNull(policy.adjacentVideoIndex(items, 0, -1))
        org.junit.Assert.assertNull(policy.adjacentVideoIndex(items, 5, 1))
        org.junit.Assert.assertNull(policy.adjacentVideoIndex(items, 99, -1))
        org.junit.Assert.assertNull(policy.adjacentVideoIndex(items, 0, 0))
    }

    @Test fun confirmedVideoDurationNeverFallsBackToZeroDuringBufferingOrUnknownTimeline() {
        val continuity = VideoDurationContinuity()
        org.junit.Assert.assertEquals(0L, continuity.accept(androidx.media3.common.C.TIME_UNSET))
        org.junit.Assert.assertEquals(147_000L, continuity.accept(147_000L))
        org.junit.Assert.assertEquals(147_000L, continuity.accept(androidx.media3.common.C.TIME_UNSET))
        org.junit.Assert.assertEquals(147_000L, continuity.accept(0L))
        org.junit.Assert.assertEquals(147_000L, continuity.accept(-1L))
        org.junit.Assert.assertEquals(148_000L, continuity.accept(148_000L))
        org.junit.Assert.assertEquals(0L, VideoDurationContinuity().accept(0L))
    }


    @Test fun galleryChromeTimerDoesNotHideControlsDuringInteractionOrError() {
        val p = VideoPlayerUiPolicy
        assertTrue(p.shouldAutoHideGalleryChrome(true,true,false,false,false))
        assertFalse(p.shouldAutoHideGalleryChrome(false,true,false,false,false))
        assertFalse(p.shouldAutoHideGalleryChrome(true,false,false,false,false))
        assertFalse(p.shouldAutoHideGalleryChrome(true,true,true,false,false))
        assertFalse(p.shouldAutoHideGalleryChrome(true,true,false,true,false))
        assertFalse(p.shouldAutoHideGalleryChrome(true,true,false,false,true))
    }
}
