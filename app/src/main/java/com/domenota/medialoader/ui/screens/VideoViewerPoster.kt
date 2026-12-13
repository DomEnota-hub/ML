package com.domenota.medialoader.ui.screens

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.domenota.medialoader.data.playback.VideoWatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The pager poster and initial seek must describe the same saved playback position. */
internal data class VideoViewerPosterState(val positionMs: Long, val bitmap: Bitmap?)

/** No shared URI->pixel map across viewer sessions. A trim also caps later inserts. */
internal object VideoViewerPosterBudget {
    private const val BASE = 8 * 1024 * 1024
    private val caches = java.util.WeakHashMap<VideoViewerPosterCache, Unit>()
    private var limit = BASE
    @Synchronized fun register(cache: VideoViewerPosterCache) { caches[cache] = Unit; cache.resize(limit) }
    @Synchronized fun unregister(cache: VideoViewerPosterCache) { caches.remove(cache) }
    @Synchronized fun resize(divisor: Int, allowGrowth: Boolean) {
        val target = BASE / divisor
        limit = if (allowGrowth) target else minOf(target, limit)
        caches.keys.toList().forEach { it.resize(limit) }
    }
    @Synchronized fun limitBytes(): Int = limit
    @Synchronized fun usedBytes(): Long = caches.keys.sumOf { it.bytes().toLong() }
}
internal class VideoViewerPosterCache : AutoCloseable {
    private val entries = object : LruCache<VideoTrimBoundaryPreview.Request, Bitmap>(VideoViewerPosterBudget.limitBytes()) {
        override fun sizeOf(key: VideoTrimBoundaryPreview.Request, value: Bitmap) = value.allocationByteCount
    }
    private var closed = false
    init { VideoViewerPosterBudget.register(this) }
    @Synchronized fun get(key: VideoTrimBoundaryPreview.Request): Bitmap? = if (closed) null else entries.get(key)
    @Synchronized fun put(key: VideoTrimBoundaryPreview.Request, bitmap: Bitmap) { if (!closed) entries.put(key, bitmap) }
    @Synchronized fun resize(bytes: Int) { if (!closed) entries.resize(bytes) }
    @Synchronized fun bytes(): Int = entries.size()
    override fun close() {
        synchronized(this) { closed = true; entries.evictAll() }
        VideoViewerPosterBudget.unregister(this)
    }
}
private val viewerPosterDecode = Mutex()

private suspend fun loadViewerPoster(context: Context, cache: VideoViewerPosterCache,
    request: VideoTrimBoundaryPreview.Request): Bitmap? = withContext(Dispatchers.IO) {
    viewerPosterDecode.withLock {
        cache.get(request) ?: VideoTrimBoundaryPreview.decodeViewerPoster(context, request)?.also {
            // No late cache insertion after authorization/route cancellation.
            currentCoroutineContext().ensureActive()
            cache.put(request, it)
        }
    }
}

internal suspend fun prefetchVideoViewerPoster(context: Context, itemId: String, uri: Uri, cache: VideoViewerPosterCache) {
    val position = withContext(Dispatchers.IO) {
        VideoWatchProgress.resumePosition(context.getSharedPreferences("video_playback_positions", Context.MODE_PRIVATE), itemId)
    }
    loadViewerPoster(context, cache, VideoTrimBoundaryPreview.Request(uri.toString(), position))
}

@Composable
internal fun rememberVideoViewerPoster(itemId: String, uri: Uri, observeResume: Boolean = true,
    cache: VideoViewerPosterCache? = null, asyncResume: Boolean = false, positionOverride: Long? = null,
    allowDecode: Boolean = true): VideoViewerPosterState {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("video_playback_positions", Context.MODE_PRIVATE) }
    val ownCache = if (cache != null) cache else {
        val own = remember { VideoViewerPosterCache() }
        DisposableEffect(own) { onDispose { own.close() } }
        own
    }
    var positionMs by remember(prefs, itemId, uri, positionOverride, asyncResume) {
        mutableStateOf(positionOverride ?: if (asyncResume) null else VideoWatchProgress.resumePosition(prefs, itemId))
    }
    var resumeRevision by remember(prefs, itemId, uri) { mutableIntStateOf(0) }
    if (observeResume) DisposableEffect(prefs, itemId, uri) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == null || (!changedKey.startsWith("watched_") &&
                !changedKey.startsWith("duration_") && !changedKey.startsWith("updated_"))) resumeRevision++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LaunchedEffect(prefs, itemId, uri, positionOverride, resumeRevision) {
        if (positionOverride == null && (asyncResume || observeResume)) positionMs = withContext(Dispatchers.IO) {
            VideoWatchProgress.resumePosition(prefs, itemId)
        }
    }
    val request = remember(uri, positionMs) { positionMs?.let { VideoTrimBoundaryPreview.Request(uri.toString(), it) } }
    var bitmap by remember(request, ownCache) { mutableStateOf(request?.let(ownCache::get)) }
    LaunchedEffect(context, request, ownCache, allowDecode) {
        if(request!=null&&bitmap==null){
            bitmap=ownCache.get(request)
            if(bitmap==null&&allowDecode)bitmap=loadViewerPoster(context,ownCache,request)
        }
    }
    return VideoViewerPosterState(positionMs ?: 0L, bitmap)
}

@Composable
internal fun VideoViewerPoster(poster: VideoViewerPosterState, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black)) {
        poster.bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit)
        }
    }
}
