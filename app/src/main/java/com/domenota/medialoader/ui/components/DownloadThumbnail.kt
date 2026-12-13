package com.domenota.medialoader.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import com.domenota.medialoader.data.preferences.VideoPreferences
import com.domenota.medialoader.data.preferences.VideoThumbnailMode
import com.domenota.medialoader.data.preview.RemoteImageLoader
import com.domenota.medialoader.data.preview.preferredVideoThumbnail
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.storage.AudioThumbnailInvalidation
import com.domenota.medialoader.ui.model.MediaKind
import java.io.File
import java.io.FileOutputStream
import android.util.LruCache
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import kotlin.math.max
import kotlin.math.roundToInt

private const val THUMBNAIL_MEMORY_BYTES=12*1024*1024
private const val QUICK_MEMORY_BYTES=3*1024*1024
private val thumbnailMemory = object : LruCache<String, Bitmap>(THUMBNAIL_MEMORY_BYTES-QUICK_MEMORY_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}
private val quickThumbnailMemory = object : LruCache<String, Bitmap>(QUICK_MEMORY_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
}
internal fun resizeLocalThumbnailMemory(divisor:Int,allowGrowth:Boolean) {
    val target=THUMBNAIL_MEMORY_BYTES/divisor
    val quickTarget=QUICK_MEMORY_BYTES/divisor
    val detailTarget=target-quickTarget
    thumbnailMemory.resize(if(allowGrowth)detailTarget else minOf(detailTarget,thumbnailMemory.maxSize()))
    quickThumbnailMemory.resize(if(allowGrowth)quickTarget else minOf(quickTarget,quickThumbnailMemory.maxSize()))
}
internal fun localThumbnailMemoryLimitBytes():Int=thumbnailMemory.maxSize()+quickThumbnailMemory.maxSize()
internal fun localThumbnailMemoryUsedBytes():Int=thumbnailMemory.size()+quickThumbnailMemory.size()
private val thumbnailGate = Semaphore(2)
private val quickThumbnailGate = Semaphore(4)
// Only one speculative refinement may compete with the live grid decoder.
private val startupDetailGate = Semaphore(1)
private const val GALLERY_QUICK_SIDE = 96
private val sourceThumbnailGate = Semaphore(2)
// Fixed stripes bound synchronization state across arbitrarily large libraries.
private val thumbnailLocks = Array(64) { Mutex() }
private val quickThumbnailLocks = Array(64) { Mutex() }
private fun quickTier(side:Int,identity:String?) =
    side==GALLERY_QUICK_SIDE && identity?.startsWith("gallery-v1:")==true
private val audioThumbnailFailures = LocalThumbnailFailures(now = android.os.SystemClock::elapsedRealtime)
private val lastThumbnailPrune = java.util.concurrent.atomic.AtomicLong(0L)
private val lastQuickThumbnailPrune = java.util.concurrent.atomic.AtomicLong(0L)
private val lastGalleryDetailPrune = java.util.concurrent.atomic.AtomicLong(0L)
private fun memoryKey(uri: String, kind: MediaKind, side: Int = MAX_THUMBNAIL_SIDE, identityToken: String? = null,
    gallerySquare: Boolean = false, galleryEpoch:Long?=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.generation(identityToken)): String =
    "${if (gallerySquare) "square-v4|" else ""}$side|$kind|$uri|${if (kind == MediaKind.AUDIO) AudioThumbnailInvalidation.revision(uri) else 0L}" +
        (identityToken?.let { "|identity:$it" } ?: "") + (galleryEpoch?.let{"|galleryEpoch:$it"}?:"")

internal suspend fun prepareDownloadThumbnail(context: Context, uri: String, kind: MediaKind, previewUrl: String? = null,
    side: Int = MAX_THUMBNAIL_SIDE, identityToken: String? = null, publishFallback: (Bitmap) -> Unit = {}): Bitmap? =
    if (kind == MediaKind.VIDEO) withContext(Dispatchers.IO) {
        preferredVideoThumbnail(VideoPreferences(context).thumbnailMode, previewUrl,
            loadSource = { sourceThumbnailGate.withPermit { RemoteImageLoader.fetch(context, it, maxDimension = side) } },
            loadFrame = { prepareFrameThumbnail(context, uri, kind, side, identityToken) },
            loadCachedSource = { RemoteImageLoader.cached(context, it, maxDimension = side) },
            publishFallback = publishFallback)
    } else prepareFrameThumbnail(context, uri, kind, side, identityToken)

private suspend fun prepareFrameThumbnail(context: Context, uri: String, kind: MediaKind, side: Int, identityToken: String? = null,
    gallerySquare: Boolean = false, quick: Boolean = false): Bitmap? {
    val galleryEpoch=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.generation(identityToken)
    val key = memoryKey(uri, kind, side, identityToken, gallerySquare,galleryEpoch)
    val fast=quickTier(side,identityToken)
    val memory=if(fast)quickThumbnailMemory else thumbnailMemory
    val locks=if(fast)quickThumbnailLocks else thumbnailLocks
    val started=android.os.SystemClock.elapsedRealtime()
    memory.get(key)?.takeIf{com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch)}?.let {
        if(fast)AppLog.verboseSampled("Thumbnail","gallery-quick-memory","Gallery quick thumbnail cache · result=MEMORY_HIT")
        return it
    }
    return withContext(Dispatchers.IO) {
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            if(!com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch))return@withLock null
            memory.get(key) ?: if (kind == MediaKind.AUDIO && audioThumbnailFailures.suppressed(key)) null
            else (if (quick||fast) quickThumbnailGate else thumbnailGate).withPermit {
                val waitMs=android.os.SystemClock.elapsedRealtime()-started
                loadCachedOrCreateThumbnail(context, uri, kind, side, identityToken, gallerySquare,galleryEpoch)
                    ?.takeIf{com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch)}.also { bitmap ->
                    if(fast)AppLog.verboseSampled("Thumbnail","gallery-quick-timing",
                        "Gallery quick thumbnail · result=${if(bitmap!=null)"READY" else "MISSING"} · waitMs=$waitMs · workMs=${android.os.SystemClock.elapsedRealtime()-started-waitMs}")
                    if (bitmap != null) {
                        memory.put(key, bitmap)
                        if (kind == MediaKind.AUDIO) audioThumbnailFailures.succeeded(key)
                    } else if (kind == MediaKind.AUDIO) audioThumbnailFailures.failed(key)
                }
            }
        }
    }
}

/**
 * Audio/photos prefer local thumbnails. Videos follow the source-cover/frame preference;
 * source covers use the persistent image cache, with a local frame shown during network I/O.
 */
@Composable
fun DownloadThumbnail(
    savedUri: String?,
    previewUrl: String?,
    kind: MediaKind,
    modifier: Modifier = Modifier,
    progressive: Boolean = false,
    galleryVersion: String? = null,
    galleryPriority: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
) {
    val context = LocalContext.current
    val thumbnailMode = if(kind==MediaKind.VIDEO) {
        val settings = remember(context) { VideoPreferences(context) }
        var mode by remember(settings) { mutableStateOf(settings.thumbnailMode) }
        DisposableEffect(context) {
            val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == VideoPreferences.THUMBNAIL_KEY || key == null) mode = settings.thumbnailMode
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        mode
    } else null
    var requestedSide by remember { mutableStateOf(MAX_THUMBNAIL_SIDE) }
    val sourceFirst = kind == MediaKind.VIDEO && thumbnailMode == VideoThumbnailMode.SOURCE
    val gallerySquare = progressive && kind == MediaKind.IMAGE && Build.VERSION.SDK_INT >= 28
    val revision = if (kind == MediaKind.AUDIO && savedUri != null) {
        val revisions by AudioThumbnailInvalidation.revisions.collectAsState()
        revisions[savedUri] ?: 0L
    } else 0L
    val galleryEpoch=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.generation(galleryVersion)
    val galleryProgressive=progressive&&savedUri!=null&&kind!=MediaKind.AUDIO&&galleryVersion!=null
    fun current()=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch)
    var local by remember(savedUri, kind, revision, sourceFirst, previewUrl, galleryVersion, gallerySquare, galleryEpoch,
        requestedSide.takeIf { galleryVersion == null }) {
        mutableStateOf(
            (if (sourceFirst) previewUrl?.let { RemoteImageLoader.cachedMemory(it, requestedSide) } else null)
                ?: savedUri?.let { thumbnailMemory.get(memoryKey(it, kind, requestedSide, galleryVersion, gallerySquare)) }
        )
    }
    var quickBitmap by remember(savedUri,kind,revision,galleryVersion,gallerySquare,galleryEpoch) {
        mutableStateOf(if(galleryProgressive) quickThumbnailMemory.get(
            memoryKey(requireNotNull(savedUri),kind,GALLERY_QUICK_SIDE,galleryVersion,gallerySquare)) else null)
    }
    var quickFinished by remember(savedUri,kind,revision,galleryVersion,gallerySquare,galleryEpoch,sourceFirst,previewUrl) {
        mutableStateOf(!galleryProgressive||quickBitmap!=null||local!=null)
    }
    // Record whether the canonical cell inherited the already-painted quick
    // bitmap. A changed identity or privacy epoch must never reuse the old frame.
    LaunchedEffect(savedUri,kind,galleryVersion,galleryEpoch) {
        if(galleryProgressive)AppLog.verboseSampled("Thumbnail","gallery-quick-handoff",
            "Gallery thumbnail handoff · result=${if(quickBitmap!=null)"MEMORY_READY" else if(local!=null)"DETAIL_READY" else "WAIT"}")
    }
    // Independent of the cell's measured size and of the detailed decoder.
    // Rotation/first layout can restart refinement, never the cheap first image.
    LaunchedEffect(savedUri,kind,revision,galleryVersion,gallerySquare,galleryEpoch,sourceFirst,previewUrl) {
        if(galleryProgressive&&!quickFinished&&current()) {
            val quick=prepareGalleryQuickThumbnail(context,requireNotNull(savedUri),kind,requireNotNull(galleryVersion))
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if(current())quickBitmap=quick
            quickFinished=true
        }
    }
    val firstDraw = remember(savedUri,kind,revision,galleryVersion,galleryEpoch) {
        android.os.SystemClock.elapsedRealtime() to java.util.concurrent.atomic.AtomicBoolean(false)
    }
    var localReady by remember(savedUri, kind, revision, sourceFirst, previewUrl, requestedSide, galleryVersion, galleryEpoch) { mutableStateOf(savedUri == null) }

    LaunchedEffect(savedUri, kind, revision, sourceFirst, previewUrl, requestedSide, gallerySquare, galleryVersion, galleryPriority, galleryEpoch, quickFinished) {
        localReady = false
        if(galleryProgressive&&!quickFinished)return@LaunchedEffect
        if (galleryPriority != null) kotlinx.coroutines.withTimeoutOrNull(350L) { galleryPriority.await() }
        if (progressive && savedUri != null && kind != MediaKind.AUDIO && galleryVersion != null) {
            // Only refine after the quick tier can be painted.
            val detailed = withContext(Dispatchers.IO) {
                (if (sourceFirst) previewUrl?.let { RemoteImageLoader.cached(context, it, maxDimension = requestedSide) } else null)
                    ?: if (!sourceFirst) cachedFrameThumbnail(context, savedUri, kind, requestedSide, galleryVersion, gallerySquare) else null
            }
            if (detailed != null) { if(current())local = detailed }
            else {
                // Yield the detailed decoder to cheap visible previews first.
                if(quickBitmap!=null||local!=null) {
                    androidx.compose.runtime.withFrameNanos { }
                    kotlinx.coroutines.delay(90L)
                }
                val refined = if (gallerySquare) prepareFrameThumbnail(context, savedUri, kind, requestedSide, galleryVersion, true)
                    else prepareDownloadThumbnail(context, savedUri, kind, previewUrl, requestedSide, galleryVersion,
                        publishFallback = { if (local == null && quickBitmap == null && current()) local = it })
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (refined != null && current()) local = refined
            }
        } else if (progressive && !sourceFirst && savedUri != null && kind != MediaKind.AUDIO) {
            progressivePreview(local, quick = {
                val uri = Uri.parse(savedUri)
                withContext(Dispatchers.IO) { thumbnailGate.withPermit {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content" && uri.authority == "media")
                            context.contentResolver.loadThumbnail(uri, android.util.Size(96, 96), null)
                        else if (kind == MediaKind.IMAGE) decodeSampledUri(context, uri, 96)
                        else null
                    }.getOrNull()
                } }
            }, detailed = {
                if (gallerySquare) prepareFrameThumbnail(context, savedUri, kind, requestedSide, gallerySquare = true)
                else prepareDownloadThumbnail(context, savedUri, kind, previewUrl, requestedSide)
            },
                publish = { local = it })
        } else {
            val refined = savedUri?.let {
                prepareDownloadThumbnail(context, it, kind, previewUrl, requestedSide, publishFallback = { local = it })
            }
            if (refined != null) local = refined
        }
        localReady = true
    }

    Box(modifier.onSizeChanged { size ->
        if (progressive && kind != MediaKind.AUDIO) requestedSide =
            thumbnailSideForPixels(size.width,size.height)
    }, contentAlignment = Alignment.Center) {
        if (kind == MediaKind.AUDIO) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null,
                modifier = Modifier.size(38.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        // The startup cell refined at its measured size, whereas the new
        // canonical cell is initially composed with MAX_THUMBNAIL_SIDE.
        // On the first measured layout, use that exact authenticated cache
        // key synchronously instead of flashing the 96px tier again.
        val measuredDetail=if(galleryProgressive&&!sourceFirst&&savedUri!=null&&current())
            thumbnailMemory.get(memoryKey(savedUri,kind,requestedSide,galleryVersion,gallerySquare,galleryEpoch))
        else null
        val detailFrame=measuredDetail?:local
        val shown = (detailFrame ?: quickBitmap).takeIf { current() }
        if (shown != null) {
            val detail = detailFrame != null
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().drawWithContent {
                    if(!current())return@drawWithContent
                    drawContent()
                    if (galleryVersion != null) {
                        if (firstDraw.second.compareAndSet(false,true))
                            AppLog.verboseSampled("Thumbnail","gallery-cell-first-draw",
                                "Gallery cell first draw · tier=${if(detail)"DETAIL" else "QUICK"} · ms=${android.os.SystemClock.elapsedRealtime()-firstDraw.first}")
                        val trace=com.domenota.medialoader.core.logging.GalleryStartupTrace
                        trace.report(com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.THUMBNAIL_DRAW, once = true)
                        trace.report(if(detail)com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.DETAIL_DRAW
                            else com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.QUICK_DRAW, once = true)
                    }
                },
                contentScale = ContentScale.Crop,
            )
        } else if (localReady && current()) {
            // Source-first video already tried its source; FRAME never needs a
            // remote request when a saved file exists. Content URIs are local, not HTTP.
            val fallback = previewUrl?.takeIf { url ->
                com.domenota.medialoader.data.preview.ThumbnailFallbackPolicy.allowRemote(savedUri, kind == MediaKind.VIDEO, url)
            }
            RemotePreview(fallback, Modifier.fillMaxSize())
        }
    }
}

private fun loadCachedOrCreateThumbnail(
    context: Context,
    savedUri: String,
    kind: MediaKind,
    side: Int,
    identityToken: String? = null,
    gallerySquare: Boolean = false,
    galleryEpoch:Long?=null,
): Bitmap? {
    val audioRevision = AudioThumbnailInvalidation.revision(savedUri).takeIf { kind == MediaKind.AUDIO }
    val cacheFile = thumbnailFile(context, savedUri, kind, side, identityToken, gallerySquare)
    if(!com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch))return null
    readThumbnailFile(cacheFile, side)?.let { bitmap ->
        val current=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch)
        if(current&&galleryEpoch!=null&&side==GALLERY_QUICK_SIDE)
            AppLog.verboseSampled("Thumbnail","gallery-quick-disk","Gallery quick thumbnail cache · result=DISK_HIT")
        return bitmap.takeIf{current}
    }
    if(galleryEpoch!=null&&side==GALLERY_QUICK_SIDE)
        AppLog.verboseSampled("Thumbnail","gallery-quick-miss","Gallery quick thumbnail cache · result=DISK_MISS")

    val saved = Uri.parse(savedUri)
    // The small tier uses the platform's cached/scaled MediaStore image first,
    // instead of opening the original photo with ImageDecoder for every cell.
    val fastSystem = if(quickTier(side,identityToken)&&Build.VERSION.SDK_INT>=29&&
        saved.scheme=="content"&&saved.authority=="media")
        runCatching { context.contentResolver.loadThumbnail(saved,android.util.Size(side,side),null) }.getOrNull()
        else null
    val fastSquare=if(fastSystem!=null&&gallerySquare) {
        val short=minOf(fastSystem.width,fastSystem.height)
        val cropped=Bitmap.createBitmap(fastSystem,(fastSystem.width-short)/2,(fastSystem.height-short)/2,short,short)
        if(cropped!==fastSystem)fastSystem.recycle()
        cropped
    } else null
    val square = fastSquare ?: if (gallerySquare && Build.VERSION.SDK_INT >= 28) decodeGallerySquare(context, saved, side) else null
    val source = square ?: fastSystem ?: decodeLocalThumbnail(context, saved, kind, side) ?: run {
        AppLog.verboseSampled("Thumbnail", "local-missing:${kind.name}",
            "Local preview unavailable · kind=${kind.name} · scheme=${saved.scheme.orEmpty()} · remoteFallback=true")
        return null
    }
    val thumb = scaleThumbnail(source, side)
    if (thumb !== source) source.recycle()
    if (gallerySquare && square == null) return thumb

    fun persistThumbnail() {
    runCatching {
        cacheFile.parentFile?.mkdirs()
        val temporary = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        FileOutputStream(temporary).use { stream ->
            check(thumb.compress(if (gallerySquare) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                if (gallerySquare) 100 else 88, stream))
        }
        fun commitThumbnail() {
            if (!temporary.renameTo(cacheFile)) {
                cacheFile.delete()
                temporary.copyTo(cacheFile, overwrite = true)
                temporary.delete()
            }
        }
        if (audioRevision != null) {
            if (!AudioThumbnailInvalidation.publishIfCurrent(savedUri,audioRevision,::commitThumbnail)) temporary.delete()
        } else commitThumbnail()
        val now = android.os.SystemClock.elapsedRealtime()
        val quickTier=galleryEpoch!=null&&side==GALLERY_QUICK_SIDE
        val pruneClock=if(quickTier)lastQuickThumbnailPrune else if(galleryEpoch!=null)lastGalleryDetailPrune else lastThumbnailPrune
        val previous = pruneClock.get()
        if ((previous == 0L || now - previous >= 60_000L) &&
            pruneClock.compareAndSet(previous, now)) pruneLocalThumbnails(cacheFile.parentFile,
                if(quickTier)32L else if(galleryEpoch!=null)64L else 80L,
                if(quickTier)24L else if(galleryEpoch!=null)48L else 64L)
    }
    }
    if(galleryEpoch==null)persistThumbnail()
    else synchronized(com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.lock){
        if(com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch))persistThumbnail()
    }
    return thumb.takeIf{com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(galleryEpoch)}
}

private fun readThumbnailFile(cacheFile: File, side: Int): Bitmap? {
    if (cacheFile.exists() && cacheFile.length() > 0L) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(cacheFile.absolutePath, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > side * 2) sample *= 2
        BitmapFactory.decodeFile(cacheFile.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample })?.let {
            cacheFile.setLastModified(System.currentTimeMillis())
            return it
        }
        cacheFile.delete()
    }

    return null
}

private suspend fun cachedFrameThumbnail(context: Context, uri: String, kind: MediaKind, side: Int,
    identity: String, square: Boolean): Bitmap? {
    val epoch=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.generation(identity)
    val key = memoryKey(uri, kind, side, identity, square,epoch)
    if(!com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(epoch))return null
    val fast=quickTier(side,identity)
    val memory=if(fast)quickThumbnailMemory else thumbnailMemory
    val locks=if(fast)quickThumbnailLocks else thumbnailLocks
    memory.get(key)?.let { return it }
    return locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
        (memory.get(key) ?: readThumbnailFile(thumbnailFile(context, uri, kind, side, identity, square), side))
            ?.takeIf{com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(epoch)}
            ?.also { memory.put(key, it) }
    }
}

/** Prime the existing quick tier only. Never decode original media during
 * the preview -> canonical grid handoff or create a different identity key. */
internal suspend fun readCachedGalleryQuickThumbnail(context:Context,uri:String,kind:MediaKind,
    identity:String):Bitmap?=withContext(Dispatchers.IO) {
    cachedFrameThumbnail(context,uri,kind,GALLERY_QUICK_SIDE,identity,
        kind==MediaKind.IMAGE&&Build.VERSION.SDK_INT>=28)
}
internal suspend fun primeCachedGalleryQuickThumbnail(context:Context,uri:String,kind:MediaKind,
    identity:String):Boolean=readCachedGalleryQuickThumbnail(context,uri,kind,identity)!=null

/** Persistent 96px tier, independently bounded from costly detailed decodes. */
internal suspend fun prepareGalleryQuickThumbnail(context: Context, uri: String, kind: MediaKind,
    identity: String): Bitmap? = prepareFrameThumbnail(context, uri, kind, GALLERY_QUICK_SIDE, identity,
    gallerySquare = kind == MediaKind.IMAGE && Build.VERSION.SDK_INT >= 28, quick = true)

/** The admitted startup page can refine its own frame before the canonical
 * index is ready. Reuse the canonical size/key and bound speculative work. */
internal suspend fun prepareGalleryStartupDetail(context: Context, uri: String, kind: MediaKind,
    identity: String, width: Int, height: Int, valid: () -> Boolean,
    verify: suspend () -> Boolean): Bitmap? {
    val side=thumbnailSideForPixels(width,height)
    if(side<=GALLERY_QUICK_SIDE||kind==MediaKind.AUDIO)return null
    val square=kind==MediaKind.IMAGE&&Build.VERSION.SDK_INT>=28
    val epoch=com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.generation(identity)
    fun current()=valid()&&com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.current(epoch)
    return startupDetailGate.withPermit {
        if(!current()||!verify()||!current())return@withPermit null
        val cached=withContext(Dispatchers.IO){cachedFrameThumbnail(context,uri,kind,side,identity,square)}
        if(cached!=null)return@withPermit cached.takeIf{current()}
        // Prefer visible 96px work, never use remote previews or original-size
        // bitmaps here. The normal video cover preference still owns live cells.
        if(kind==MediaKind.VIDEO&&withContext(Dispatchers.IO){
                VideoPreferences(context).thumbnailMode!=VideoThumbnailMode.FRAME
            })return@withPermit null
        if(!current())return@withPermit null
        prepareFrameThumbnail(context,uri,kind,side,identity,square)?.takeIf{current()}
    }
}

/** Keep a bounded local history cache; saved photos and videos are never touched. */
private fun pruneLocalThumbnails(directory: File?, maxMiB:Long=80L, targetMiB:Long=64L) {
    val entries = directory?.listFiles()?.filter { it.isFile && (it.extension == "jpg" || it.extension == "png") } ?: return
    var total = entries.sumOf { it.length() }
    if (total <= maxMiB * 1024 * 1024) return
    for (entry in entries.sortedBy { it.lastModified() }) {
        if (total <= targetMiB * 1024 * 1024) break
        total -= entry.length()
        entry.delete()
    }
}

@androidx.annotation.RequiresApi(28)
private fun decodeGallerySquare(context: Context, uri: Uri, side: Int): Bitmap? = runCatching {
    com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
        com.domenota.medialoader.core.logging.LibraryWork.THUMBNAIL_DECODE)
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val plan = requireNotNull(gallerySquareDecode(info.size.width, info.size.height, side))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(plan.width, plan.height)
        decoder.crop = Rect(plan.left, plan.top, plan.left + plan.side, plan.top + plan.side)
    }
}.getOrNull()

private fun decodeLocalThumbnail(
    context: Context,
    uri: Uri,
    kind: MediaKind,
    side: Int,
): Bitmap? = runCatching {
    com.domenota.medialoader.core.logging.LibraryWorkCounters.increment(
        com.domenota.medialoader.core.logging.LibraryWork.THUMBNAIL_DECODE)
    when (kind) {
        MediaKind.VIDEO -> {
            val system = if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content" && uri.authority == "media")
                runCatching { context.contentResolver.loadThumbnail(uri, android.util.Size(side, side), null) }.getOrNull()
            else null
            system ?: MediaMetadataRetriever().let { retriever ->
                try {
                    retriever.setDataSource(context, uri)
                    val scaled = if (Build.VERSION.SDK_INT >= 27) runCatching {
                        retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
                    }.getOrNull() else null
                    scaled ?: runCatching { retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
                        ?: runCatching { retriever.getFrameAtTime(-1L) }.getOrNull()
                } finally { retriever.release() }
            }
        }
        MediaKind.AUDIO -> {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture?.let { bytes ->
                    decodeSampledBytes(bytes, MAX_DECODE_SIDE)
                }
            } finally {
                retriever.release()
            }
        }
        MediaKind.IMAGE -> {
            val system=if(Build.VERSION.SDK_INT>=29 && uri.scheme=="content" && uri.authority=="media")
                runCatching{context.contentResolver.loadThumbnail(uri,android.util.Size(side,side),null)}.getOrNull()
                else null
            system ?: decodeSampledUri(context,uri,side)
        }
    }
}.onFailure { error ->
    AppLog.verboseSampled("Thumbnail", "decode-error:${kind.name}",
        "Local thumbnail decode failed · kind=${kind.name} · error=${error.javaClass.simpleName}")
}.getOrNull()

private fun decodeSampledUri(context: Context, uri: Uri, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(
            it,
            null,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }
}

private fun decodeSampledBytes(bytes: ByteArray, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    return BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    )
}

private fun scaleThumbnail(bitmap: Bitmap, maxSide: Int): Bitmap {
    val longest = max(bitmap.width, bitmap.height)
    if (longest <= maxSide || longest <= 0) return bitmap
    val scale = maxSide.toFloat() / longest
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).roundToInt().coerceAtLeast(1),
        (bitmap.height * scale).roundToInt().coerceAtLeast(1),
        true,
    )
}

private fun thumbnailFile(context: Context, savedUri: String, kind: MediaKind, side: Int, identityToken: String? = null,
    gallerySquare: Boolean = false): File {
    if (kind == MediaKind.AUDIO) return if(identityToken==null) AudioThumbnailInvalidation.file(context.filesDir, savedUri)
        else AudioThumbnailInvalidation.coverFile(context.filesDir,savedUri,identityToken)
    val identitySuffix = identityToken?.let { "|$it" }.orEmpty()
    val digest = com.domenota.medialoader.data.library.PersistentProjectionCache.hex(
        MessageDigest.getInstance("SHA-256")
            .digest("${kind.name}|${if (gallerySquare) "square-v4" else "v3"}|$side|$savedUri$identitySuffix".toByteArray()))
    val directory = if(identityToken?.startsWith("gallery-v1:")==true)
        com.domenota.medialoader.data.library.GalleryThumbnailDiskFence.directory(context,side==GALLERY_QUICK_SIDE)
        else File(context.filesDir,"thumbnails")
    return File(directory, "$digest.${if (gallerySquare) "png" else "jpg"}")
}

private const val MAX_DECODE_SIDE = 1024
private const val MAX_THUMBNAIL_SIDE = 320


/** Missing collection rows may use only an already committed preview for the same URI/source. */
@Composable
internal fun CachedDownloadThumbnail(savedUri: String?, previewUrl: String?, kind: MediaKind, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val revisions by AudioThumbnailInvalidation.revisions.collectAsState()
    val revision = savedUri?.let { revisions[it] } ?: 0L
    var bitmap by remember(savedUri, previewUrl, kind, revision) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(savedUri, previewUrl, kind, revision) {
        bitmap = withContext(Dispatchers.IO) {
            savedUri?.let { uri ->
                thumbnailMemory.get(memoryKey(uri, kind)) ?: runCatching {
                    val file = thumbnailFile(context, uri, kind, MAX_THUMBNAIL_SIDE)
                    if (file.isFile) {
                        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        BitmapFactory.decodeFile(file.absolutePath,bounds)
                        var sample=1
                        while(max(bounds.outWidth,bounds.outHeight)/sample>MAX_THUMBNAIL_SIDE*2)sample*=2
                        BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply{inSampleSize=sample})
                    } else null
                }.getOrNull()
            } ?: previewUrl?.let { RemoteImageLoader.cached(context, it, MAX_THUMBNAIL_SIDE) }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale=ContentScale.Crop)
        else Icon(when(kind){MediaKind.AUDIO->Icons.Rounded.MusicNote;MediaKind.IMAGE->Icons.Rounded.Image;else->Icons.Rounded.Videocam},null,Modifier.size(30.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
