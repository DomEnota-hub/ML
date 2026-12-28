package com.domenota.medialoader.ui.screens

internal object VideoPlayerUiPolicy {
    fun shouldAutoHideGalleryChrome(playing:Boolean, visible:Boolean, locked:Boolean,
        interactionActive:Boolean, failed:Boolean):Boolean =
        playing && visible && !locked && !interactionActive && !failed

    const val CONTROLS_TIMEOUT_MS = 3_000L
    const val NATIVE_CONTROLLER_TIMEOUT_MS = 3_000

    fun validAspectRatio(width: Int, height: Int, pixelRatio: Float): Float? {
        if (width <= 0 || height <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0f) return null
        return (width * pixelRatio / height).takeIf { it.isFinite() && it > 0f }
    }

    val playbackSpeeds = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f)

    fun nextPlaybackSpeed(current: Float): Float = if (!current.isFinite() || current <= 0f) 1f
        else playbackSpeeds.firstOrNull { it > current } ?: playbackSpeeds.first()

    fun shouldScheduleHide(
        isPlaying: Boolean,
        chromeVisible: Boolean,
        controlsLocked: Boolean,
    ): Boolean = isPlaying && chromeVisible && !controlsLocked

    /** Double taps are independent of play/pause and horizontal pager ownership. */
    fun doubleTapSeekDelta(x: Float, width: Int): Long? = when {
        width <= 0 || !x.isFinite() || x !in 0f..width.toFloat() -> null
        x < width * .42f -> -10_000L
        x > width * .58f -> 10_000L
        else -> null
    }

    fun doubleTapSeekTarget(positionMs: Long, durationMs: Long, deltaMs: Long): Long? {
        if (durationMs <= 0L || durationMs >= Long.MAX_VALUE / 2L) return null
        val position = positionMs.coerceIn(0L, durationMs)
        return (position + deltaMs.coerceIn(-10_000L, 10_000L)).coerceIn(0L, durationMs)
    }

    fun shouldRestartFromBeginning(playbackEnded: Boolean): Boolean = playbackEnded

    /** The second Previous tap after a restart sees a position within the first 3 seconds. */
    const val PREVIOUS_VIDEO_THRESHOLD_MS = 3_000L

    enum class PreviousAction { RESTART, OPEN_PREVIOUS }

    fun previousAction(positionMs: Long, hasPreviousVideo: Boolean): PreviousAction =
        if (hasPreviousVideo && positionMs in 0L..PREVIOUS_VIDEO_THRESHOLD_MS)
            PreviousAction.OPEN_PREVIOUS
        else PreviousAction.RESTART

    /** Navigate in the viewer's existing sorted order; skip photos, never wrap at album ends. */
    fun adjacentVideoIndex(mediaTypes: List<com.domenota.medialoader.core.model.MediaType>,
        currentIndex: Int, direction: Int): Int? {
        if (currentIndex !in mediaTypes.indices || direction !in listOf(-1, 1)) return null
        var index = currentIndex + direction
        while (index in mediaTypes.indices) {
            if (mediaTypes[index] == com.domenota.medialoader.core.model.MediaType.VIDEO) return index
            index += direction
        }
        return null
    }
}

/** Media3 may report TIME_UNSET during a legal BUFFERING/timeline transition.
 * Never replace a confirmed current-source duration with 00:00. Instances
 * belong to one exact video URI and must not leak metadata to another file. */
internal class VideoDurationContinuity {
    var confirmedMs: Long = 0L
        private set

    fun accept(reportedMs: Long): Long {
        if (reportedMs > 0L && reportedMs < Long.MAX_VALUE / 2L) {
            confirmedMs = reportedMs
        }
        return confirmedMs
    }
}
