package com.domenota.medialoader.ui.screens.gallery

import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.core.view.WindowInsetsControllerCompat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.app.WallpaperManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.core.view.WindowInsetsCompat
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.*
import com.domenota.medialoader.ui.screens.rememberVideoViewerPoster
import com.domenota.medialoader.ui.screens.VideoViewerPoster
import androidx.compose.material3.*
import com.domenota.medialoader.ui.components.NeutralTextButton as TextButton
import com.domenota.medialoader.ui.components.VideoSongSearchDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.ui.components.NoticeDialog as Dialog
import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.ui.screens.LocalVideoPlayer
import com.domenota.medialoader.ui.screens.rememberGalleryVideoPlaybackOwner
import com.domenota.medialoader.ui.screens.VideoViewerPosterCache
import com.domenota.medialoader.ui.screens.prefetchVideoViewerPoster
import com.domenota.medialoader.data.editor.VideoGesturePolicy
import com.domenota.medialoader.ui.screens.VideoPlayerUiPolicy
import com.domenota.medialoader.ui.screens.ZoomablePhoto
import com.domenota.medialoader.ui.screens.applyFullscreen
import com.domenota.medialoader.ui.screens.findActivity
import com.domenota.medialoader.ui.components.DownloadThumbnail
import com.domenota.medialoader.ui.model.toUi
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun GalleryMediaViewer(
    item: DownloadEntity, media: List<DownloadEntity>, onBack: () -> Unit,
    onShare: (DownloadEntity) -> Unit, onEdit: (DownloadEntity) -> Unit, onDelete: (DownloadEntity) -> Unit,
    favoriteIds: Set<String>, onFavorite: suspend (String, Boolean) -> Unit,
    folders: List<CatalogFolderEntity>, onSetFolder: suspend (String, String?) -> Unit,
    onMoveToPrivate: (DownloadEntity) -> Unit, onOpenExternal: (DownloadEntity) -> Unit,
    onCurrentItemChanged: (DownloadEntity) -> Unit,
    privateMode: Boolean = false,
    albumLinks: (DownloadEntity) -> List<GalleryAlbumLink> = { emptyList() },
    onOpenAlbum: ((GalleryAlbumLink, DownloadEntity) -> Unit)? = null,
    onPassport: ((DownloadEntity)->Unit)? = null,
    onAddCollection: ((DownloadEntity)->Unit)? = null,
    allowNeighborOnQueueRemoval: Boolean = true,
    floatingHandoffToken: String? = null,
    onFloatingHandoffConsumed: (String) -> Unit = {},
    notes: com.domenota.medialoader.ui.screens.organization.MediaPassportNotes? = null,
    noteRef: (DownloadEntity) -> com.domenota.medialoader.data.library.LibraryMediaRef? = { null },
    queuePending: Boolean = false,
) {
    val viewerStarted = remember { android.os.SystemClock.elapsedRealtime() }
    val photoCache = remember { com.domenota.medialoader.ui.screens.PhotoPreviewCache() }
    val posterCache = remember(privateMode) { VideoViewerPosterCache() }
    DisposableEffect(photoCache, posterCache) { onDispose { photoCache.clear(); posterCache.close() } }
    var selection by remember { mutableStateOf<GalleryViewerState.Selection?>(null) }
    val queue = remember(media, item, privateMode) {
        val candidates = media.ifEmpty { listOf(item) }
        GalleryViewerState.queue(candidates.map { it.id }, candidates, privateMode)
    }
    if (queue.isEmpty()) { LaunchedEffect(Unit) { onBack() }; return }
    val ids = remember(queue) { queue.map { it.id } }
    val queueIdentity = remember(queue) { queue.map(GalleryViewerState.Selection::of) }
    var previousIds by remember { mutableStateOf(ids) }
    val layoutIds = remember(queuePending,previousIds,ids,item.id) {
        if(queuePending) GalleryViewerState.pendingPageIds(previousIds,item.id) else ids
    }
    val pager = rememberPagerState(initialPage = layoutIds.indexOf(item.id).coerceAtLeast(0), pageCount = { layoutIds.size })
    var synchronizedQueue by remember(queueIdentity,queuePending) { mutableStateOf(false) }
    val liveQueue by rememberUpdatedState(queue)
    val navigationReady by rememberUpdatedState(synchronizedQueue)
    var chrome by rememberSaveable { mutableStateOf(true) }
    var videoTouchActive by remember(selection) { mutableStateOf(false) }
    var videoInteraction by remember(selection) { mutableLongStateOf(0L) }
    var zoomed by remember { mutableStateOf(false) }
    val selectedRow = remember(queue, selection) { selection?.resolve(queue) }
    val current = selectedRow ?: item
    val currentAuthorized = selectedRow != null
    val selectionSession = remember(selection) {
        selection?.let { com.domenota.medialoader.core.logging.AppLog.newOperationId("visual") }
    }
    LaunchedEffect(selectionSession) {
        if (selectionSession != null) com.domenota.medialoader.core.logging.AppLog.i(
            "Viewer", "VISUAL_SELECTED session=$selectionSession type=${selection?.type}")
    }
    LaunchedEffect(selectionSession, synchronizedQueue, queuePending, currentAuthorized) {
        if (!privateMode && currentAuthorized && synchronizedQueue && !queuePending) {
            com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.VIEWER_READY,
                viewerStarted, queue.size, once = true)
            com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.ACTIONS_READY,
                viewerStarted, 1, once = true)
        }
    }
    // Keep fullscreen when navigating episodes through the player arrows.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var locked by rememberSaveable(current.id) { mutableStateOf(false) }
    var playbackOwner by remember { mutableStateOf<Pair<String, String?>?>(null) }
    // Playback ownership is tied to the settled source rather than a tentative pager index.
    val settledSource = selectedRow?.let { it.id to it.savedUri }
    val playbackOwnsPager = playbackOwner != null && playbackOwner == settledSource
    var landscape by rememberSaveable(current.id) { mutableStateOf(false) }
    var audioTrackCount by remember(current.id, current.savedUri) { mutableIntStateOf(0) }
    val notesInScope = !privateMode && !current.isPrivate && !current.hidden && notes != null
    var menu by remember(selection, currentAuthorized, privateMode, notesInScope) { mutableStateOf(false) }
    var wallpaperChoice by remember(current.id) { mutableStateOf(false) }
    var photoTool by remember(current.id) { mutableStateOf<String?>(null) }
    var loopVideo by rememberSaveable(current.id) { mutableStateOf(false) }
    var videoSpeed by rememberSaveable(current.id) { mutableStateOf(1f) }
    var floatingRequest by remember(current.id) { mutableIntStateOf(0) }
    var playerCommand by remember(current.id) { mutableStateOf<Pair<Int, String>?>(null) }
    var playerCommandSeq by remember(current.id) { mutableIntStateOf(0) }
    var songSearch by remember(current.id) { mutableStateOf(false) }
    var info by remember(current.id) { mutableStateOf(false) }
    var noteOpen by remember(selection, currentAuthorized, privateMode, notesInScope) { mutableStateOf(false) }
    val currentNoteRef = if (currentAuthorized && notesInScope && notes?.addressKey != null)
        noteRef(current) else null
    val liveNoteRef by rememberUpdatedState(currentNoteRef)
    val liveAudioTrackCount by rememberUpdatedState(audioTrackCount)
    val liveSelection by rememberUpdatedState(selection)
    val menuSelection = selection
    val liveAuthorized by rememberUpdatedState(currentAuthorized)
    LaunchedEffect(currentNoteRef, notes?.addressKey) { if (currentNoteRef == null) noteOpen = false }
    if (noteOpen && currentNoteRef != null && notes != null) {
        com.domenota.medialoader.ui.screens.organization.MediaPassportNoteDialog(currentNoteRef,notes) { noteOpen = false }
    }
    var chooseFolder by remember(current.id) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val videoTypes = remember(queue) { queue.map { it.mediaType } }
    val showEpisodeArrows = remember(videoTypes) { videoTypes.count { it == MediaType.VIDEO } > 1 }
    val isLandscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        Configuration.ORIENTATION_LANDSCAPE
    var episodeNavigation by remember { mutableStateOf<Pair<GalleryViewerState.Selection, Boolean>?>(null) }
    val engineIdentity = GalleryViewerState.playbackIdentity(selection, selectedRow)
    var engineRetry by remember(engineIdentity) { mutableIntStateOf(0) }
    var retryPosition by remember(engineIdentity) { mutableStateOf<Long?>(null) }
    val playbackEngine = if (engineIdentity != null) rememberGalleryVideoPlaybackOwner(
        engineIdentity, selectionSession,
        startAtBeginning = episodeNavigation?.first == engineIdentity ||
            floatingHandoffToken?.let { com.domenota.medialoader.data.playback.FloatingVideoService.pendingHandoff(it)?.matches(engineIdentity.id, engineIdentity.uri.orEmpty()) } == true,
        autoplay = episodeNavigation?.first == engineIdentity && episodeNavigation?.second == true,
        retry = engineRetry, retryPosition = retryPosition,
        onOwnershipChanged = { identity, owns ->
            val source = identity.id to identity.uri
            if (owns && selection == identity) playbackOwner = source
            else if (!owns && playbackOwner == source) playbackOwner = null
        }) else null
    fun navigateVideo(source: GalleryViewerState.Selection, target: GalleryViewerState.Selection, keepPlaying: Boolean, swipe: Boolean = false) {
        scope.launch {
            if (selection != source || !navigationReady || (swipe && (locked || zoomed || pager.isScrollInProgress))) return@launch
            val targetIndex = liveQueue.indexOfFirst(target::matches)
            if (targetIndex < 0) return@launch
            episodeNavigation = if (swipe) null else target to keepPlaying
            if (swipe) playbackEngine?.takeIf { it.identity == source && it.active }?.player?.pause()
            pager.animateScrollToPage(targetIndex)
        }
    }
    fun mutate(action: suspend () -> Unit) { scope.launch {
        try { action(); error = null } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Не удалось выполнить действие" }
    } }
    LaunchedEffect(queueIdentity,queuePending) {
        // Restore the exact route source; a changed locator must never inherit
        // the old selection. Only a permitted, actual removal can pick a neighbor.
        val target = GalleryViewerState.rebindSelection(GalleryViewerState.Selection.of(item),
            selection, previousIds, queue, allowNeighborOnQueueRemoval)
        if (target == null) { onBack(); return@LaunchedEffect }
        val next = GalleryViewerState.Selection.of(target)
        if (episodeNavigation?.first != next) episodeNavigation = null
        val targetPage = layoutIds.indexOf(target.id)
        // Do not restart pager measurement for the identical settled slot.
        if (targetPage >= 0 && (pager.currentPage != targetPage || pager.isScrollInProgress))
            pager.scrollToPage(targetPage)
        if (selection != next) {
            selection = next
            zoomed = false
            onCurrentItemChanged(target)
        }
        if(!queuePending) previousIds = ids
        synchronizedQueue = !queuePending
    }
    LaunchedEffect(queueIdentity, synchronizedQueue, pager.settledPage, pager.isScrollInProgress) {
        if (synchronizedQueue && !pager.isScrollInProgress) queue.getOrNull(pager.settledPage)?.let {
            val next = GalleryViewerState.Selection.of(it)
            if (selection != next && next.matches(it)) {
                if (episodeNavigation?.first != next) episodeNavigation = null
                if (it.mediaType != MediaType.VIDEO) fullscreen = false
                selection = next
                zoomed = false
                onCurrentItemChanged(it)
            }
        }
    }
    val context = LocalContext.current
    // Prepare at most the two actual video neighbors (including across intervening photos).
    // No adjacent decoding until the exact queue is synchronized; no new engines.
    val neighborPosters = remember(queue, selection, synchronizedQueue, queuePending) {
        if (!synchronizedQueue || queuePending || engineIdentity == null) emptyList()
        else {
            val at = queue.indexOfFirst(engineIdentity::matches)
            listOfNotNull(VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, at, -1),
                VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, at, 1)).mapNotNull { queue.getOrNull(it) }
                .map(GalleryViewerState.Selection::of)
        }
    }
    val playerFrameReady = playbackEngine?.firstFrameRendered == true
    LaunchedEffect(neighborPosters, posterCache, playbackEngine, playerFrameReady) {
        // Decoder startup and seek get priority. Speculative posters are only
        // useful while paused, after the selected video has already painted.
        val engine=playbackEngine ?: return@LaunchedEffect
        if(!playerFrameReady||neighborPosters.isEmpty())return@LaunchedEffect
        kotlinx.coroutines.delay(900L)
        for (neighbor in neighborPosters) {
            if(!engine.active||engine.player.playWhenReady||
                engine.player.playbackState!=androidx.media3.common.Player.STATE_READY)break
            prefetchVideoViewerPoster(context, neighbor.id, Uri.parse(requireNotNull(neighbor.uri)), posterCache)
        }
    }
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    // Display-only rotation for this photo identity; never change the activity
    // orientation or write pixels/EXIF back to the source.
    var photoRotation by rememberSaveable(current.id,current.savedUri) { mutableIntStateOf(0) }
    // Gallery alone owns transparent system bars while open. The controls'
    // gradient fills behind the status/navigation indicators, avoiding the
    // dark rectangular bands shown by the previous build on Xiaomi.
    DisposableEffect(activity) {
        val window = activity?.window
        val initialRequestedOrientation = activity?.requestedOrientation
        val controller = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        @Suppress("DEPRECATION")
        val oldStatusColor = window?.statusBarColor
        @Suppress("DEPRECATION")
        val oldNavColor = window?.navigationBarColor
        val oldStatusIcons = controller?.isAppearanceLightStatusBars
        val oldNavIcons = controller?.isAppearanceLightNavigationBars
        val oldBarsBehavior = controller?.systemBarsBehavior
        val oldStatusContrast = if (Build.VERSION.SDK_INT >= 29) window?.isStatusBarContrastEnforced else null
        val oldNavContrast = if (Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced else null
        onDispose {
            // The viewer's rotate button must not strand the Gallery in
            // landscape when the video is closed.
            if (activity != null && initialRequestedOrientation != null &&
                activity.requestedOrientation != initialRequestedOrientation) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            if (window != null && controller != null) {
                @Suppress("DEPRECATION")
                if (oldStatusColor != null) window.statusBarColor = oldStatusColor
                @Suppress("DEPRECATION")
                if (oldNavColor != null) window.navigationBarColor = oldNavColor
                if (oldStatusIcons != null) controller.isAppearanceLightStatusBars = oldStatusIcons
                if (oldNavIcons != null) controller.isAppearanceLightNavigationBars = oldNavIcons
                if (oldBarsBehavior != null) controller.systemBarsBehavior = oldBarsBehavior
                if (Build.VERSION.SDK_INT >= 29) {
                    if (oldStatusContrast != null) window.isStatusBarContrastEnforced = oldStatusContrast
                    if (oldNavContrast != null) window.isNavigationBarContrastEnforced = oldNavContrast
                }
                // Never leave Android navigation hidden after exiting gallery.
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    SideEffect {
        if (activity != null) {
            val window = activity.window
            @Suppress("DEPRECATION")
            window.statusBarColor = AndroidColor.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = AndroidColor.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            val bars = WindowInsetsControllerCompat(window, window.decorView)
            // Landscape is always status-bar free, including when controls or More are visible.
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isLandscape || fullscreen) {
                bars.isAppearanceLightStatusBars = false
                bars.isAppearanceLightNavigationBars = false
                bars.hide(WindowInsetsCompat.Type.statusBars())
                // Only full-screen VIDEO uses immersive navigation; landscape
                // photos keep their prior safe 3-button navigation contract.
                if (fullscreen || current.mediaType == MediaType.VIDEO) {
                    bars.hide(WindowInsetsCompat.Type.navigationBars())
                } else {
                    bars.show(WindowInsetsCompat.Type.navigationBars())
                }
            } else if (chrome && !locked) {
                bars.isAppearanceLightStatusBars = false
                bars.isAppearanceLightNavigationBars = false
                bars.show(WindowInsetsCompat.Type.systemBars())
            } else {
                bars.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    DisposableEffect(fullscreen, landscape, activity, view) {
        if (activity != null && fullscreen) {
            // Orientation and edge-to-edge only. The SideEffect above is the
            // sole owner of navigation/status visibility in the gallery viewer.
            applyFullscreen(activity, view, true, landscape, manageSystemBars = false)
        }
        onDispose {
            if (activity != null && fullscreen)
                applyFullscreen(activity, view, false, landscape, manageSystemBars = false)
        }
    }
    BackHandler(fullscreen) { fullscreen = false }
    // Photo and video share one edge-to-edge viewport. Chrome is drawn on top,
    // never as Scaffold bars that reduce the image size or leave blank bands.
    Box(Modifier.fillMaxSize().background(Color.Black)
        .pointerInput(selection, current.mediaType) {
            if (current.mediaType != MediaType.VIDEO) return@pointerInput
            // Observe the entire overlay, including sibling header/footer and
            // the timeline, without consuming taps or changing gesture ownership.
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val pressed = event.changes.any { it.pressed }
                        if (pressed != videoTouchActive) {
                            videoTouchActive = pressed
                            videoInteraction++
                        }
                    }
                }
            } finally { videoTouchActive = false }
        }) {
            // Pager may ask its previous key provider for one new index during a size update.
            HorizontalPager(state = pager, key = { page -> layoutIds.getOrNull(page) ?: "pending-gallery-page:$page" }, beyondViewportPageCount = 1,
                userScrollEnabled = engineIdentity == null &&
                    VideoGesturePolicy.galleryCanPage(synchronizedQueue, zoomed, locked, playbackOwnsPager),
                modifier = Modifier.fillMaxSize()) { page ->
                // Keep the pager measured, but only its admitted exact source
                // may survive a rebind. A stale numeric page is never admission.
                val row = (if(queuePending) item.takeIf { layoutIds.getOrNull(page) == it.id } else queue.getOrNull(page))
                    ?: return@HorizontalPager
                val identity = GalleryViewerState.Selection.of(row)
                val isSelected = selection?.matches(row) == true
                if (!synchronizedQueue && !isSelected) return@HorizontalPager
                val uri = Uri.parse(requireNotNull(row.savedUri))
                // The selected video owns its poster and surface outside the lazy pager.
                val poster = if (row.mediaType == MediaType.VIDEO && !(isSelected && playbackEngine != null)) rememberVideoViewerPoster(row.id, uri,
                    observeResume = !isSelected, cache = posterCache, asyncResume = true,
                    positionOverride = playbackEngine?.takeIf { it.identity == identity }?.initialPosition,
                    allowDecode = isSelected && engineIdentity == null) else null
                if (row.mediaType == MediaType.PHOTO) key(identity) {
                    ZoomablePhoto(row, uri, page + 1, queue.size,
                        onZoomedChanged = { if (selection == identity) zoomed = it }, modifier = Modifier.fillMaxSize(),
                        showMetadata = false, onTap = { if (selection == identity) chrome = !chrome }, photoCache = photoCache, active = isSelected,
                        rotationDegrees = if (isSelected) photoRotation else 0)
                } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (poster != null) VideoViewerPoster(poster, Modifier.fillMaxSize())
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(48.dp), Color.White)
                }
            }
        // One exact admitted source owns the entire video UI, not just ExoPlayer.
        // Pager slot recycling / queuePending changes must never detach PlayerView.
        val activeVideo = playbackEngine?.takeIf { it.active && it.identity == engineIdentity }
        if (activeVideo != null && selectedRow != null) {
            val row = selectedRow
            val identity = activeVideo.identity
            val uri = Uri.parse(requireNotNull(row.savedUri))
            val selectedIndex = queue.indexOfFirst(identity::matches)
            StableGalleryVideoSlot(identity, activeVideo) {
                val poster = rememberVideoViewerPoster(row.id, uri, observeResume = false,
                    cache = posterCache, asyncResume = true, positionOverride = activeVideo.initialPosition,
                    allowDecode = !activeVideo.firstFrameRendered)
                val previousVideo = if(queuePending) null else VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, selectedIndex, -1)
                val nextVideo = if(queuePending) null else VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, selectedIndex, 1)
                val fromSkipButton = episodeNavigation?.first == identity
                // Manual swipes stay paused as before; the arrows preserve play/pause intent.
                LocalVideoPlayer(row.id, uri, fullscreen, locked,
                    { if (selection == identity) locked = it }, { if (selection == identity) fullscreen = it },
                    { if (selection == identity) landscape = it }, { if (selection == identity) onOpenExternal(row) },
                    allowExternal = true, modifier = Modifier.fillMaxSize(),
                    galleryPagingEnabled = true, initialPoster = poster, repeatOne = loopVideo,
                    requestedSpeed = videoSpeed, onPlaybackSpeedChanged = { if (selection == identity) videoSpeed = it },
                    showAlbumSkipButton = showEpisodeArrows,
                    onPreviousVideo = previousVideo?.let { queue.getOrNull(it) }?.let(GalleryViewerState.Selection::of)?.let { target ->
                        { playing: Boolean -> navigateVideo(identity, target, playing) }
                    },
                    onNextVideo = nextVideo?.let { queue.getOrNull(it) }?.let(GalleryViewerState.Selection::of)?.let { target ->
                        { playing: Boolean -> navigateVideo(identity, target, playing) }
                    },
                    galleryPlaybackOwner = activeVideo,
                    onGalleryRetry = { if (selection == identity && activeVideo.active) {
                        retryPosition = activeVideo.player.currentPosition.coerceAtLeast(0L)
                        engineRetry++
                    } },
                    onSwipeVideo = if (synchronizedQueue && !queuePending && !locked) ({ direction: Int ->
                        val rows = liveQueue
                        val at = rows.indexOfFirst(identity::matches)
                        VideoPlayerUiPolicy.adjacentVideoIndex(rows.map { it.mediaType }, at, direction)
                            ?.let(rows::getOrNull)?.let(GalleryViewerState.Selection::of)?.let { target ->
                                navigateVideo(identity, target, keepPlaying = false, swipe = true)
                            }
                    }) else null,
                    onSwipePausedMedia = if (synchronizedQueue && !queuePending && !locked) ({ direction: Int ->
                        val rows = liveQueue
                        val at = rows.indexOfFirst(identity::matches)
                        if (at >= 0 && direction in listOf(-1, 1))
                            rows.getOrNull(at + direction)?.let(GalleryViewerState.Selection::of)?.let { target ->
                                navigateVideo(identity, target, keepPlaying = false, swipe = true)
                            }
                    }) else null,
                    startAtBeginning = fromSkipButton,
                    autoplayOnNavigation = fromSkipButton && episodeNavigation?.second == true,
                    onControlsVisibilityChanged = { shown ->
                        if (selection == identity) chrome = shown
                    },
                    floatingWindowRequest = floatingRequest,
                    floatingHandoffToken = floatingHandoffToken.takeIf { !privateMode && !row.isPrivate && row.id == item.id && row.savedUri == item.savedUri },
                    onFloatingHandoffFinished = { token, state ->
                        if (state != null && selection == identity) {
                            loopVideo = state.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE
                            videoSpeed = state.speed
                        }
                        onFloatingHandoffConsumed(token)
                    },
                    galleryCommand = playerCommand,
                    gallerySelectionSession = selectionSession,
                    galleryInteraction = videoInteraction,
                    galleryInteractionActive = videoTouchActive,
                    galleryModalOpen = menu || songSearch || info || chooseFolder || noteOpen,
                    onAudioTrackCountChanged = { count -> if (selection == identity) audioTrackCount = count },
                    onPlaybackGestureOwnershipChanged = { owns ->
                        val source = row.id to row.savedUri
                        if (owns && selection == identity) {
                            playbackOwner = source
                        } else if (!owns && playbackOwner == source) playbackOwner = null
                    },
                )
            }
        }
        // Draw translucent overlays AFTER the pager, so the artwork occupies
        // the same full-screen rectangle whether controls are visible or hidden.
        if (currentAuthorized && chrome && !fullscreen && !locked) {
            val created = Instant.ofEpochMilli(current.createdAtEpochMillis)
                .atZone(ZoneId.systemDefault())
            Box(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .background(viewerOverlayColor)
                    .then(if (isLandscape) Modifier else Modifier.statusBarsPadding())
                    .then(if (isLandscape && current.mediaType == MediaType.PHOTO)
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        else Modifier),
            ) {
                val onRotate: () -> Unit = {
                    if (current.mediaType == MediaType.PHOTO) {
                        photoRotation = nextGalleryPhotoRotation(photoRotation)
                    } else {
                        // Preserve the existing video-only orientation and playback contract.
                        activity?.requestedOrientation = galleryViewerRequestedOrientation(isLandscape)
                    }
                }
                if (current.mediaType == MediaType.VIDEO) {
                    GalleryVideoHeader(
                        date = created.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))),
                        time = created.format(DateTimeFormatter.ofPattern("HH:mm")),
                        landscape = isLandscape,
                        onBack = onBack,
                        onRotate = onRotate,
                        onFloating = { floatingRequest++ },
                        onShare = { onShare(current) },
                        onEdit = { onEdit(current) },
                        onFavorite = { mutate { onFavorite(current.id, current.id !in favoriteIds) } },
                        isFavorite = current.id in favoriteIds,
                        showFavorite = !privateMode,
                        onDelete = { onDelete(current) },
                        onMenu = { menu = true },
                    )
                } else {
                    GalleryV10Header(
                        date = created.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))),
                        time = created.format(DateTimeFormatter.ofPattern("HH:mm")),
                        onBack = onBack, onRotate = onRotate,
                    )
                }
            }
            // Landscape video uses top-row actions and one timeline in the
            // player. Portrait photos/videos keep the familiar bottom actions.
            if (current.mediaType != MediaType.VIDEO || !isLandscape) {
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(viewerOverlayColor)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    GalleryV10Bottom(
                        isPhoto = current.mediaType == MediaType.PHOTO,
                        isFavorite = current.id in favoriteIds,
                        showFavorite = !privateMode,
                        onShare = { onShare(current) },
                        onEdit = { onEdit(current) },
                        onFavorite = { mutate { onFavorite(current.id, current.id !in favoriteIds) } },
                        onDelete = { onDelete(current) },
                        onMenu = { menu = true },
                    )
                }
            }

        }
        if (currentAuthorized && menu) GalleryV10Popup(
            isPhoto = current.mediaType == MediaType.PHOTO,
            repeatOne = loopVideo,
            speed = videoSpeed,
            allowPrivate = !privateMode && current.providerId != "device",
            audioTrackCount = audioTrackCount,
            allowNotes = currentNoteRef != null,
            showNotes = notesInScope,
            onDismiss = { menu = false },
            onSpeed = { selected ->
                if (liveAuthorized && liveSelection == menuSelection && menuSelection?.resolve(liveQueue) != null) {
                    videoSpeed = selected; menu = false
                }
            },
            onAction = action@{ action ->
                if (!liveAuthorized || liveSelection != menuSelection || menuSelection?.resolve(liveQueue) == null) return@action
                if (action == "notes" && liveNoteRef == null) return@action
                if (action == "tracks" && !com.domenota.medialoader.ui.screens.GalleryAudioTrackPolicy.showSelector(liveAudioTrackCount)) return@action
                if (action == "loop") {
                    loopVideo = !loopVideo
                } else {
                    menu = false
                    when (action) {
                        "share" -> onShare(current)
                        "edit" -> onEdit(current)
                        "favorite" -> mutate { onFavorite(current.id, current.id !in favoriteIds) }
                        "delete" -> onDelete(current)
                        "aspect", "time", "tracks" -> {
                            playerCommandSeq++
                            playerCommand = playerCommandSeq to action
                        }
                        "album" -> chooseFolder = true
                        "wallpaper" -> wallpaperChoice = true
                        "info" -> info = true
                        "notes" -> if (liveNoteRef != null) noteOpen = true
                        "ocr", "cutout", "watermark" -> photoTool = action
                        "edit" -> onEdit(current)
                        "cast" -> mutate { galleryCast(context, current) }
                        "song" -> songSearch = true
                        "copy" -> mutate { copyGalleryFile(context, current) }
                        "open" -> onOpenExternal(current)
                        "private" -> if (current.providerId != "device") onMoveToPrivate(current)
                    }
                }
            },
        )
        error?.let { message -> Snackbar(Modifier.align(Alignment.BottomCenter).padding(12.dp),
            action = { TextButton({ error = null }) { Text("Закрыть") } }) { Text(message) } }
    }
    if (currentAuthorized && wallpaperChoice) {
        val wallpaperItem = current
        Dialog(onDismissRequest = { wallpaperChoice = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF262626),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Применить обои к", color = Color(0xFFAAAAAA),
                        fontSize = 15.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    listOf(
                        "Экран блокировки" to WallpaperManager.FLAG_LOCK,
                        "Рабочий стол" to WallpaperManager.FLAG_SYSTEM,
                        "Оба" to (WallpaperManager.FLAG_LOCK or WallpaperManager.FLAG_SYSTEM),
                    ).forEach { (label, flag) ->
                        Box(
                            Modifier.fillMaxWidth().height(64.dp)
                                .clickable {
                                    wallpaperChoice = false
                                    mutate { galleryApplyWallpaper(context, wallpaperItem, flag) }
                                }, contentAlignment = Alignment.Center,
                        ) {
                            Text(label, color = Color.White, fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { wallpaperChoice = false },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A4A4A)),
                    ) { Text("Отмена", color = Color.White) }
                }
            }
        }
    }
    photoTool?.takeIf { currentAuthorized }?.let { mode -> PhotoToolsDialog(current, mode) { photoTool = null } }
    if (currentAuthorized && songSearch) VideoSongSearchDialog(current.savedUri.orEmpty()) { songSearch = false }
    if (currentAuthorized && chooseFolder) AlertDialog(onDismissRequest = { chooseFolder = false }, title = { if(privateMode||current.isPrivate) com.domenota.medialoader.ui.components.PrivateCaptureDialogWindow(); Text("Добавить в альбом") },
        text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            TextButton({ mutate { onSetFolder(current.id, null); chooseFolder = false } }) { Text("Без папки") }
            folders.forEach { folder -> TextButton({ mutate { onSetFolder(current.id, folder.id); chooseFolder = false } }) { Text(folder.name) } }
        } }, confirmButton = { TextButton({ chooseFolder = false }) { Text("Закрыть") } })
    if (currentAuthorized && info) {
        var dimensions by remember(current.id) { mutableStateOf("Читаем свойства…") }
        LaunchedEffect(current.id) { dimensions = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(current.savedUri)
                if (current.mediaType == MediaType.PHOTO) {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    if (options.outWidth > 0) "${options.outWidth} × ${options.outHeight}" else "Размеры недоступны"
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        "${retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: "?"} × ${retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: "?"}"
                    } finally { retriever.release() }
                }
            }.getOrDefault("Размеры недоступны")
        } }
        AlertDialog(onDismissRequest = { info = false }, title = { if(privateMode||current.isPrivate) com.domenota.medialoader.ui.components.PrivateCaptureDialogWindow(); Text("Сведения") }, text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PhotoInfoRow(Icons.Rounded.InsertDriveFile, "Имя файла", current.originalName)
                PhotoInfoRow(Icons.Rounded.AspectRatio, "Разрешение", dimensions)
                PhotoInfoRow(Icons.Rounded.Storage, "Размер", current.sizeBytes?.let { android.text.format.Formatter.formatFileSize(context, it) } ?: "Неизвестно")
                if(!privateMode&&!current.isPrivate){
                    if(onPassport!=null) TextButton({info=false;onPassport(current)}){Text("Паспорт медиафайла")}
                    if(onAddCollection!=null) TextButton({info=false;onAddCollection(current)}){Text("Добавить в коллекцию")}
                }
                if (current.mediaType == MediaType.PHOTO && !privateMode && !current.isPrivate) {
                    val links = albumLinks(current)
                    if (links.isEmpty()) PhotoInfoRow(Icons.Rounded.PhotoLibrary, "Альбом", "Без альбома")
                    else links.forEach { album ->
                        val accent = if (com.domenota.medialoader.ui.theme.isDarkPalette) com.domenota.medialoader.ui.theme.AppGold else com.domenota.medialoader.ui.theme.LightAppAccent
                        Row(Modifier.fillMaxWidth().clickable(enabled = onOpenAlbum != null) { info = false; onOpenAlbum?.invoke(album,current) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.PhotoLibrary, null, tint = accent)
                            Column(Modifier.weight(1f)) {
                                Text("Альбом", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(album.title, color = accent, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("photo-album-${album.key}"))
                            }
                            Icon(Icons.Rounded.ChevronRight, "Открыть альбом", tint = accent)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton({ info = false }) { Text("Закрыть") } })
    }
}

@Composable
private fun PhotoInfoRow(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Icon(icon,null,tint = MaterialTheme.colorScheme.onSurfaceVariant,modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** A renderer slot keyed ONLY by the admitted file and its engine generation.
 * Queue readiness, pager position, playback clock and metadata are not keys. */
@Composable
internal fun StableGalleryVideoSlot(identity: GalleryViewerState.Selection, owner: Any,
    content: @Composable () -> Unit) {
    key(identity, owner) { content() }
}
