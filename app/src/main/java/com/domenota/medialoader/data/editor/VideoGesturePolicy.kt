package com.domenota.medialoader.data.editor

import kotlin.math.abs

internal enum class VideoGestureMode { NONE, SEEK, BRIGHTNESS, VOLUME }

internal enum class GalleryHorizontalMode { NONE, SEEK, SWITCH_VIDEO }

internal object VideoGesturePolicy {
    private const val VERTICAL_EDGE_FRACTION = 0.40f
    fun inlineGallerySeekFraction(): Float = .45f

    fun galleryHorizontalMode(startY: Float, height: Float, navigationReady: Boolean): GalleryHorizontalMode {
        if (!startY.isFinite() || !height.isFinite() || height <= 0f || startY !in 0f..height) return GalleryHorizontalMode.NONE
        if (startY >= height * (1f - inlineGallerySeekFraction())) return GalleryHorizontalMode.SEEK
        return if (navigationReady) GalleryHorizontalMode.SWITCH_VIDEO else GalleryHorizontalMode.NONE
    }

    /** One intentional swipe, committed on release. No switch from a short drag. */
    fun gallerySwipeDirection(delta: Float, width: Float, threshold: Float, vertical: Float = 0f): Int? {
        if (!delta.isFinite() || !width.isFinite() || !threshold.isFinite() || width <= 0f || threshold <= 0f) return null
        if (!vertical.isFinite() || abs(delta) < abs(vertical) * 1.5f || abs(delta) < maxOf(threshold, width * .12f)) return null
        return if (delta < 0f) 1 else -1
    }

    /** Buffering preserves play intent. Pause, idle, end, and failure release paging. */
    fun playbackOwnsGestures(playWhenReady: Boolean, readyOrBuffering: Boolean, failed: Boolean): Boolean =
        playWhenReady && readyOrBuffering && !failed

    fun galleryCanPage(synchronized: Boolean, zoomed: Boolean, locked: Boolean, playbackOwnsGestures: Boolean): Boolean =
        synchronized && !zoomed && !locked && !playbackOwnsGestures

    fun intentionalMode(startX: Float, totalX: Float, totalY: Float, width: Float,
        thresholdPx: Float, startY: Float = 1f, height: Float = 1f): VideoGestureMode {
        val horizontal = abs(totalX)
        val vertical = abs(totalY)
        if (maxOf(horizontal, vertical) < thresholdPx) return VideoGestureMode.NONE
        if (horizontal < vertical * 1.5f && vertical < horizontal * 1.5f)
            return VideoGestureMode.NONE
        return mode(startX, totalX, totalY, width, startY, height)
    }

    fun mode(startX: Float, deltaX: Float, deltaY: Float, width: Float,
        startY: Float = 1f, height: Float = 1f): VideoGestureMode {
        if (width <= 0f) return VideoGestureMode.NONE
        if (abs(deltaX) >= abs(deltaY)) return if (height > 0f && startY >= height * 0.5f)
            VideoGestureMode.SEEK else VideoGestureMode.NONE
        return when {
            startX < width * VERTICAL_EDGE_FRACTION -> VideoGestureMode.BRIGHTNESS
            startX > width * (1f - VERTICAL_EDGE_FRACTION) -> VideoGestureMode.VOLUME
            else -> VideoGestureMode.NONE
        }
    }

    fun level(start: Float, deltaY: Float, height: Float): Float =
        if (height <= 0f) start.coerceIn(0f, 1f)
        else (start - deltaY / height).coerceIn(0f, 1f)

    fun guardedLevel(start: Float, deltaY: Float, height: Float): Float =
        level(start, deltaY, height)
}
