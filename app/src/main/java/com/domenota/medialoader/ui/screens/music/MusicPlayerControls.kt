package com.domenota.medialoader.ui.screens.music
import com.domenota.medialoader.ui.theme.musicPlaybackAccent

import com.domenota.medialoader.ui.model.displayAudioTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.domenota.medialoader.data.library.MediaPlaylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.ui.components.AppSlider
import com.domenota.medialoader.ui.components.MusicSpeedAction
import com.domenota.medialoader.ui.components.DownloadThumbnail
import com.domenota.medialoader.ui.model.toUi
import com.domenota.medialoader.ui.screens.audioArtist
import com.domenota.medialoader.ui.screens.audioTitle

@Composable
internal fun MusicPlayerControls(
    item: DownloadEntity, player: Player?, positionMs: Long, durationMs: Long, playing: Boolean,
    shuffle: Boolean, repeatMode: Int, speed: Float,
    onBack: () -> Unit, onEqualizer: (() -> Unit)?, onQueue: () -> Unit, onFavorite: (() -> Unit)?,
    seekAvailable: Boolean = true, favorite: Boolean = false, onEdit: (() -> Unit)? = null, onRecognize:(()->Unit)?=null, onToggle:(()->Unit)?=null,
    bookmarks: (@Composable () -> Unit)? = null,
    onLyrics: (() -> Unit)? = null,
    onArtist: (() -> Unit)? = null,
    onPlaylist: (() -> Unit)? = null,
) {
    var scrub by remember(item.id,item.savedUri,durationMs) { mutableStateOf<Float?>(null) }
    var bookmarksOpen by remember(item.id,item.savedUri,bookmarks != null) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
            Text("Сейчас играет", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (bookmarks != null) IconButton(onClick = { bookmarksOpen = !bookmarksOpen }) {
                Icon(if (bookmarksOpen) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    if (bookmarksOpen) "Свернуть закладки" else "Закладки",
                    tint = if (bookmarksOpen) musicPlaybackAccent else MaterialTheme.colorScheme.onSurface)
            }
            MusicStopTimerAction(player != null)
            if (onEdit != null) {
                IconButton(onClick = onEdit) {
                    Icon(com.domenota.medialoader.ui.components.MediaEditOutline, contentDescription = "Редактировать")
                }
            }
        }
        Box(Modifier.padding(top = 15.dp, bottom = 22.dp).size(220.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)) {
            DownloadThumbnail(item.savedUri, item.recognitionArtworkUrl ?: item.sourceAudioArtworkUrl ?: item.previewUrl,
                item.toUi().kind, Modifier.fillMaxSize())
        }
        val title = displayAudioTitle(item)
        var titleExpanded by remember(item.id, item.savedUri, title) { mutableStateOf(false) }
        var titleClipped by remember(item.id, item.savedUri, title) { mutableStateOf(false) }
        val titleAction = if (titleExpanded || titleClipped) Modifier.clickable(
            onClickLabel = if (titleExpanded) "Свернуть название" else "Раскрыть название"
        ) { titleExpanded = !titleExpanded } else Modifier
        Text(title, Modifier.fillMaxWidth().padding(horizontal = 17.dp).then(titleAction).testTag("music-player-title"),
            fontSize = 22.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            minLines = 2, maxLines = if (titleExpanded) Int.MAX_VALUE else 2,
            overflow = if (titleExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (!titleExpanded) titleClipped = result.hasVisualOverflow ||
                    (result.lineCount > 0 && result.isLineEllipsized(result.lineCount - 1))
            })
        Text(audioArtist(item).orEmpty(), Modifier.fillMaxWidth()
            .then(if (onArtist != null && !audioArtist(item).isNullOrBlank()) Modifier.clickable(onClickLabel = "Все композиции исполнителя", onClick = onArtist) else Modifier)
            .heightIn(min = 44.dp).padding(top = 5.dp, start = 17.dp, end = 17.dp).testTag("music-player-artist"),
            fontSize = 13.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onLyrics != null) TextButton(onClick = onLyrics, modifier = Modifier.padding(top = 4.dp)) {
            Icon(Icons.Rounded.Lyrics, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text("Текст песни")
        }
        Column(Modifier.fillMaxWidth().padding(start = 27.dp, end = 27.dp, top = 25.dp, bottom = 8.dp)) {
            AppSlider(value = scrub ?: (if(durationMs>0L)positionMs.toFloat().coerceIn(0f,durationMs.toFloat()) else 0f),
                onValueChange = { scrub = it }, modifier = Modifier.fillMaxWidth().height(48.dp), enabled = player != null && durationMs > 0 && seekAvailable,
                valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(), onValueChangeFinished = { scrub?.let { player?.let { active -> if (durationMs>0L && seekAvailable && active.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) active.seekTo(it.toLong().coerceIn(0L,durationMs)) } }; scrub = null },
                accentColor = musicPlaybackAccent, retainColorWhenDisabled = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(time(scrub?.toLong() ?: positionMs), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if(durationMs>0L)time(durationMs) else "--:--", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (bookmarksOpen) bookmarks?.invoke()
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 15.dp), horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton({ player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }, enabled = player != null) {
                Icon(Icons.Rounded.Shuffle, "Перемешать", tint = if (shuffle) musicPlaybackAccent else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton({ player?.let{com.domenota.medialoader.data.playback.AudioQueuePlayback.step(it,false)} }, enabled = player!=null && player.mediaItemCount>0) { Icon(Icons.Rounded.SkipPrevious, "Предыдущий трек") }
            FilledIconButton(onClick = { if(onToggle!=null)onToggle() else player?.let { com.domenota.medialoader.data.playback.AudioQueuePlayback.toggle(it) } },
                enabled = player != null, modifier = Modifier.size(65.dp), shape = CircleShape) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Пауза" else "Воспроизвести", Modifier.size(30.dp))
            }
            IconButton({ player?.let{com.domenota.medialoader.data.playback.AudioQueuePlayback.step(it,true)} }, enabled = player?.hasNextMediaItem() == true) { Icon(Icons.Rounded.SkipNext, "Следующий трек") }
            val repeatLabel = when (repeatMode) { Player.REPEAT_MODE_ALL -> "Повтор очереди"; Player.REPEAT_MODE_ONE -> "Повтор трека"; else -> "Повтор выключен" }
            IconButton({ player?.repeatMode = when (repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }, enabled = player != null) {
                Icon(if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, repeatLabel,
                    tint = if (repeatMode == Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.onSurfaceVariant else musicPlaybackAccent)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=if(onPlaylist!=null) 8.dp else 16.dp,vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = { onFavorite?.invoke() }, enabled = onFavorite != null) {
                Icon(if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Избранное",
                    tint = if (favorite) androidx.compose.ui.graphics.Color(0xFFF04452) else MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = { onEqualizer?.invoke() }, enabled = onEqualizer != null) { Icon(Icons.Rounded.Equalizer, "Эквалайзер") }
            IconButton(onQueue, enabled = player != null) { Icon(Icons.Rounded.QueueMusic, "Очередь") }
            if(onPlaylist!=null) IconButton(onPlaylist) { Icon(Icons.Rounded.PlaylistAdd, "Добавить в плейлист", tint=musicPlaybackAccent) }
            if(onRecognize!=null)IconButton(onRecognize){TrackRecognitionIcon()}
            MusicSpeedAction(currentSpeed = speed, enabled = player != null,
                onSpeedChange = { player?.setPlaybackSpeed(it) })
        }
    }
}

private fun time(value: Long): String {
    val seconds = value.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "${seconds / 3600}:${((seconds % 3600) / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
        else "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Compact magnifier containing the waveform, with one accessible action. */
@Composable
internal fun TrackRecognitionIcon(description:String?="Распознать композицию"){
    val tint=MaterialTheme.colorScheme.onSurface
    Box(Modifier.size(24.dp),contentAlignment=Alignment.Center){
        Icon(Icons.Rounded.Search,description,Modifier.fillMaxSize(),tint=tint)
        Icon(Icons.Rounded.GraphicEq,null,Modifier.align(Alignment.TopStart).padding(3.dp).size(10.dp),tint=tint)
    }
}


internal fun playlistContainsTrack(playlist: MediaPlaylist, keys: Set<String>): Boolean =
    playlist.trackIds.any { id -> id in keys || playlist.trackReferences[id].orEmpty().any(keys::contains) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackPlaylistSheet(
    playlists: List<MediaPlaylist>, keys: Set<String>,
    onAdd: (suspend (String) -> Unit)?, onCreate: (suspend (String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var added by remember { mutableStateOf(setOf<String>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val latestAdd by rememberUpdatedState(onAdd)
    val latestCreate by rememberUpdatedState(onCreate)
    val sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true,
        confirmValueChange={ value -> !busy || value!=SheetValue.Hidden })
    fun save(target: String?) {
        if(busy || (target!=null && target in added)) return
        val title=name.trim()
        if(target==null && title.isBlank()) return
        busy=true; message=null; failed=false
        scope.launch {
            try {
                if(target!=null) {
                    checkNotNull(latestAdd)(target)
                    added=added+target
                    message="Добавлено в плейлист"
                } else {
                    checkNotNull(latestCreate)(title)
                    naming=false; name=""
                    message="Плейлист создан"
                }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:Exception) { failed=true; message="Не удалось сохранить плейлист" }
            finally { busy=false }
        }
    }
    ModalBottomSheet(onDismissRequest={if(!busy)onDismiss()},sheetState=sheetState) {
        com.domenota.medialoader.ui.theme.TransparentWindowNavigation()
        Column(Modifier.fillMaxWidth().heightIn(max=520.dp).padding(horizontal=16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Добавить в плейлист",style=MaterialTheme.typography.titleLarge)
            if(onCreate!=null) {
                if(naming) {
                    OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),singleLine=true,
                        label={Text("Название плейлиста")},enabled=!busy)
                    Row {
                        TextButton({save(null)},enabled=!busy&&name.isNotBlank()){Text("Создать")}
                        TextButton({naming=false;name=""},enabled=!busy){Text("Отмена")}
                    }
                } else TextButton({naming=true;message=null},enabled=!busy) {
                    Icon(Icons.Rounded.Add,null); Spacer(Modifier.width(8.dp)); Text("Создать плейлист")
                }
            }
            if(busy) CircularProgressIndicator(Modifier.size(24.dp).align(Alignment.CenterHorizontally))
            message?.let{Text(it,style=MaterialTheme.typography.bodySmall,
                color=if(failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)}
            LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false),
                contentPadding=PaddingValues(bottom=16.dp)) {
                items(playlists,key={it.id}) { entry ->
                    val present=playlistContainsTrack(entry,keys)||entry.id in added
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp)
                        .clickable(enabled=!busy&&!present&&onAdd!=null){save(entry.id)}.padding(horizontal=8.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Icon(Icons.Rounded.QueueMusic,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(entry.name,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                        Icon(if(present)Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                            if(present)"Уже добавлено" else "Добавить в ${entry.name}",
                            tint=if(present)musicPlaybackAccent else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
