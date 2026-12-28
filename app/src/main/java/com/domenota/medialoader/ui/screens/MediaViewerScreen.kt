package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.ui.model.displayFileName
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.NumberPicker
import android.widget.ImageView
import com.domenota.medialoader.ui.components.AppNotice
import androidx.annotation.OptIn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Settings as SettingsIcon
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import com.domenota.medialoader.ui.components.NeutralOutlinedButton as OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.domenota.medialoader.ui.components.NeutralTextButton as TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.playback.FloatingVideoService
import com.domenota.medialoader.data.MediaRepository
import com.domenota.medialoader.data.search.FullSongSource
import com.domenota.medialoader.core.recognition.MusicRecognitionResult
import com.domenota.medialoader.ui.components.FullSongSearchDialog
import com.domenota.medialoader.ui.screens.gallery.GalleryVideoChrome
import com.domenota.medialoader.ui.screens.gallery.OutlinedVideoControlIcon
import com.domenota.medialoader.data.editor.VideoScrubPolicy
import com.domenota.medialoader.data.editor.VideoGestureMode
import com.domenota.medialoader.data.editor.VideoGesturePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaViewerScreen(
    item: DownloadEntity,
    onBack: () -> Unit,
    onOpenExternal: (DownloadEntity) -> Unit,
    onShare: (DownloadEntity) -> Unit,
    audioQueue: List<DownloadEntity> = emptyList(),
    photoQueue: List<DownloadEntity> = emptyList(),
    mediaQueue: List<DownloadEntity> = emptyList(),
    onEdit: ((DownloadEntity) -> Unit)? = null,
    trashReadOnly: Boolean = false,
    onRestoreFromTrash: ((DownloadEntity) -> Unit)? = null,
    onDeleteFromTrash: ((DownloadEntity) -> Unit)? = null,
    currentAudioSessionOnly: Boolean = false,
    modernAudioLayout: Boolean = false, audioMetadataRows: List<DownloadEntity> = emptyList(),
    audioBlockedIdentities: Set<String> = emptySet(), audioFavoriteIds: Set<String> = emptySet(),
    onAudioFavorite: ((DownloadEntity) -> Unit)? = null, onEqualizer: (() -> Unit)? = null,
    onAudioCurrentItemChanged: (DownloadEntity) -> Unit = {},
    onAudioRecognize:((DownloadEntity,Long)->Unit)?=null, onPublicAudioToggle:(()->Unit)?=null,
    onSaveAudioQueue: (suspend (String, List<MediaItem>) -> Unit)? = null,
    onEnqueueArtistTracks: (suspend (List<DownloadEntity>) -> Unit)? = null,
    onAudioBookmarkRef: (suspend (MediaItem) -> com.domenota.medialoader.data.library.LibraryMediaRef?)? = null,
    audioBookmarkPermissionEpoch: Long = 0L,
    artistPlaylists:List<com.domenota.medialoader.data.library.MediaPlaylist> = emptyList(),
    onAddArtistTracks:(suspend (String,List<DownloadEntity>)->Unit)?=null,
    onPreviewArtistTrack:(suspend (String,List<DownloadEntity>)->Unit)?=null,
) {
    var selectedId by rememberSaveable(item.id) { mutableStateOf(item.id) }
    val selectedItem = mediaQueue.firstOrNull { it.id == selectedId } ?: item
    val selectedIndex = mediaQueue.indexOfFirst { it.id == selectedItem.id }
    // Fullscreen belongs to the viewer, not an individual episode. Preserve it
    // when SkipNext/SkipPrevious advances to another item in the same queue.
    var videoFullscreen by rememberSaveable { mutableStateOf(false) }
    var videoControlsLocked by rememberSaveable(selectedItem.id) { mutableStateOf(false) }
    var landscapeVideo by rememberSaveable(selectedItem.id) { mutableStateOf(false) }
    var displayedItem by remember(selectedItem.id) { mutableStateOf(selectedItem) }
    var actionMenuOpen by remember(displayedItem.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val view = LocalView.current
    DisposableEffect(selectedItem.id, trashReadOnly, selectedItem.isPrivate, selectedItem.hidden) {
        val session=AppLog.newOperationId("viewer")
        val admitted=!selectedItem.isPrivate&&!selectedItem.hidden
        if(admitted)AppLog.verbose("Viewer","Opened · session=$session · trash=$trashReadOnly · type=${selectedItem.mediaType}")
        onDispose { if(admitted)AppLog.verbose("Viewer","Closed · session=$session") }
    }
    var confirmTrashDelete by remember { mutableStateOf(false) }
    var songSearchOpen by remember(selectedItem.id) { mutableStateOf(false) }
    if (songSearchOpen) com.domenota.medialoader.ui.components.VideoSongSearchDialog(
        displayedItem.savedUri.orEmpty(), onDismiss = { songSearchOpen = false },
    )

    if (confirmTrashDelete) AlertDialog(
        onDismissRequest = { confirmTrashDelete = false },
        title = { Text("Удалить навсегда?") },
        text = { Text("Этот файл нельзя будет восстановить.") },
        confirmButton = {
            TextButton(onClick = {
                confirmTrashDelete = false
                onDeleteFromTrash?.invoke(displayedItem)
            }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmTrashDelete = false }) { Text("Отмена") } },
    )

    DisposableEffect(videoFullscreen, landscapeVideo, activity, view) {
        if (selectedItem.mediaType == MediaType.VIDEO && activity != null) {
            applyFullscreen(
                activity = activity,
                decorView = view,
                fullscreen = videoFullscreen,
                landscapeVideo = landscapeVideo,
            )
        }
        onDispose {
            if (activity != null && videoFullscreen) {
                applyFullscreen(
                    activity = activity,
                    decorView = view,
                    fullscreen = false,
                    landscapeVideo = landscapeVideo,
                )
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (trashReadOnly && !videoFullscreen) Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onRestoreFromTrash?.invoke(displayedItem) },
                        enabled = onRestoreFromTrash != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("Восстановить") }
                    OutlinedButton(
                        onClick = { confirmTrashDelete = true },
                        enabled = onDeleteFromTrash != null,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Удалить") }
                }
            }
        },
        topBar = {
            if (!videoFullscreen && !(modernAudioLayout && selectedItem.mediaType == MediaType.AUDIO)) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Назад",
                                modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
                        }
                        Text(
                            displayFileName(displayedItem),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        if (onEdit != null) {
                            IconButton(onClick = { onEdit(displayedItem) }, modifier = Modifier.size(48.dp)) {
                                Icon(com.domenota.medialoader.ui.components.MediaEditOutline, contentDescription = "Редактировать",
                                    modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        if (!trashReadOnly && !displayedItem.isPrivate) Box {
                            IconButton(onClick = { actionMenuOpen = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = "Действия с файлом",
                                    modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
                            }
                            DropdownMenu(expanded = actionMenuOpen,
                                onDismissRequest = { actionMenuOpen = false }) {
                                if (displayedItem.mediaType == MediaType.VIDEO) DropdownMenuItem(
                                    text = { Text("Найти трек") },
                                    leadingIcon = { Icon(Icons.Outlined.MusicNote, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp)) },
                                    onClick = {
                                        actionMenuOpen = false
                                        songSearchOpen = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Поделиться") },
                                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp)) },
                                    onClick = { actionMenuOpen = false; onShare(displayedItem) },
                                )
                                DropdownMenuItem(
                                    text = { Text("Открыть другим приложением") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp)) },
                                    onClick = { actionMenuOpen = false; onOpenExternal(displayedItem) },
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        val uri = selectedItem.savedUri?.let(Uri::parse)
        if (uri == null) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text("Файл недоступен")
            }
            return@Scaffold
        }

        when (selectedItem.mediaType) {
            MediaType.PHOTO, MediaType.VIDEO -> MediaSwipePages(
                start = item, queue = mediaQueue.ifEmpty { photoQueue },
                onCurrent = { selectedId = it.id; displayedItem = it },
                modifier = Modifier.fillMaxSize().padding(padding),
                onOpenExternal = onOpenExternal, allowExternal = !trashReadOnly,
                onFullscreenChange = { videoFullscreen = it }, onLockedChange = { videoControlsLocked = it },
                onVideoOrientation = { landscapeVideo = it },
            )
            MediaType.AUDIO -> BackgroundAudioPlayer(
                item = selectedItem,
                uri = uri,
                queue = audioQueue,
                onCurrentItemChanged = { displayedItem = it; onAudioCurrentItemChanged(it) },
                modifier = Modifier.fillMaxSize().padding(padding),
                currentSessionOnly = currentAudioSessionOnly,
                libraryLayout = modernAudioLayout, metadataLookup = audioMetadataRows, blockedIdentities = audioBlockedIdentities,
                onBack = onBack, onEqualizer = onEqualizer, favoriteIds = audioFavoriteIds, onFavorite = onAudioFavorite, onEdit = onEdit, onToggle=onPublicAudioToggle.takeUnless{selectedItem.isPrivate}, onRecognize=onAudioRecognize?.takeUnless{trashReadOnly||selectedItem.isPrivate},
                onSaveQueue=onSaveAudioQueue?.takeUnless{trashReadOnly||selectedItem.isPrivate},
                onEnqueueArtistTracks=onEnqueueArtistTracks?.takeUnless{trashReadOnly||selectedItem.isPrivate},
                onBookmarkRef=onAudioBookmarkRef?.takeUnless{trashReadOnly||selectedItem.isPrivate},
                bookmarkPermissionEpoch=audioBookmarkPermissionEpoch,
                artistPlaylists=artistPlaylists,
                onAddArtistTracks=onAddArtistTracks?.takeUnless{trashReadOnly||selectedItem.isPrivate},
                onPreviewArtistTrack=onPreviewArtistTrack?.takeUnless{trashReadOnly||selectedItem.isPrivate},
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
internal fun LocalVideoPlayer(
    itemId: String,
    uri: Uri,
    fullscreen: Boolean,
    controlsLocked: Boolean,
    onControlsLockedChange: (Boolean) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onVideoOrientation: (Boolean) -> Unit,
    onOpenExternal: () -> Unit,
    allowExternal: Boolean = true,
    modifier: Modifier = Modifier,
    galleryPagingEnabled: Boolean = false,
    initialPoster: VideoViewerPosterState? = null,
    repeatOne: Boolean = false,
    requestedSpeed: Float? = null,
    onPlaybackSpeedChanged: (Float) -> Unit = {},
    onPreviousVideo: ((Boolean) -> Unit)? = null,
    onNextVideo: ((Boolean) -> Unit)? = null,
    showAlbumSkipButton: Boolean = false,
    startAtBeginning: Boolean = false,
    autoplayOnNavigation: Boolean = false,
    onControlsVisibilityChanged: ((Boolean) -> Unit)? = null,
    floatingWindowRequest: Int = 0,
    galleryCommand: Pair<Int, String>? = null,
    onAudioTrackCountChanged: (Int) -> Unit = {},
    onPlaybackGestureOwnershipChanged: (Boolean) -> Unit = {},
    floatingHandoffToken: String? = null,
    onFloatingHandoffFinished: (String, com.domenota.medialoader.data.playback.FloatingPlaybackState?) -> Unit = { _, _ -> },
    gallerySelectionSession: String? = null,
    galleryPlaybackOwner: GalleryVideoPlaybackOwner? = null,
    onGalleryRetry: (() -> Unit)? = null,
    onSwipeVideo: ((Int) -> Unit)? = null,
    onSwipePausedMedia: ((Int) -> Unit)? = null,
    galleryInteraction: Long = 0L,
    galleryInteractionActive: Boolean = false,
    galleryModalOpen: Boolean = false,
) {
    val videoStarted = remember(itemId, uri) { android.os.SystemClock.elapsedRealtime() }
    val context = LocalContext.current
    val gestureThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    val playButtonHalfPx = with(LocalDensity.current) { 32.dp.toPx() }
    val previousButtonHalfPx = with(LocalDensity.current) { 24.dp.toPx() }
    val toolbarHalfPx = with(LocalDensity.current) { 20.dp.toPx() }
    var timelineTop by remember { mutableStateOf<Float?>(null) }
    var videoViewportSize by remember { mutableStateOf(IntSize.Zero) }
    var gestureOrigin by remember { mutableStateOf(Offset.Zero) }
    var toolbarCenterY by remember { mutableStateOf<Float?>(null) }
    var nativePlayCenter by remember { mutableStateOf<Offset?>(null) }
    var videoResizeMode by rememberSaveable { mutableStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var forcedAspectRatio by rememberSaveable { mutableStateOf<Float?>(null) }
    var sourceAspectRatio by remember { mutableStateOf(galleryPlaybackOwner?.player?.videoSize?.let {
        VideoPlayerUiPolicy.validAspectRatio(it.width, it.height, it.pixelWidthHeightRatio)
    } ?: 0f) }
    var aspectFeedback by remember { mutableStateOf<String?>(null) }
    var aspectFeedbackRequest by remember { mutableStateOf(0L) }
    var aspectPanelOpen by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(aspectPanelOpen) { aspectPanelOpen = false }
    val aspectModes = listOf(
        "Вписать" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
        "Заполнить с обрезкой" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        "Растянуть" to AspectRatioFrameLayout.RESIZE_MODE_FILL,
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember(context) {
        context.getSharedPreferences("video_playback_positions", Context.MODE_PRIVATE)
    }
    var playbackError by remember(uri) { mutableStateOf<PlaybackException?>(galleryPlaybackOwner?.player?.playerError) }
    var retryGeneration by remember(uri) { mutableStateOf(0) }
    var nativePreviousCenter by remember(uri, retryGeneration) { mutableStateOf<Offset?>(null) }
    var nativeNextCenter by remember(uri, retryGeneration) { mutableStateOf<Offset?>(null) }
    var seekFeedback by remember(uri) { mutableStateOf(SeekFeedbackState()) }
    var adjustmentFeedback by remember(uri) { mutableStateOf<String?>(null) }
    var adjustmentActive by remember(uri) { mutableStateOf(false) }
    var showTimePicker by remember(uri) { mutableStateOf(false) }
    var showPlayerSettings by remember(uri) { mutableStateOf(false) }
    var showGalleryTracks by remember(uri) { mutableStateOf(false) }
    var supportedAudioTrackCount by remember(uri) { mutableStateOf(0) }
    val notifyAudioTrackCount by rememberUpdatedState(onAudioTrackCountChanged)
    val durationContinuity = galleryPlaybackOwner?.duration ?: remember(uri) { VideoDurationContinuity() }
    var playableDurationMs by remember(uri) { mutableStateOf(galleryPlaybackOwner?.player?.duration?.let(durationContinuity::accept) ?: 0L) }
    var isPlaying by remember(uri) { mutableStateOf(galleryPlaybackOwner?.player?.isPlaying == true) }
    var playbackSpeed by remember(uri) { mutableStateOf(galleryPlaybackOwner?.player?.playbackParameters?.speed ?: 1f) }
    val notifySpeedChanged by rememberUpdatedState(onPlaybackSpeedChanged)
    var playbackEnded by remember(uri) { mutableStateOf(galleryPlaybackOwner?.player?.playbackState == Player.STATE_ENDED) }
    var scrubPositionMs by remember(uri) { mutableStateOf<Long?>(null) }
    var chromeVisible by remember(uri) { mutableStateOf(true) }
    var centerHiddenAfterSeek by remember(uri) { mutableStateOf(false) }
    var galleryDisplayedPositionMs by remember(uri) { mutableStateOf(galleryPlaybackOwner?.player?.currentPosition ?: 0L) }
    // Gallery's overlay controls follow the native video-controller visibility
    // so a tap never leaves the Gallery header/footer floating above clean video.
    val notifyControlsVisibility by rememberUpdatedState(onControlsVisibilityChanged)
    LaunchedEffect(chromeVisible, galleryPagingEnabled) {
        if (galleryPagingEnabled) notifyControlsVisibility?.invoke(chromeVisible)
    }
    var unlockVisible by remember(uri) { mutableStateOf(false) }
    var playerView by remember(uri, retryGeneration, galleryPagingEnabled) { mutableStateOf<PlayerView?>(null) }
    var posterView by remember(uri, retryGeneration, galleryPagingEnabled) { mutableStateOf<ImageView?>(null) }
    val poster = initialPoster ?: rememberVideoViewerPoster(itemId, uri, observeResume = false)
    val initialPositionMs = remember(itemId, uri, retryGeneration, startAtBeginning) {
        if (startAtBeginning || floatingHandoffToken?.let { FloatingVideoService.pendingHandoff(it)?.matches(itemId, uri.toString()) } == true) 0L else poster.positionMs
    }
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    DisposableEffect(activity, uri) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness
        onDispose {
            if (originalBrightness != null) activity.window.attributes =
                activity.window.attributes.apply { screenBrightness = originalBrightness }
        }
    }

    val player = galleryPlaybackOwner?.player ?: remember(uri, retryGeneration) {
        createLocalVideoPlayback(context, uri, initialPositionMs, autoplayOnNavigation)
    }
    fun playbackOwnsGestures(): Boolean = VideoGesturePolicy.playbackOwnsGestures(
        player.playWhenReady,
        player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING,
        player.playerError != null,
    )
    var playbackGestureActive by remember(player) { mutableStateOf(playbackOwnsGestures()) }
    val notifyGestureOwnership by rememberUpdatedState(onPlaybackGestureOwnershipChanged)
    val swipeVideo by rememberUpdatedState(onSwipeVideo)
    val swipePausedMedia by rememberUpdatedState(onSwipePausedMedia)
    fun publishGestureOwnership() {
        val owns = playbackOwnsGestures()
        playbackGestureActive = owns
        if (galleryPlaybackOwner == null) notifyGestureOwnership(owns)
    }
    LaunchedEffect(player, playbackGestureActive) {
        if (!playbackGestureActive) scrubPositionMs = null
    }
    val playerSession = remember(player) { Integer.toHexString(System.identityHashCode(player)) }
    DisposableEffect(player) {
        AppLog.i("VideoPlayer", (if (galleryPlaybackOwner == null) "PLAYER_CREATED" else "PLAYER_ATTACHED") + " session=$playerSession source=local" +
            (gallerySelectionSession?.let { " selection=$it" } ?: ""))
        onDispose { AppLog.i("VideoPlayer", "PLAYER_COMPOSE_REMOVED session=$playerSession") }
    }
    val holdSpeed = remember(player) { VideoHoldSpeedSession() }
    var holdSpeedVisible by remember(player) { mutableStateOf(false) }
    fun endHoldSpeed() {
        try {
            holdSpeed.end(player::setPlaybackSpeed)
        } catch (failure: Exception) {
            com.domenota.medialoader.core.logging.AppLog.w("VideoPlayer", "Temporary speed restore failed", failure)
        } finally {
            holdSpeedVisible = false
        }
    }
    fun beginHoldSpeed(): Boolean {
        if (controlsLocked || playbackError != null || playbackEnded ||
            !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
        ) return false
        return try {
            val started = holdSpeed.begin(player.playbackParameters.speed, player.isPlaying,
                player::setPlaybackSpeed)
            if (started) holdSpeedVisible = true
            started
        } catch (failure: Exception) {
            com.domenota.medialoader.core.logging.AppLog.w("VideoPlayer", "Temporary speed start failed", failure)
            false
        }
    }
    LaunchedEffect(player, controlsLocked, fullscreen, videoViewportSize, aspectPanelOpen,
        showTimePicker, showPlayerSettings, showGalleryTracks) {
        endHoldSpeed()
    }
    var renderedFirstFrame by remember(player) { mutableStateOf(false) }
    // The gallery timeline no longer reads geometry or position from the
    // native Media3 controller. Keep one lightweight playback clock instead.
    LaunchedEffect(player, galleryPagingEnabled) {
        if (galleryPagingEnabled) {
            while (true) {
                galleryDisplayedPositionMs = player.currentPosition.coerceAtLeast(0L)
                delay(250L)
            }
        }
    }
    LaunchedEffect(player, repeatOne) {
        player.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(player, requestedSpeed) {
        requestedSpeed?.takeIf { it > 0f }?.let {
            endHoldSpeed()
            player.setPlaybackSpeed(it)
        }
    }
    val notifyFloatingHandoff by rememberUpdatedState(onFloatingHandoffFinished)
    LaunchedEffect(player, floatingHandoffToken) {
        val token = floatingHandoffToken ?: return@LaunchedEffect
        while (FloatingVideoService.pendingHandoff(token)?.matches(itemId, uri.toString()) == true) {
            if (player.playerError != null) break
            if (player.playbackState == Player.STATE_READY) {
                val state = FloatingVideoService.completeHandoff(token, itemId, uri.toString(), player)
                if (state != null) { notifyFloatingHandoff(token, state); return@LaunchedEffect }
                break
            }
            delay(50L)
        }
        FloatingVideoService.cancelHandoff(token)
        notifyFloatingHandoff(token, null)
    }
    fun launchFloatingVideo() {
        if (!allowExternal) return
        try {
            endHoldSpeed()
            val state = com.domenota.medialoader.data.playback.FloatingPlaybackState.capture(player)
            FloatingVideoService.start(context, itemId, uri, state.positionMs, state.play,
                state.repeatMode, state.speed, state.volume)
            player.pause()
            activity?.moveTaskToBack(true)
        } catch (error: Exception) {
            AppLog.e("FloatingVideo", "Could not start floating window", error)
            AppNotice.post(context, "Не удалось открыть всплывающий плеер")
        }
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()) {
        if (FloatingVideoService.canShow(context)) launchFloatingVideo()
        else AppNotice.post(context, "Разреши показ поверх других приложений")
    }
    // Gallery's always-visible PiP icon delegates to the current player.
    LaunchedEffect(floatingWindowRequest) {
        if (galleryPagingEnabled && floatingWindowRequest > 0) {
            if (FloatingVideoService.canShow(context)) launchFloatingVideo()
            else overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")))
        }
    }
    // Settings in the Gallery menu reuse the existing time/aspect commands.
    LaunchedEffect(galleryCommand) {
        when (galleryCommand?.second) {
            "aspect" -> aspectPanelOpen = true
            "time" -> showTimePicker = true
            "tracks" -> if (GalleryAudioTrackPolicy.showSelector(supportedAudioTrackCount)) showGalleryTracks = true
        }
    }


    DisposableEffect(player, lifecycleOwner, itemId) {
        fun updateAudioTracks(tracks: androidx.media3.common.Tracks) {
            supportedAudioTrackCount = GalleryAudioTrackPolicy.availableCount(
                tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                    .map { group -> (0 until group.length).map { group.isTrackSupported(it) } })
            notifyAudioTrackCount(supportedAudioTrackCount)
            if (supportedAudioTrackCount < 2) showGalleryTracks = false
        }
        updateAudioTracks(player.currentTracks)
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { publishGestureOwnership() }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { updateAudioTracks(tracks) }
            override fun onRenderedFirstFrame() {
                if (gallerySelectionSession != null && allowExternal)
                    com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                        com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.VIDEO_FRAME,
                        videoStarted, 1, once = true)
                renderedFirstFrame = true
                posterView?.visibility = android.view.View.GONE
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                AppLog.i("VideoPlayer", "PLAYER_POSITION_DISCONTINUITY session=$playerSession reason=$reason oldMs=${oldPosition.positionMs} newMs=${newPosition.positionMs}")
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackParametersChanged(parameters: androidx.media3.common.PlaybackParameters) {
                // Boost is not a user preference: do not feed 2x back into Gallery's requestedSpeed.
                if (!holdSpeed.active && parameters.speed == player.playbackParameters.speed) {
                    playbackSpeed = parameters.speed
                    notifySpeedChanged(parameters.speed)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) endHoldSpeed()
            }

            override fun onPlayerError(error: PlaybackException) {
                endHoldSpeed()
                AppLog.w("VideoPlayer",
                    "PLAYER_ERROR session=$playerSession code=${error.errorCodeName} state=${player.playbackState} " +
                        "positionMs=${player.currentPosition} durationMs=${player.duration}", error)
                playbackError = error
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                val previous = playableDurationMs
                playableDurationMs = durationContinuity.accept(player.duration)
                AppLog.i("VideoPlayer",
                    "PLAYER_TIMELINE session=$playerSession reason=$reason state=${player.playbackState} " +
                        "reportedMs=${player.duration} confirmedMs=$playableDurationMs previousMs=$previous")
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                VideoPlayerUiPolicy.validAspectRatio(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)?.let { ratio ->
                    sourceAspectRatio = ratio
                    onVideoOrientation(ratio > 1.05f)
                    AppLog.i("VideoPlayer", "PLAYER_VIDEO_SIZE session=$playerSession width=${videoSize.width} height=${videoSize.height} ratio=$ratio")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val reportedDuration = player.duration
                playableDurationMs = durationContinuity.accept(reportedDuration)
                AppLog.i("VideoPlayer",
                    "PLAYER_STATE session=$playerSession state=$playbackState playing=${player.isPlaying} " +
                        "positionMs=${player.currentPosition} reportedMs=$reportedDuration confirmedMs=$playableDurationMs")
                if (playbackState == Player.STATE_ENDED) {
                    endHoldSpeed()
                    playbackEnded = true
                    chromeVisible = true
                    if (galleryPlaybackOwner == null) {
                        com.domenota.medialoader.data.playback.VideoWatchProgress.recordQueued(prefs, itemId, playableDurationMs, playableDurationMs)
                        com.domenota.medialoader.data.playback.VideoWatchProgress.saveResumeQueued(prefs, itemId, null)
                    }
                } else if (playbackState == Player.STATE_READY) {
                    playbackEnded = false
                    if (galleryPlaybackOwner == null) com.domenota.medialoader.data.playback.VideoWatchProgress.recordQueued(
                        prefs, itemId, player.currentPosition, playableDurationMs)
                }
            }
        }
        player.addListener(listener)
        listener.onVideoSizeChanged(player.videoSize)
        publishGestureOwnership()

        fun savePosition() {
            val duration = player.duration
            val position = player.currentPosition.coerceAtLeast(0L)
            com.domenota.medialoader.data.playback.VideoWatchProgress.recordQueued(
                prefs, itemId, position, durationContinuity.accept(duration))
            if (player.playbackState == Player.STATE_ENDED ||
                (duration > 0 && position >= duration - 1_500L)
            ) {
                com.domenota.medialoader.data.playback.VideoWatchProgress.saveResumeQueued(prefs, itemId, null)
            } else if (position > 1_000L) {
                com.domenota.medialoader.data.playback.VideoWatchProgress.saveResumeQueued(prefs, itemId, position)
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> endHoldSpeed()
                Lifecycle.Event.ON_STOP -> {
                    AppLog.i("VideoPlayer", "PLAYER_LIFECYCLE session=$playerSession event=ON_STOP")
                    endHoldSpeed()
                    if (galleryPlaybackOwner == null) { savePosition(); player.pause() }
                }
                Lifecycle.Event.ON_RESUME -> {
                    // Legacy preference must never resume a player on ordinary app navigation.
                    val key = "floating_resume_play_$itemId"
                    if (prefs.contains(key)) prefs.edit().remove(key).apply()
                }
                Lifecycle.Event.ON_DESTROY -> { endHoldSpeed(); if (galleryPlaybackOwner == null) savePosition() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Lazy-page disposal is only a renderer detach. The admitted owner
            // remains alive until the exact selection leaves the route.
            if (galleryPlaybackOwner != null) {
                if (galleryPlaybackOwner.active) {
                    endHoldSpeed()
                    player.removeListener(listener)
                }
            } else {
                AppLog.i("VideoPlayer", "PLAYER_RELEASE session=$playerSession positionMs=${player.currentPosition} state=${player.playbackState}")
                endHoldSpeed()
                savePosition()
                player.removeListener(listener)
                notifyGestureOwnership(false)
                val releaseStarted = android.os.SystemClock.elapsedRealtime()
                var releaseCompleted = false
                try { player.release(); releaseCompleted = true }
                finally { AppLog.i("VideoPlayer", "PLAYER_RELEASE_FINISHED session=$playerSession success=$releaseCompleted durationMs=${android.os.SystemClock.elapsedRealtime()-releaseStarted}") }
            }
        }
    }

    LaunchedEffect(seekFeedback.revision) {
        if (seekFeedback.message != null) {
            val revision = seekFeedback.revision
            delay(750L)
            seekFeedback = seekFeedback.clearIfCurrent(revision)
        }
    }
    LaunchedEffect(adjustmentActive) {
        if (!adjustmentActive && adjustmentFeedback != null) {
            delay(900L)
            adjustmentFeedback = null
        }
    }

    val galleryChromeBlocked = galleryInteractionActive || galleryModalOpen ||
        scrubPositionMs != null || adjustmentActive || holdSpeedVisible ||
        aspectPanelOpen || showTimePicker || showPlayerSettings || showGalleryTracks
    // Native controls are disabled in Gallery. One cancellation-aware timer
    // owns both Compose controls and the parent's common chrome.
    LaunchedEffect(player, galleryPagingEnabled, isPlaying, chromeVisible, controlsLocked,
        galleryChromeBlocked, galleryInteraction, fullscreen, playbackError) {
        if (galleryPagingEnabled && VideoPlayerUiPolicy.shouldAutoHideGalleryChrome(
                isPlaying, chromeVisible, controlsLocked, galleryChromeBlocked, playbackError != null)) {
            delay(VideoPlayerUiPolicy.NATIVE_CONTROLLER_TIMEOUT_MS.toLong())
            chromeVisible = false
            AppLog.d("VideoPlayer", "GALLERY_CHROME_AUTO_HIDE session=$playerSession")
        }
    }
    LaunchedEffect(player, galleryPagingEnabled, isPlaying, controlsLocked, playbackError) {
        if (galleryPagingEnabled && !controlsLocked && (!isPlaying || playbackError != null)) {
            chromeVisible = true
            centerHiddenAfterSeek = false
        }
    }
    LaunchedEffect(fullscreen, controlsLocked, playerView, galleryPagingEnabled) {
        if (!galleryPagingEnabled) {
            if (controlsLocked) playerView?.hideController()
            else playerView?.showController()
        }
    }
    LaunchedEffect(controlsLocked) {
        // Keep the unlock affordance visible immediately after locking.
        // A subsequent tap on the locked video can reveal it again.
        unlockVisible = controlsLocked
    }
    LaunchedEffect(unlockVisible, controlsLocked) {
        if (controlsLocked && unlockVisible) {
            delay(3_000L)
            unlockVisible = false
        }
    }

    fun seekBy(deltaMs: Long) {
        if (controlsLocked || player.playerError != null ||
            !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) ||
            !player.isCurrentMediaItemSeekable) return
        val last = player.duration.takeIf { it > 0L } ?: playableDurationMs
        val target = VideoPlayerUiPolicy.doubleTapSeekTarget(player.currentPosition, last, deltaMs) ?: return
        player.seekTo(target)
        if (galleryPagingEnabled) galleryDisplayedPositionMs = target
        seekFeedback = seekFeedback.show(deltaMs)
    }

    fun toggleChrome() {
        if (controlsLocked) {
            unlockVisible = VideoLockVisibility.afterCanvasTap(unlockVisible)
            return
        }
        if (centerHiddenAfterSeek && scrubPositionMs == null) {
            centerHiddenAfterSeek = false
            chromeVisible = true
            if (!galleryPagingEnabled) playerView?.showController()
            return
        }
        if (galleryPagingEnabled) {
            chromeVisible = !chromeVisible
        } else {
            playerView?.let { view ->
                if (view.isControllerFullyVisible) view.hideController() else view.showController()
            }
        }
    }

    if (showTimePicker) GoToTimeDialog(
        durationMs = playableDurationMs,
        positionMs = player.currentPosition,
        onDismiss = { showTimePicker = false },
        onSeek = { player.seekTo(it); showTimePicker = false },
    )
    // Media3 remains the playback engine; its track information is rendered
    // as Compose options, without bringing back the overlapping native UI.
    if (showGalleryTracks && GalleryAudioTrackPolicy.showSelector(supportedAudioTrackCount)) AlertDialog(
        onDismissRequest = { showGalleryTracks = false },
        title = { Text("Звуковые дорожки") },
        text = {
            val groups = player.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (groups.isEmpty()) {
                    Text("В этом видео доступна только встроенная звуковая дорожка")
                } else {
                    TextButton(onClick = {
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
                        showGalleryTracks = false
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("Автоматический выбор")
                    }
                    groups.forEach { group ->
                        (0 until group.length).forEach { index ->
                            if (group.isTrackSupported(index)) {
                                val format = group.getTrackFormat(index)
                                val language = format.language?.takeUnless { it == "und" }
                                val title = audioTrackDescription(
                                    format.label, language, format.codecs, format.channelCount,
                                    groups.takeWhile { it !== group }.sumOf { g ->
                                        (0 until g.length).count { g.isTrackSupported(it) }
                                    } + (0..index).count { group.isTrackSupported(it) },
                                )
                                val selected = group.isTrackSelected(index)
                                TextButton(onClick = {
                                    player.trackSelectionParameters = player.trackSelectionParameters
                                        .buildUpon().setOverrideForType(
                                            TrackSelectionOverride(group.mediaTrackGroup, index)
                                        ).build()
                                    showGalleryTracks = false
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (selected) "✓ $title" else title)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { showGalleryTracks = false }) { Text("Закрыть") }
        },
    )
    if (!galleryPagingEnabled && showPlayerSettings) AlertDialog(
        onDismissRequest = { showPlayerSettings = false },
        title = { Text("Настройки плеера") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            TextButton(onClick = {
                showPlayerSettings = false
                showTimePicker = true
            }, enabled = playableDurationMs > 0L) {
                Icon(Icons.Rounded.AccessTime, contentDescription = null)
                Text("  Перейти ко времени")
            }
            TextButton(onClick = {
                showPlayerSettings = false
                playerView?.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)
                    ?.performClick()
            }) { Text("Настройки дорожек") }
        } },
        confirmButton = { TextButton(onClick = { showPlayerSettings = false }) {
            Text("Закрыть")
        } },
    )

    Box(
        modifier = modifier.background(androidx.compose.ui.graphics.Color.Black)
            .onSizeChanged { videoViewportSize = it },
        contentAlignment = Alignment.Center,
    ) {
        // A change of presentation must never reuse a native-controller hierarchy.
        key(galleryPagingEnabled) {
            AndroidView(
                factory = { viewContext ->
                    createLocalVideoPlayerView(viewContext, galleryPagingEnabled).apply {
                        playerView = this
                        if (!galleryPagingEnabled) {
                            setControllerAnimationEnabled(false)
                            useController = !controlsLocked
                            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                                if (!galleryPagingEnabled) chromeVisible = visibility == android.view.View.VISIBLE
                            })
                            setControllerShowTimeoutMs(VideoPlayerUiPolicy.NATIVE_CONTROLLER_TIMEOUT_MS)
                            setShowRewindButton(false)
                            setShowFastForwardButton(false)
                            setShowPreviousButton(true)
                            setShowNextButton(showAlbumSkipButton)
                            // A one-item Media3 queue may DISABLE its previous button.
                            // Keep the existing native slot but provide our own active
                            // Compose control aligned over it.
                            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_prev)
                                ?.apply { scaleX = 0f; scaleY = 0f }
                            if (showAlbumSkipButton) findViewById<android.view.View>(androidx.media3.ui.R.id.exo_next)
                                ?.apply { scaleX = 0f; scaleY = 0f }
                            // Media3 restores the native button's alpha when playback state changes.
                            // Keep its layout slot for adjacent buttons, but draw only our Compose icon.
                            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_play_pause)
                                ?.apply { scaleX = 0f; scaleY = 0f }
                            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_settings)
                                ?.visibility = android.view.View.GONE
                            findViewById<android.view.View>(androidx.media3.ui.R.id.exo_controller)
                                ?.setPadding(0, 0, 0, 0)
                            viewTreeObserver.addOnGlobalLayoutListener {
                                fun centerInPlayer(child: android.view.View): Offset {
                                    var x = child.width / 2f
                                    var y = child.height / 2f
                                    var node: android.view.View? = child
                                    while (node != null && node !== this) {
                                        x += node.left - node.scrollX
                                        y += node.top - node.scrollY
                                        node = node.parent as? android.view.View
                                    }
                                    return Offset(x, y)
                                }
                                findViewById<android.view.View>(androidx.media3.ui.R.id.exo_progress)
                                    ?.takeIf { it.height > 0 }?.let {
                                        timelineTop = centerInPlayer(it).y - it.height / 2f
                                    }
                                findViewById<android.view.View>(androidx.media3.ui.R.id.exo_position)
                                    ?.takeIf { it.height > 0 }?.let { toolbarCenterY = centerInPlayer(it).y }
                                findViewById<android.view.View>(androidx.media3.ui.R.id.exo_prev)
                                    ?.takeIf { it.width > 0 && it.height > 0 }?.let {
                                        nativePreviousCenter = centerInPlayer(it)
                                    }
                                if (showAlbumSkipButton) findViewById<android.view.View>(androidx.media3.ui.R.id.exo_next)
                                    ?.takeIf { it.width > 0 && it.height > 0 }?.let {
                                        nativeNextCenter = centerInPlayer(it)
                                    }
                                val button = findViewById<android.view.View>(androidx.media3.ui.R.id.exo_play_pause)
                                if (button != null && button.width > 0) {
                                    var x = button.width / 2f
                                    var y = button.height / 2f
                                    var node: android.view.View? = button
                                    while (node != null && node !== this) {
                                        x += node.left - node.scrollX
                                        y += node.top - node.scrollY
                                        node = node.parent as? android.view.View
                                    }
                                    nativePlayCenter = Offset(x, y)
                                }
                            }
                        }
                        // The gallery layout contains no PlayerControlView at all.
                        // Native-only setters above require one in Media3 1.9.0.
                        resizeMode = videoResizeMode
                        this.player = player
                        AppLog.i("VideoPlayer", "PLAYER_VIEW_CREATED session=$playerSession view=${System.identityHashCode(this)}")
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setBackgroundColor(android.graphics.Color.BLACK)
                        // Keep a matching frame above the video surface until a real frame is drawn.
                        // PlayerView's overlay is below its controller, so controls remain usable.
                        overlayFrameLayout?.addView(ImageView(viewContext).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setBackgroundColor(android.graphics.Color.BLACK)
                            setImageBitmap(poster.bitmap)
                            visibility = if (renderedFirstFrame) android.view.View.GONE else android.view.View.VISIBLE
                            posterView = this
                        }, android.widget.FrameLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        ))
                    }
                },
                update = {
                    if (!galleryPagingEnabled) {
                        it.useController = !controlsLocked
                        it.setControllerShowTimeoutMs(VideoPlayerUiPolicy.NATIVE_CONTROLLER_TIMEOUT_MS)
                    }
                    if(it.player !== player)it.player = player
                    if(it.resizeMode != videoResizeMode)it.resizeMode = videoResizeMode
                    // Never overwrite Media3's content frame with an unknown/zero aspect.
                    val ratio = (forcedAspectRatio ?: sourceAspectRatio).takeIf { value -> value.isFinite() && value > 0f }
                    if (ratio != null) it.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
                        ?.setAspectRatio(ratio)
                    posterView?.apply {
                        if (renderedFirstFrame) {
                            if (visibility != android.view.View.GONE) visibility = android.view.View.GONE
                            if (drawable != null) setImageDrawable(null)
                        } else {
                            if ((drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== poster.bitmap)
                                setImageBitmap(poster.bitmap)
                            visibility = android.view.View.VISIBLE
                        }
                    }
                },
                onRelease = {
                    AppLog.i("VideoPlayer", "PLAYER_VIEW_RELEASED session=$playerSession view=${System.identityHashCode(it)}")
                    it.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Touches above the timeline control chrome; the timeline remains native and draggable.
        if (!controlsLocked) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .fillMaxHeight(if (galleryPagingEnabled) 1f else if (chromeVisible && videoViewportSize.height > 0)
                    ((timelineTop ?: (videoViewportSize.height * 0.60f)) /
                        videoViewportSize.height).coerceIn(0f, 1f) else 1f)
                .pointerInput(Unit) {
                    // Observe the first touch before drag slop, without consuming native taps.
                    awaitEachGesture {
                        gestureOrigin = awaitFirstDown(requireUnconsumed = false,
                            pass = PointerEventPass.Initial).position
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }
                .pointerInput(player, playableDurationMs, activity, audioManager, gestureThresholdPx, videoViewportSize, galleryPagingEnabled, fullscreen, playbackGestureActive) {
                    // Gallery horizontal gestures use a separate playback-gated overlay in either orientation.
                    if (galleryPagingEnabled) {
                        var mode = VideoGestureMode.NONE
                        var distance = 0f
                        var levelAtStart = 0f
                        detectVerticalDragGestures(
                            onDragStart = { mode = VideoGestureMode.NONE; distance = 0f },
                            onVerticalDrag = { change, amount ->
                                // A successful long hold already owns this pointer until release.
                                if (!holdSpeed.active) {
                                distance += amount
                                if (mode == VideoGestureMode.NONE) {
                                    mode = VideoGesturePolicy.intentionalMode(gestureOrigin.x, 0f, distance,
                                        size.width.toFloat(), gestureThresholdPx, gestureOrigin.y, videoViewportSize.height.toFloat())
                                    levelAtStart = when (mode) {
                                        VideoGestureMode.BRIGHTNESS -> activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
                                            ?: runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(.5f)
                                        VideoGestureMode.VOLUME -> audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                                            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        else -> 0f
                                    }
                                    adjustmentActive = mode != VideoGestureMode.NONE
                                }
                                val level = VideoGesturePolicy.guardedLevel(levelAtStart, distance, size.height.toFloat())
                                when (mode) {
                                    VideoGestureMode.BRIGHTNESS -> {
                                        activity?.window?.let { window -> window.attributes = window.attributes.apply { screenBrightness = level.coerceAtLeast(.02f) } }
                                        adjustmentFeedback = "Яркость ${(level * 100).toInt()}%"
                                    }
                                    VideoGestureMode.VOLUME -> {
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).toInt().coerceIn(0, max), 0)
                                        adjustmentFeedback = "Громкость ${(level * 100).toInt()}%"
                                    }
                                    else -> Unit
                                }
                                if (mode != VideoGestureMode.NONE) change.consume()
                                }
                            }, onDragEnd = { adjustmentActive = false }, onDragCancel = { adjustmentActive = false })
                        return@pointerInput
                    }
                    var gestureMode = VideoGestureMode.NONE
                    var startX = 0f
                    var startY = 0f
                    var horizontalDistance = 0f
                    var scrubStartMs = 0L
                    var verticalDistance = 0f
                    var totalX = 0f
                    var totalY = 0f
                    var startLevel = 0f
                    detectDragGestures(
                        onDragStart = { start ->
                            gestureMode = VideoGestureMode.NONE
                            startX = gestureOrigin.x
                            startY = gestureOrigin.y
                            horizontalDistance = 0f
                            verticalDistance = 0f
                            totalX = 0f
                            totalY = 0f
                        },
                        onDrag = { change, dragAmount ->
                            // If holding already enabled ×2, any subsequent movement
                            // stays inside the hold gesture. No scrub/brightness/volume.
                            if (!holdSpeed.active) {
                            totalX = change.position.x - startX
                            totalY += dragAmount.y
                            if (gestureMode == VideoGestureMode.NONE) {
                                gestureMode = VideoGesturePolicy.intentionalMode(startX,
                                    totalX, totalY, size.width.toFloat(), gestureThresholdPx, startY, videoViewportSize.height.toFloat())
                                when (gestureMode) {
                                    VideoGestureMode.SEEK -> {
                                        if (playbackOwnsGestures() && playableDurationMs > 0L) {
                                            chromeVisible = true
                                            centerHiddenAfterSeek = true
                                            scrubStartMs = player.currentPosition.coerceAtLeast(0L)
                                            scrubPositionMs = scrubStartMs
                                            horizontalDistance = totalX
                                            if (!galleryPagingEnabled) playerView?.showController()
                                        }
                                    }
                                    VideoGestureMode.BRIGHTNESS -> {
                                        startLevel = activity?.window?.attributes?.screenBrightness
                                            ?.takeIf { it >= 0f } ?: runCatching {
                                                Settings.System.getInt(context.contentResolver,
                                                    Settings.System.SCREEN_BRIGHTNESS) / 255f
                                            }.getOrDefault(0.5f)
                                        adjustmentActive = true
                                    }
                                    VideoGestureMode.VOLUME -> {
                                        val maxVolume = audioManager.getStreamMaxVolume(
                                            AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        startLevel = audioManager.getStreamVolume(
                                            AudioManager.STREAM_MUSIC).toFloat() / maxVolume
                                        adjustmentActive = true
                                    }
                                    VideoGestureMode.NONE -> Unit
                                }
                            }
                            when (gestureMode) {
                                VideoGestureMode.SEEK -> if (playbackOwnsGestures() && scrubPositionMs != null && playableDurationMs > 0L) {
                                    horizontalDistance = totalX
                                    val target = VideoScrubPolicy.target(scrubStartMs,
                                        horizontalDistance, size.width, playableDurationMs)
                                    scrubPositionMs = target
                                    if (!galleryPagingEnabled) playerView?.showController()
                                }
                                VideoGestureMode.BRIGHTNESS -> {
                                    verticalDistance = totalY
                                    val level = VideoGesturePolicy.guardedLevel(startLevel,
                                        verticalDistance, size.height.toFloat())
                                    activity?.window?.let { window ->
                                        window.attributes = window.attributes.apply {
                                            screenBrightness = level.coerceAtLeast(0.02f)
                                        }
                                    }
                                    adjustmentFeedback = "Яркость ${((level * 100).toInt())}%"
                                }
                                VideoGestureMode.VOLUME -> {
                                    verticalDistance = totalY
                                    val level = VideoGesturePolicy.guardedLevel(startLevel,
                                        verticalDistance, size.height.toFloat())
                                    val maxVolume = audioManager.getStreamMaxVolume(
                                        AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC,
                                        (level * maxVolume).toInt().coerceIn(0, maxVolume), 0)
                                    adjustmentFeedback = "Громкость ${((level * 100).toInt())}%"
                                }
                                VideoGestureMode.NONE -> Unit
                            }
                            change.consume()
                            }
                        },
                        onDragEnd = {
                            if (gestureMode == VideoGestureMode.SEEK && scrubPositionMs != null && playbackOwnsGestures()) {
                                player.seekTo(requireNotNull(scrubPositionMs))
                            }
                            scrubPositionMs = null
                            adjustmentActive = false
                        },
                        onDragCancel = {
                            scrubPositionMs = null
                            adjustmentActive = false
                        },
                    )
                }
                .pointerInput(player, controlsLocked, fullscreen, videoViewportSize, lifecycleOwner) {
                    detectVideoCanvasTaps(
                        onTap = { toggleChrome() },
                        onDoubleTap = { tap ->
                            when {
                                controlsLocked -> unlockVisible = VideoLockVisibility.afterCanvasTap(unlockVisible)
                                else -> {
                                    val delta = VideoPlayerUiPolicy.doubleTapSeekDelta(tap.x, size.width)
                                    if (delta != null) seekBy(delta) else toggleChrome()
                                }
                            }
                        },
                        // Bind both callbacks to this exact player, never a newly opened video.
                        onHoldStart = { beginHoldSpeed() },
                        onHoldEnd = { endHoldSpeed() },
                    )
                }) {
                // The stable video layer sits outside the lazy pager.
                // Paused swipes request adjacent media; playing keeps seek/video switch.
                if (galleryPagingEnabled && (playbackGestureActive || onSwipePausedMedia != null)) Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxSize()
                        .pointerInput(player, playableDurationMs, playbackGestureActive, videoViewportSize) {
                            var distanceX = 0f
                            var distanceY = 0f
                            var scrubStartMs = 0L
                            var pausedGesture = false
                            var mode = com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    distanceX = 0f
                                    distanceY = 0f
                                    pausedGesture = !playbackOwnsGestures() && !holdSpeed.active && swipePausedMedia != null
                                    mode = if (playbackOwnsGestures() && !holdSpeed.active)
                                        VideoGesturePolicy.galleryHorizontalMode(gestureOrigin.y, size.height.toFloat(), swipeVideo != null)
                                    else com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE
                                    if (mode == com.domenota.medialoader.data.editor.GalleryHorizontalMode.SEEK && playableDurationMs <= 0L)
                                        mode = com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE
                                    if (mode == com.domenota.medialoader.data.editor.GalleryHorizontalMode.SEEK) {
                                        centerHiddenAfterSeek = true
                                        scrubStartMs = player.currentPosition.coerceAtLeast(0L)
                                        scrubPositionMs = scrubStartMs
                                        chromeVisible = true
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    if (holdSpeed.active) change.consume()
                                    else if (pausedGesture && !playbackOwnsGestures()) {
                                        distanceX = change.position.x - gestureOrigin.x
                                        distanceY = change.position.y - gestureOrigin.y
                                        change.consume()
                                    } else if (playbackOwnsGestures() && mode != com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE) {
                                        distanceX = change.position.x - gestureOrigin.x
                                        distanceY = change.position.y - gestureOrigin.y
                                        if (mode == com.domenota.medialoader.data.editor.GalleryHorizontalMode.SEEK)
                                            scrubPositionMs = VideoScrubPolicy.target(scrubStartMs, distanceX, size.width, playableDurationMs)
                                        change.consume()
                                    }
                                },
                                onDragEnd = {
                                    if (pausedGesture && !holdSpeed.active && !playbackOwnsGestures())
                                        VideoGesturePolicy.gallerySwipeDirection(distanceX, size.width.toFloat(), gestureThresholdPx, distanceY)?.let { swipePausedMedia?.invoke(it) }
                                    else if (!holdSpeed.active && playbackOwnsGestures()) when (mode) {
                                        com.domenota.medialoader.data.editor.GalleryHorizontalMode.SEEK -> {
                                            val target = VideoScrubPolicy.target(scrubStartMs, distanceX, size.width, playableDurationMs)
                                            player.seekTo(target)
                                            galleryDisplayedPositionMs = target
                                        }
                                        com.domenota.medialoader.data.editor.GalleryHorizontalMode.SWITCH_VIDEO ->
                                            VideoGesturePolicy.gallerySwipeDirection(distanceX, size.width.toFloat(), gestureThresholdPx, distanceY)?.let { swipeVideo?.invoke(it) }
                                        else -> Unit
                                    }
                                    mode = com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE
                                    scrubPositionMs = null
                                },
                                onDragCancel = {
                                    mode = com.domenota.medialoader.data.editor.GalleryHorizontalMode.NONE
                                    scrubPositionMs = null
                                },
                            )
                        },
                )
            }
        }
        if (galleryPagingEnabled && controlsLocked) {
            // Each ordinary tap toggles visibility only. Locked playback stays
            // untouched; the lock icon itself remains a separate click target.
            // Auto-hide still applies after the last show when idle.
            Box(
                Modifier.fillMaxSize().pointerInput(controlsLocked) {
                    detectTapGestures(onTap = { unlockVisible = VideoLockVisibility.afterCanvasTap(unlockVisible) })
                },
            )
        }
        // Previous follows the usual music-player rule: >3s restarts the episode;
        // pressing again near the beginning opens the preceding video in the album.
        if (!galleryPagingEnabled && !controlsLocked && chromeVisible && !centerHiddenAfterSeek && scrubPositionMs == null && nativePreviousCenter != null) IconButton(
            onClick = {
                when (VideoPlayerUiPolicy.previousAction(player.currentPosition, onPreviousVideo != null)) {
                    VideoPlayerUiPolicy.PreviousAction.OPEN_PREVIOUS ->
                        onPreviousVideo?.invoke(player.playWhenReady)
                    VideoPlayerUiPolicy.PreviousAction.RESTART -> {
                        if (player.playbackState == Player.STATE_ENDED) player.pause()
                        player.seekTo(0L)
                        playbackEnded = false
                        com.domenota.medialoader.data.playback.VideoWatchProgress.saveResume(prefs, itemId, null)
                        com.domenota.medialoader.data.playback.VideoWatchProgress.record(prefs, itemId, 0L, playableDurationMs)
                    }
                }
            },
            modifier = Modifier.align(Alignment.TopStart)
                .offset { IntOffset(
                    (nativePreviousCenter!!.x - previousButtonHalfPx).toInt(),
                    (nativePreviousCenter!!.y - previousButtonHalfPx).toInt(),
                ) }.size(48.dp),
        ) {
            OutlinedVideoControlIcon(Icons.Rounded.SkipPrevious,
                contentDescription = if (onPreviousVideo == null) "К началу видео"
                    else "К началу или предыдущему видео",
                modifier = Modifier.size(30.dp))
        }
        val nextControlCenter = nativeNextCenter ?: nativePlayCenter?.let {
            Offset(it.x + with(LocalDensity.current) { 48.dp.toPx() }, it.y)
        }
        if (!galleryPagingEnabled && !controlsLocked && chromeVisible && !centerHiddenAfterSeek && scrubPositionMs == null && showAlbumSkipButton && nextControlCenter != null) IconButton(
            onClick = { onNextVideo?.invoke(player.playWhenReady) },
            enabled = onNextVideo != null,
            modifier = Modifier.align(Alignment.TopStart)
                .offset { IntOffset(
                    (nextControlCenter.x - previousButtonHalfPx).toInt(),
                    (nextControlCenter.y - previousButtonHalfPx).toInt(),
                ) }.size(48.dp),
        ) {
            OutlinedVideoControlIcon(Icons.Rounded.SkipNext, contentDescription = "Следующее видео",
                opacity = if (onNextVideo != null) 1f else .4f,
                modifier = Modifier.size(30.dp))
        }
        if (!galleryPagingEnabled && !controlsLocked && chromeVisible && !centerHiddenAfterSeek && scrubPositionMs == null) IconButton(
            onClick = {
                if (playbackOwnsGestures()) {
                    player.pause()
                } else {
                    if (VideoPlayerUiPolicy.shouldRestartFromBeginning(playbackEnded)) {
                        player.seekTo(0L)
                        playbackEnded = false
                    }
                    player.play()
                }
            },
            modifier = if (nativePlayCenter != null) Modifier.align(Alignment.TopStart)
                .offset { IntOffset((nativePlayCenter!!.x - playButtonHalfPx).toInt(),
                    (nativePlayCenter!!.y - playButtonHalfPx).toInt()) }.size(64.dp)
            else Modifier.align(Alignment.Center).size(64.dp),
        ) {
            OutlinedVideoControlIcon(if (playbackGestureActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playbackGestureActive) "Пауза" else "Воспроизвести",
                modifier = Modifier.size(36.dp))
        }
        if (!controlsLocked) scrubPositionMs?.let { position ->
            Text("${formatVideoTime(position)} / ${formatVideoTime(playableDurationMs)}",
                color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Center).background(
                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f),
                    MaterialTheme.shapes.medium).padding(10.dp))
        }
        if (!controlsLocked) seekFeedback.message?.let { feedback ->
            Text(feedback, color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.Center).background(
                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.65f),
                    MaterialTheme.shapes.medium).padding(10.dp))
        }
        if (!controlsLocked) adjustmentFeedback?.let { feedback ->
            Text(feedback, color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.Center).background(
                    androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.65f),
                    MaterialTheme.shapes.medium).padding(10.dp))
        }

        if (!galleryPagingEnabled && !controlsLocked && chromeVisible) Row(
            modifier = Modifier.align(Alignment.TopEnd).offset {
                IntOffset(0, ((toolbarCenterY ?: toolbarHalfPx) - toolbarHalfPx).toInt())
            }.padding(end = 8.dp).height(40.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).pointerInput(videoResizeMode, forcedAspectRatio) {
                detectTapGestures(
                    onLongPress = { aspectPanelOpen = true },
                    onTap = {
                        val current = aspectModes.indexOfFirst { it.second == videoResizeMode }
                        val next = aspectModes[if (forcedAspectRatio != null) 0 else (current + 1) % aspectModes.size]
                        forcedAspectRatio = null
                        videoResizeMode = next.second
                        aspectFeedback = next.first
                        aspectFeedbackRequest++
                    },
                )
            }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.AspectRatio, contentDescription = "Соотношение сторон. Удерживай для списка",
                    tint = androidx.compose.ui.graphics.Color.White)
            }
            IconButton(onClick = {
                endHoldSpeed()
                player.setPlaybackSpeed(VideoPlayerUiPolicy.nextPlaybackSpeed(player.playbackParameters.speed))
            }, modifier = Modifier.size(40.dp)) {
                Text("${playbackSpeed}×",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.labelMedium)
            }
            if (allowExternal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) IconButton(onClick = {
                if (FloatingVideoService.canShow(context)) launchFloatingVideo()
                else overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")))
            }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "Всплывающий плеер",
                    tint = androidx.compose.ui.graphics.Color.White)
            }
            IconButton(onClick = { showPlayerSettings = true }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.SettingsIcon, contentDescription = "Настройки плеера",
                    tint = androidx.compose.ui.graphics.Color.White)
            }
            IconButton(onClick = { onFullscreenChange(!fullscreen) }, modifier = Modifier.size(40.dp)) {
                Icon(if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = if (fullscreen) "В обычный режим" else "На весь экран",
                    tint = androidx.compose.ui.graphics.Color.White)
            }
        }

        if (galleryPagingEnabled) {
            GalleryVideoChrome(
                visible = chromeVisible,
                locked = controlsLocked,
                unlockVisible = unlockVisible,
                playing = playbackGestureActive,
                positionMs = scrubPositionMs ?: galleryDisplayedPositionMs,
                centerControlsVisible = !centerHiddenAfterSeek && scrubPositionMs == null,
                durationMs = playableDurationMs,
                hasPrevious = onPreviousVideo != null,
                hasNext = onNextVideo != null,
                onPlayPause = {
                    if (playbackOwnsGestures()) player.pause() else {
                        if (VideoPlayerUiPolicy.shouldRestartFromBeginning(playbackEnded)) {
                            player.seekTo(0L)
                            playbackEnded = false
                        }
                        player.play()
                    }
                },
                onPrevious = {
                    if (player.currentPosition > 3_000L || onPreviousVideo == null) {
                        player.seekTo(0L)
                        playbackEnded = false
                    } else onPreviousVideo.invoke(player.playWhenReady)
                },
                onNext = { onNextVideo?.invoke(player.playWhenReady) },
                onSeekTo = { position ->
                    if (playableDurationMs > 0L) {
                        val target = position.coerceIn(0L, playableDurationMs)
                        player.seekTo(target)
                        galleryDisplayedPositionMs = target
                    }
                },
                onLockChange = { next ->
                    // On lock, show a real unlock target immediately; on
                    // unlock, restore the ordinary player controls.
                    unlockVisible = next
                    if (!next) { chromeVisible = true; centerHiddenAfterSeek = false }
                    onControlsLockedChange(next)
                },
            )
        }
        if (!controlsLocked && holdSpeedVisible) Row(
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                .padding(top = if (galleryPagingEnabled && chromeVisible && !fullscreen) 60.dp else 12.dp)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.72f),
                    MaterialTheme.shapes.extraLarge).padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.FastForward, null, tint = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.size(18.dp))
            Text("2×", color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.labelLarge)
        }
        if (!controlsLocked) VideoFormatNotice(aspectFeedback, aspectFeedbackRequest,
            Modifier.align(Alignment.Center).offset(y = (-64).dp))
        if (!galleryPagingEnabled && !controlsLocked && chromeVisible) IconButton(onClick = { onControlsLockedChange(true) },
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(48.dp)) {
            Icon(Icons.Rounded.LockOpen, contentDescription = "Заблокировать управление",
                tint = androidx.compose.ui.graphics.Color.White)
        }
        if (!galleryPagingEnabled && controlsLocked) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var tapped = true
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size != 1) tapped = false
                        event.changes.forEach { change ->
                            if ((change.position - down.position).getDistance() >
                                viewConfiguration.touchSlop) tapped = false
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    if (tapped) unlockVisible = VideoLockVisibility.afterCanvasTap(unlockVisible)
                }
            })
            if (unlockVisible) IconButton(onClick = { onControlsLockedChange(false) },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(48.dp)) {
                Icon(Icons.Rounded.Lock, contentDescription = "Разблокировать управление",
                    tint = androidx.compose.ui.graphics.Color.White)
            }
        }

        if (aspectPanelOpen) Box(Modifier.fillMaxSize().clickable { aspectPanelOpen = false })
        androidx.compose.animation.AnimatedVisibility(
            visible = aspectPanelOpen,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = androidx.compose.animation.slideInHorizontally { it },
            exit = androidx.compose.animation.slideOutHorizontally { it },
        ) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                modifier = Modifier.fillMaxHeight().width(260.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text("Соотношение сторон", style = MaterialTheme.typography.titleMedium)
                    aspectModes.forEach { (label, mode) ->
                        TextButton(onClick = {
                            forcedAspectRatio = null
                            videoResizeMode = mode
                            aspectFeedback = label
                            aspectFeedbackRequest++
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (forcedAspectRatio == null && videoResizeMode == mode) "✓ $label" else label)
                        }
                    }
                    listOf("16:9" to 16f / 9, "4:3" to 4f / 3, "16:10" to 1.6f,
                        "2:1" to 2f, "2.21:1" to 2.21f, "2.35:1" to 2.35f,
                        "2.39:1" to 2.39f, "5:4" to 1.25f).forEach { (label, ratio) ->
                        TextButton(onClick = {
                            forcedAspectRatio = ratio
                            videoResizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            aspectFeedback = label
                            aspectFeedbackRequest++
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (forcedAspectRatio == ratio) "✓ $label" else label)
                        }
                    }
                    TextButton(onClick = { aspectPanelOpen = false }, modifier = Modifier.fillMaxWidth()) {
                        Text("Закрыть")
                    }
                }
            }
        }

        playbackError?.let { error ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(28.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        MaterialTheme.shapes.large,
                    )
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    playbackErrorText(error),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (allowExternal) "Файл можно открыть установленным на устройстве проигрывателем." else "Попробуй открыть файл заново.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (allowExternal) Button(
                    onClick = onOpenExternal,
                    modifier = Modifier.padding(top = 16.dp),
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null)
                    Text("  Открыть другим приложением")
                }
                TextButton(
                    onClick = {
                        playbackError = null
                        if (onGalleryRetry != null) onGalleryRetry() else retryGeneration++
                    },
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text("  Повторить")
                }
            }
        }
    }
}

private fun playbackErrorText(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED ->
        "Этот формат или кодек пока не поддерживается встроенным проигрывателем"
    else -> "Не удалось воспроизвести видео"
}

private fun formatVideoTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1000L
    val minutes = seconds / 60L
    return if (minutes >= 60L) "%d:%02d:%02d".format(minutes / 60L, minutes % 60L, seconds % 60L)
    else "%d:%02d".format(minutes, seconds % 60L)
}

@Composable
private fun GoToTimeDialog(durationMs: Long, positionMs: Long, onDismiss: () -> Unit,
    onSeek: (Long) -> Unit) {
    val limit = (durationMs / 1000L).coerceAtLeast(0L)
    val initial = (positionMs / 1000L).coerceIn(0L, limit)
    var hours by remember(durationMs) { mutableStateOf((initial / 3600L).toInt()) }
    var minutes by remember(durationMs) { mutableStateOf(((initial / 60L) % 60L).toInt()) }
    var seconds by remember(durationMs) { mutableStateOf((initial % 60L).toInt()) }
    val maxHours = (limit / 3600L).coerceAtMost(999L).toInt()
    val maxMinutes = if (hours == maxHours) ((limit / 60L) % 60L).toInt() else 59
    val maxSeconds = if (hours == maxHours && minutes == maxMinutes) (limit % 60L).toInt() else 59
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Перейти ко времени") },
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                TimeWheel(hours, maxHours, "ч", Modifier.weight(1f)) { value ->
                    hours = value
                    minutes = minutes.coerceAtMost(if (value == maxHours) ((limit / 60L) % 60L).toInt() else 59)
                    seconds = seconds.coerceAtMost(if (value == maxHours && minutes == ((limit / 60L) % 60L).toInt())
                        (limit % 60L).toInt() else 59)
                }
                TimeWheel(minutes, maxMinutes, "мин", Modifier.weight(1f)) { value ->
                    minutes = value
                    seconds = seconds.coerceAtMost(if (hours == maxHours && value == maxMinutes)
                        (limit % 60L).toInt() else 59)
                }
                TimeWheel(seconds, maxSeconds, "с", Modifier.weight(1f)) { seconds = it }
            }
        },
        confirmButton = { TextButton(onClick = {
            onSeek(((hours * 3600L + minutes * 60L + seconds) * 1000L).coerceAtMost(durationMs))
        }) { Text("Перейти") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun TimeWheel(value: Int, maximum: Int, label: String, modifier: Modifier,
    onValueChange: (Int) -> Unit) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        AndroidView(factory = { context -> NumberPicker(context).apply {
            minValue = 0
            maxValue = if (maximum == 1) 3 else maximum
            if (maximum == 1) displayedValues = arrayOf("0", "1", "0", "1")
            this.value = value.coerceAtMost(maximum)
            wrapSelectorWheel = maximum > 0
            if (Build.VERSION.SDK_INT >= 29) setTextColor(textColor)
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
            setOnValueChangedListener { _, _, new ->
                onValueChange(if (maximum == 1) new % 2 else new)
            }
        } }, update = { picker ->
            if (Build.VERSION.SDK_INT >= 29) picker.setTextColor(textColor)
            val pickerMaximum = if (maximum == 1) 3 else maximum
            if (picker.maxValue != pickerMaximum) {
                picker.displayedValues = null
                picker.maxValue = pickerMaximum
                if (maximum == 1) picker.displayedValues = arrayOf("0", "1", "0", "1")
            }
            picker.wrapSelectorWheel = maximum > 0
            if ((if (maximum == 1) picker.value % 2 else picker.value) != value)
                picker.value = value.coerceAtMost(maximum)
        }, modifier = Modifier.size(width = 84.dp, height = 150.dp))
    }
}

internal fun applyFullscreen(
    activity: Activity,
    decorView: android.view.View,
    fullscreen: Boolean,
    landscapeVideo: Boolean,
    manageSystemBars: Boolean = true,
) {
    val window = activity.window
    val controller = WindowInsetsControllerCompat(window, decorView)
    if (fullscreen) {
        activity.requestedOrientation = if (landscapeVideo) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        com.domenota.medialoader.ui.theme.edgeToEdgeWindow(window, dark = true)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (manageSystemBars) controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        // Returning to the gallery must not leave the Activity in landscape.
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        com.domenota.medialoader.ui.theme.edgeToEdgeWindow(window,
            dark = com.domenota.medialoader.ui.theme.appThemeIsDark(activity))
        if (manageSystemBars) controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun PhotoPager(
    startItem: DownloadEntity,
    queue: List<DownloadEntity>,
    onCurrentItemChanged: (DownloadEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = remember(startItem.id, queue) {
        val valid = queue
            .filter { it.mediaType == MediaType.PHOTO && !it.savedUri.isNullOrBlank() }
            .distinctBy { it.id }
        if (valid.any { it.id == startItem.id }) valid else listOf(startItem) + valid
    }
    val initialPage = remember(startItem.id, items) {
        items.indexOfFirst { it.id == startItem.id }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { items.size.coerceAtLeast(1) },
    )
    var currentZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.settledPage, items) {
        currentZoomed = false
        items.getOrNull(pagerState.settledPage)?.let(onCurrentItemChanged)
    }

    HorizontalPager(
        state = pagerState,
        userScrollEnabled = !currentZoomed,
        key = { page -> items[page].id },
        modifier = modifier.background(androidx.compose.ui.graphics.Color.Black),
    ) { page ->
        val photo = items[page]
        val photoUri = photo.savedUri?.let(Uri::parse)
        if (photoUri == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Файл недоступен", color = androidx.compose.ui.graphics.Color.White)
            }
        } else {
            ZoomablePhoto(
                item = photo,
                uri = photoUri,
                position = page + 1,
                count = items.size,
                onZoomedChanged = { zoomed ->
                    if (pagerState.currentPage == page) currentZoomed = zoomed
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

internal data class DecodedImage(
    val bitmap: Bitmap,
    val sourceWidth: Int,
    val sourceHeight: Int,
)

@Composable
internal fun ZoomablePhoto(
    item: DownloadEntity,
    uri: Uri,
    position: Int,
    count: Int,
    onZoomedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showMetadata: Boolean = false,
    onTap: () -> Unit = {},
    photoCache: PhotoPreviewCache? = null,
    active: Boolean = true,
    rotationDegrees:Int=0,
) {
    val photoStarted = remember(uri, active) { android.os.SystemClock.elapsedRealtime() }
    val context = LocalContext.current
    var decoded by remember(uri) { mutableStateOf(photoCache?.get(uri.toString())) }
    var failed by remember(uri) { mutableStateOf(false) }
    var scale by remember(uri) { mutableFloatStateOf(1f) }
    var offset by remember(uri) { mutableStateOf(Offset.Zero) }
    var containerSize by remember(uri) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(uri, active) {
        val preview = photoCache?.get(uri.toString()) ?: withContext(Dispatchers.IO) {
            runCatching { viewerPhotoDecode(context, uri, 1280)?.also { photoCache?.put(uri.toString(), it) } }.getOrNull()
        }
        // Retain visible pixels while upgrading; neighbours only keep small previews.
        if (!active || decoded == null) decoded = preview
        if (active && preview != null) {
            val full = if (preview.bitmap.width >= preview.sourceWidth && preview.bitmap.height >= preview.sourceHeight) preview
                else withContext(Dispatchers.IO) { runCatching { viewerPhotoDecode(context, uri, 4096) }.getOrNull() }
            if (full != null) decoded = full
        }
        failed = decoded == null
    }

    LaunchedEffect(rotationDegrees) { scale=1f;offset=Offset.Zero }
    LaunchedEffect(scale) {
        onZoomedChanged(scale > 1.01f)
    }

    Box(
        modifier = modifier
            .background(androidx.compose.ui.graphics.Color.Black)
            .onSizeChanged { size ->
                containerSize = size
                val image = decoded
                if (image != null) {
                    offset = clampPhotoOffset(offset, scale, size, image, rotationDegrees)
                }
            }
            .pointerInput(uri, containerSize, rotationDegrees) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        val image = decoded ?: return@detectTapGestures
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                            offset = clampPhotoOffset(Offset.Zero, scale, containerSize, image, rotationDegrees)
                        }
                    },
                )
            }
            .pointerInput(uri, containerSize, rotationDegrees) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var transformActive = scale > 1.01f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) transformActive = true
                        if (!transformActive) {
                            // Keep a one-finger swipe unconsumed so HorizontalPager can page.
                            continue
                        }

                        val image = decoded ?: continue
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        val proposed = if (nextScale <= 1.01f) Offset.Zero else offset + pan
                        scale = nextScale
                        offset = clampPhotoOffset(proposed, nextScale, containerSize, image, rotationDegrees)
                        event.changes.forEach { change ->
                            if (change.pressed || change.previousPressed) change.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            decoded != null -> {
                val image = requireNotNull(decoded)
                Image(
                    bitmap = image.bitmap.asImageBitmap(),
                    contentDescription = item.originalName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            if (active && !item.isPrivate)
                                com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                                    com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.PHOTO_FRAME,
                                    photoStarted, 1, once = true)
                        }
                        .then(if(rotationDegrees!=0)Modifier.semantics { stateDescription="Поворот: $rotationDegrees°" } else Modifier)
                        .graphicsLayer {
                            val fit=com.domenota.medialoader.ui.screens.gallery.galleryPhotoFitCorrection(
                                image.sourceWidth,image.sourceHeight,containerSize.width,containerSize.height,rotationDegrees)
                            rotationZ=rotationDegrees.toFloat()
                            scaleX = scale*fit
                            scaleY = scale*fit
                            translationX = offset.x
                            translationY = offset.y
                        },
                )

                if (showMetadata) Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.56f))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "${image.sourceWidth} × ${image.sourceHeight}, ${formatMediaSize(item.sizeBytes)}",
                        color = androidx.compose.ui.graphics.Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (count > 1) {
                        Text(
                            "$position / $count",
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            failed -> Text(
                "Не удалось открыть изображение",
                color = androidx.compose.ui.graphics.Color.White,
            )
            else -> CircularProgressIndicator()
        }
    }
}

private fun clampPhotoOffset(
    proposed: Offset,
    scale: Float,
    container: IntSize,
    image: DecodedImage,
    rotationDegrees:Int=0,
): Offset {
    if (scale <= 1.01f || container.width <= 0 || container.height <= 0) return Offset.Zero

    val width=if(rotationDegrees%180==0)image.sourceWidth else image.sourceHeight
    val height=if(rotationDegrees%180==0)image.sourceHeight else image.sourceWidth
    val fitScale = min(
        container.width.toFloat() / width.coerceAtLeast(1),
        container.height.toFloat() / height.coerceAtLeast(1),
    )
    val displayedWidth = width * fitScale * scale
    val displayedHeight = height * fitScale * scale
    val maxX = max(0f, (displayedWidth - container.width) / 2f)
    val maxY = max(0f, (displayedHeight - container.height) / 2f)

    return Offset(
        x = proposed.x.coerceIn(-maxX, maxX),
        y = proposed.y.coerceIn(-maxY, maxY),
    )
}

private fun formatMediaSize(bytes: Long?): String {
    val value = bytes ?: return "размер неизвестен"
    val kb = value / 1024.0
    return when {
        value < 1024L -> "$value Б"
        kb < 1024.0 -> String.format(java.util.Locale.US, "%.1f КБ", kb)
        kb < 1024.0 * 1024.0 ->
            String.format(java.util.Locale.US, "%.1f МБ", kb / 1024.0)
        else -> String.format(java.util.Locale.US, "%.2f ГБ", kb / 1024.0 / 1024.0)
    }
}

internal fun decodeLocalImage(
    context: android.content.Context,
    uri: Uri,
    maxSide: Int = 4096,
    orient:Boolean=false,
): DecodedImage? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bitmap = context.contentResolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, options)
    } ?: return null
    val orientation=if(orient)runCatching {
        context.contentResolver.openInputStream(uri)?.use{
            android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)
        }?:1
    }.getOrDefault(1) else 1
    val normalized=com.domenota.medialoader.data.editor.PhotoSourceOrientation.apply(bitmap,orientation)
    if(normalized!==bitmap)bitmap.recycle()
    val (width,height)=com.domenota.medialoader.data.editor.PhotoSourceOrientation.dimensions(bounds.outWidth,bounds.outHeight,orientation)
    return DecodedImage(bitmap=normalized,sourceWidth=width,sourceHeight=height)
}
