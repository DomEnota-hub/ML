package com.domenota.medialoader.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.playback.VideoWatchProgress
import com.domenota.medialoader.ui.screens.gallery.GalleryViewerState

@androidx.annotation.OptIn(UnstableApi::class)
internal fun createLocalVideoPlayback(context: Context, uri: Uri, position: Long, autoplay: Boolean): ExoPlayer =
    ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA).build(), true)
        .setHandleAudioBecomingNoisy(true).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            if (position > 0) seekTo(position)
            playWhenReady = autoplay
            prepare()
        }

/** A single exact admitted selection owns the engine, NOT a tentative pager page.
 * A renderer may detach/rebind without disposing the decoder or resetting playback.
 * An actual source/permission change removes this owner; never retain an old engine
 * as a fallback for an unresolved row. All player calls stay on its application looper. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class GalleryVideoPlaybackOwner(
    val identity: GalleryViewerState.Selection,
    val player: ExoPlayer,
    private val prefs: SharedPreferences,
    val initialPosition: Long,
) {
    val session = Integer.toHexString(System.identityHashCode(player))
    val duration = VideoDurationContinuity()
    var active = true
        private set
    var firstFrameRendered by mutableStateOf(false)
        private set
    fun markFirstFrame() { firstFrameRendered = true }
    fun savePosition() {
        if (!active) return
        val durationMs = duration.accept(player.duration)
        val position = player.currentPosition.coerceAtLeast(0L)
        VideoWatchProgress.recordQueued(prefs, identity.id, position, durationMs)
        if (player.playbackState == Player.STATE_ENDED || (durationMs > 0 && position >= durationMs - 1_500L))
            VideoWatchProgress.saveResumeQueued(prefs, identity.id, null)
        else if (position > 1_000L) VideoWatchProgress.saveResumeQueued(prefs, identity.id, position)
    }
    fun close() {
        if (!active) return
        savePosition()
        AppLog.i("VideoPlayer", "PLAYER_RELEASE session=$session positionMs=${player.currentPosition} state=${player.playbackState}")
        active = false
        val started = SystemClock.elapsedRealtime()
        var success = false
        try { player.release(); success = true }
        finally { com.domenota.medialoader.core.logging.MediaResourceCounters.playerClosed(); AppLog.i("VideoPlayer", "PLAYER_RELEASE_FINISHED session=$session success=$success durationMs=${SystemClock.elapsedRealtime()-started}") }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberGalleryVideoPlaybackOwner(identity: GalleryViewerState.Selection,
    selectionSession: String?, startAtBeginning: Boolean, autoplay: Boolean,
    retry: Int, retryPosition: Long?, onOwnershipChanged: (GalleryViewerState.Selection, Boolean) -> Unit): GalleryVideoPlaybackOwner? {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember(context) { context.getSharedPreferences("video_playback_positions", Context.MODE_PRIVATE) }
    val notify by rememberUpdatedState(onOwnershipChanged)
    // Freeze the entry intent for this selection. Routine queue changes must not
    // recompute it; a new generation only follows an explicit retry or source change.
    val positionOverride = remember(context, identity, retry) { retryPosition ?: 0L.takeIf { startAtBeginning } }
    val playOnEntry = remember(context, identity, retry) { autoplay && retry == 0 }
    var position by remember(context, identity, retry) { mutableStateOf(positionOverride) }
    var owner by remember(context, lifecycle, identity, retry) { mutableStateOf<GalleryVideoPlaybackOwner?>(null) }
    LaunchedEffect(context, identity, retry) {
        if (positionOverride == null) position = withContext(Dispatchers.IO) { VideoWatchProgress.resumePosition(prefs, identity.id) }
    }
    DisposableEffect(context, lifecycle, identity, retry, position) {
        val entry = position
        if (entry == null) return@DisposableEffect onDispose { }
        val created = GalleryVideoPlaybackOwner(identity,
            createLocalVideoPlayback(context, Uri.parse(requireNotNull(identity.uri)), entry, playOnEntry), prefs, entry)
        com.domenota.medialoader.core.logging.MediaResourceCounters.playerOpened()
        owner = created
        AppLog.i("VideoPlayer", "PLAYER_CREATED session=${created.session} source=local" +
            (selectionSession?.let { " selection=$it" } ?: ""))
        fun publish() = notify(identity, com.domenota.medialoader.data.editor.VideoGesturePolicy.playbackOwnsGestures(
            created.player.playWhenReady, created.player.playbackState == Player.STATE_READY || created.player.playbackState == Player.STATE_BUFFERING,
            created.player.playerError != null))
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { created.markFirstFrame() }
            override fun onEvents(player: Player, events: Player.Events) { created.duration.accept(player.duration); publish() }
            override fun onPlaybackStateChanged(state: Int) {
                val duration = created.duration.accept(created.player.duration)
                if (state == Player.STATE_ENDED) {
                    VideoWatchProgress.recordQueued(prefs, identity.id, duration, duration)
                    VideoWatchProgress.saveResumeQueued(prefs, identity.id, null)
                } else if (state == Player.STATE_READY)
                    VideoWatchProgress.recordQueued(prefs, identity.id, created.player.currentPosition, duration)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                created.savePosition(); created.player.pause()
            }
        }
        created.player.addListener(listener)
        lifecycle.addObserver(observer)
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) created.player.pause()
        publish()
        onDispose {
            lifecycle.removeObserver(observer)
            created.player.removeListener(listener)
            notify(identity, false)
            created.close()
        }
    }
    return owner
}
