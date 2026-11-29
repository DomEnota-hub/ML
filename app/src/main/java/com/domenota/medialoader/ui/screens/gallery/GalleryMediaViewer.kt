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
) {
    val photoCache = remember { com.domenota.medialoader.ui.screens.PhotoPreviewCache() }
    DisposableEffect(photoCache) { onDispose { photoCache.clear() } }
    var currentId by rememberSaveable { mutableStateOf(item.id) }
    val queue = remember(media, item, privateMode) {
        val candidates = media.ifEmpty { listOf(item) }
        GalleryViewerState.queue(candidates.map { it.id }, candidates, privateMode)
    }
    if (queue.isEmpty()) { LaunchedEffect(Unit) { onBack() }; return }
    val ids = queue.map { it.id }
    var previousIds by remember { mutableStateOf(ids) }
    val pager = rememberPagerState(initialPage = ids.indexOf(currentId).coerceAtLeast(0), pageCount = { queue.size })
    var synchronizedQueue by remember(ids) { mutableStateOf(false) }
    var initialSelectionApplied by remember { mutableStateOf(false) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val current = if (synchronizedQueue) queue.getOrNull(pager.currentPage) ?: item else queue.firstOrNull { it.id == currentId } ?: item
    // A new background queue generation can change neighbor IDs without
    // changing the selected source. Keep only the exact previously authorized
    // video at its unchanged page index until the pager resynchronizes.
    // Never bridge a changed URI, hidden/private row or missing current index.
    var acceptedVideo by remember { mutableStateOf<Triple<String,String,Boolean>?>(null) }
    SideEffect {
        if (synchronizedQueue) queue.getOrNull(pager.currentPage)
            ?.takeIf { it.id == currentId && it.mediaType == MediaType.VIDEO &&
                !it.hidden && !it.savedUri.isNullOrBlank() }
            ?.let { acceptedVideo = Triple(it.id, requireNotNull(it.savedUri), it.isPrivate) }
    }
    val retainVideoDuringQueueRebind = !synchronizedQueue && acceptedVideo?.let { (id, source, wasPrivate) ->
        GalleryViewerState.canRetainCurrentVideoOnQueueRebind(id, source, wasPrivate,
            pager.currentPage, queue)
    } == true
    // Keep fullscreen when navigating episodes through the player arrows.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var locked by rememberSaveable(current.id) { mutableStateOf(false) }
    var playbackOwner by remember { mutableStateOf<Pair<String, String?>?>(null) }
    // Playback ownership is tied to the settled source rather than a tentative pager index.
    val settledSource = queue.getOrNull(pager.settledPage)?.let { it.id to it.savedUri }
    val playbackOwnsPager = playbackOwner != null && playbackOwner == settledSource
    var landscape by rememberSaveable(current.id) { mutableStateOf(false) }
    var audioTrackCount by remember(current.id, current.savedUri) { mutableIntStateOf(0) }
    var menu by remember(current.id) { mutableStateOf(false) }
    var wallpaperChoice by remember(current.id) { mutableStateOf(false) }
    var photoTool by remember(current.id) { mutableStateOf<String?>(null) }
    var loopVideo by rememberSaveable(current.id) { mutableStateOf(false) }
    var videoSpeed by rememberSaveable(current.id) { mutableStateOf(1f) }
    var floatingRequest by remember(current.id) { mutableIntStateOf(0) }
    var playerCommand by remember(current.id) { mutableStateOf<Pair<Int, String>?>(null) }
    var playerCommandSeq by remember(current.id) { mutableIntStateOf(0) }
    var songSearch by remember(current.id) { mutableStateOf(false) }
    var info by remember(current.id) { mutableStateOf(false) }
    var noteOpen by remember(current.id,current.savedUri) { mutableStateOf(false) }
    val currentNoteRef = if (!privateMode && !current.isPrivate && !current.hidden && notes?.addressKey != null)
        noteRef(current) else null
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
    var episodeNavigation by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun navigateVideo(targetIndex: Int, keepPlaying: Boolean) {
        val target = queue.getOrNull(targetIndex) ?: return
        episodeNavigation = target.id to keepPlaying
        scope.launch { pager.animateScrollToPage(targetIndex) }
    }
    fun mutate(action: suspend () -> Unit) { scope.launch {
        try { action(); error = null } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Не удалось выполнить действие" }
    } }
    LaunchedEffect(ids) {
        // A saved pager index is not a selection. The route chooses the first
        // item; only an already-open viewer may advance after a real removal.
        val target = if (!initialSelectionApplied) item.id.takeIf { it in ids }
            else if (allowNeighborOnQueueRemoval) GalleryViewerState.neighbor(currentId, previousIds, ids.toSet())
            else currentId.takeIf { it in ids }
        if (target == null) { onBack(); return@LaunchedEffect }
        val targetIndex = ids.indexOf(target)
        pager.scrollToPage(targetIndex)
        currentId = target
        zoomed = false
        onCurrentItemChanged(queue[targetIndex])
        previousIds = ids
        initialSelectionApplied = true
        synchronizedQueue = true
    }
    LaunchedEffect(ids, synchronizedQueue, pager.settledPage, pager.isScrollInProgress) {
        if (synchronizedQueue && !pager.isScrollInProgress) queue.getOrNull(pager.settledPage)?.let {
            if (episodeNavigation?.first != it.id) episodeNavigation = null
            if (it.mediaType != MediaType.VIDEO) fullscreen = false
            currentId = it.id; zoomed = false; onCurrentItemChanged(it)
        }
    }
    val context = LocalContext.current
    val view = LocalView.current
    val activity = remember(context) { context.findActivity() }
    // Photo viewing can follow the physical device in all supported rotations.
    // Scope this mode to consecutive photo pages; never carry it into video.
    var photoAutoRotate by remember(activity, current.mediaType) { mutableStateOf(false) }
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
    if (photoAutoRotate && current.mediaType == MediaType.PHOTO && activity != null) {
        DisposableEffect(activity) {
            val previous = activity.requestedOrientation
            activity.requestedOrientation = galleryPhotoRequestedOrientation(true, previous)
            onDispose {
                if (activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR)
                    activity.requestedOrientation = galleryPhotoRequestedOrientation(false, previous)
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
    Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Pager may ask its previous key provider for one new index during a size update.
            HorizontalPager(state = pager, key = { page -> queue.getOrNull(page)?.id ?: "pending-gallery-page:$page" }, beyondViewportPageCount = 1,
                userScrollEnabled = VideoGesturePolicy.galleryCanPage(synchronizedQueue, zoomed, locked, playbackOwnsPager),
                modifier = Modifier.fillMaxSize()) { page ->
                // Keep the pager measured so scrollToPage can synchronize, but
                // never construct a player from its old numeric index.
                if (!synchronizedQueue && !(retainVideoDuringQueueRebind && page == pager.currentPage))
                    return@HorizontalPager
                val row = queue.getOrNull(page) ?: return@HorizontalPager
                val uri = Uri.parse(requireNotNull(row.savedUri))
                val poster = if (row.mediaType == MediaType.VIDEO) rememberVideoViewerPoster(row.id, uri) else null
                if (row.mediaType == MediaType.PHOTO) key(row.id) {
                    ZoomablePhoto(row, uri, page + 1, queue.size,
                        onZoomedChanged = { if (page == pager.currentPage) zoomed = it }, modifier = Modifier.fillMaxSize(),
                        showMetadata = false, onTap = { chrome = !chrome }, photoCache = photoCache, active = page == pager.settledPage)
                } else if (GalleryViewerState.canCreateVideo(page, pager.settledPage, pager.isScrollInProgress)) key(row.id) {
                    val previousVideo = VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, page, -1)
                    val nextVideo = VideoPlayerUiPolicy.adjacentVideoIndex(videoTypes, page, 1)
                    val fromSkipButton = episodeNavigation?.first == row.id
                    // Manual swipes stay paused as before; the arrows preserve play/pause intent.
                    LocalVideoPlayer(row.id, uri, fullscreen, locked, { locked = it }, { fullscreen = it }, { landscape = it },
                        { onOpenExternal(row) }, allowExternal = true, modifier = Modifier.fillMaxSize(),
                        galleryPagingEnabled = true, initialPoster = poster, repeatOne = loopVideo,
                        requestedSpeed = videoSpeed, onPlaybackSpeedChanged = { videoSpeed = it },
                        showAlbumSkipButton = showEpisodeArrows,
                        onPreviousVideo = previousVideo?.let { target ->
                            { playing: Boolean -> navigateVideo(target, playing) }
                        },
                        onNextVideo = nextVideo?.let { target ->
                            { playing: Boolean -> navigateVideo(target, playing) }
                        },
                        startAtBeginning = fromSkipButton,
                        autoplayOnNavigation = fromSkipButton && episodeNavigation?.second == true,
                        onControlsVisibilityChanged = { shown ->
                            if (page == pager.currentPage) chrome = shown
                        },
                        floatingWindowRequest = if (page == pager.currentPage) floatingRequest else 0,
                        floatingHandoffToken = floatingHandoffToken.takeIf { !privateMode && !row.isPrivate && row.id == item.id && row.savedUri == item.savedUri },
                        onFloatingHandoffFinished = { token, state ->
                            if (state != null) {
                                loopVideo = state.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE
                                videoSpeed = state.speed
                            }
                            onFloatingHandoffConsumed(token)
                        },
                        galleryCommand = if (page == pager.currentPage) playerCommand else null,
                        onAudioTrackCountChanged = { count -> if (row.id == current.id) audioTrackCount = count },
                        onPlaybackGestureOwnershipChanged = { owns ->
                            val source = row.id to row.savedUri
                            if (owns && queue.getOrNull(pager.settledPage)?.let { it.id to it.savedUri } == source) {
                                playbackOwner = source
                            } else if (!owns && playbackOwner == source) playbackOwner = null
                        },
                    )
                } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (poster != null) VideoViewerPoster(poster, Modifier.fillMaxSize())
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(48.dp), Color.White)
                }
            }
        // Draw translucent overlays AFTER the pager, so the artwork occupies
        // the same full-screen rectangle whether controls are visible or hidden.
        if (chrome && !fullscreen && !locked) {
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
                        photoAutoRotate = !photoAutoRotate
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
        if (menu) GalleryV10Popup(
            isPhoto = current.mediaType == MediaType.PHOTO,
            repeatOne = loopVideo,
            speed = videoSpeed,
            allowPrivate = !privateMode && current.providerId != "device",
            audioTrackCount = audioTrackCount,
            allowNotes = currentNoteRef != null,
            onDismiss = { menu = false },
            onSpeed = { selected -> videoSpeed = selected; menu = false },
            onAction = { action ->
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
                        "notes" -> if (currentNoteRef != null) noteOpen = true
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
    if (wallpaperChoice) {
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
    photoTool?.let { mode -> PhotoToolsDialog(current, mode) { photoTool = null } }
    if (songSearch) VideoSongSearchDialog(current.savedUri.orEmpty()) { songSearch = false }
    if (chooseFolder) AlertDialog(onDismissRequest = { chooseFolder = false }, title = { Text("Добавить в альбом") },
        text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            TextButton({ mutate { onSetFolder(current.id, null); chooseFolder = false } }) { Text("Без папки") }
            folders.forEach { folder -> TextButton({ mutate { onSetFolder(current.id, folder.id); chooseFolder = false } }) { Text(folder.name) } }
        } }, confirmButton = { TextButton({ chooseFolder = false }) { Text("Закрыть") } })
    if (info) {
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
        AlertDialog(onDismissRequest = { info = false }, title = { Text("Сведения") }, text = {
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
