package com.domenota.medialoader.ui.screens.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.ui.components.NoticeSheet
import com.domenota.medialoader.ui.model.displayAudioTitle
import com.domenota.medialoader.ui.screens.audioArtist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistTracksSheet(credit: String, rows: List<DownloadEntity>, blocked: Set<String>,
    onDismiss: () -> Unit, onEnqueue: (suspend (List<DownloadEntity>) -> Unit)?,
    onSave: (suspend (String, List<DownloadEntity>) -> Unit)?) {
    val artists = remember(credit) { ArtistTrackPolicy.artists(credit) }
    var artist by remember(credit) { mutableStateOf(artists.firstOrNull().orEmpty()) }
    // Never retain rows from a revoked library generation while rebuilding a list.
    val request = remember(artist, rows, blocked) { Any() }
    var result by remember { mutableStateOf<Pair<Any, List<DownloadEntity>>?>(null) }
    LaunchedEffect(request) {
        val matching = withContext(Dispatchers.Default) { ArtistTrackPolicy.tracks(artist, rows, blocked) }
        result = request to matching
    }
    val tracks = result?.takeIf { it.first === request }?.second
    val liveRows by rememberUpdatedState(rows)
    val liveBlocked by rememberUpdatedState(blocked)
    val liveEnqueue by rememberUpdatedState(onEnqueue)
    val liveSave by rememberUpdatedState(onSave)
    var naming by remember(artist) { mutableStateOf(false) }
    var name by remember(artist) { mutableStateOf(artist) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(artist) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun act(save: Boolean) {
        val snapshot = tracks ?: return
        if (busy || snapshot.isEmpty()) return
        busy = true; message = null
        scope.launch {
            try {
                val checked = withContext(Dispatchers.Default) { ArtistTrackPolicy.tracks(artist, liveRows, liveBlocked) }
                check(checked.map { it.id to it.savedUri } == snapshot.map { it.id to it.savedUri })
                if (save) checkNotNull(liveSave)(name.trim(), checked) else checkNotNull(liveEnqueue)(checked)
                naming = false
                message = if (save) "Плейлист создан" else "Список добавлен в очередь"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "Список или доступ изменился. Попробуйте ещё раз." }
            finally { busy = false }
        }
    }
    NoticeSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(artist, style = MaterialTheme.typography.titleLarge)
            if (artists.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                artists.forEach { value -> FilterChip(selected = value == artist, onClick = { artist = value }, enabled = !busy, label = { Text(value) }) }
            }
            Text(tracks?.let { "Композиций: ${it.size}" } ?: "Собираем список…", style = MaterialTheme.typography.bodyMedium)
            if (naming) {
                // Keep naming in the same modal window as the artist list.
                // Stacking a dialog over a sheet creates competing focus/layout
                // roots and failed to settle in the real Compose regression.
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(top = 12.dp),
                    label = { Text("Название плейлиста") }, singleLine = true, enabled = !busy)
                Row {
                    TextButton({ act(true) }, enabled = name.isNotBlank() && !busy && !tracks.isNullOrEmpty()) {
                        Text(if (busy) "Сохранение…" else "Создать")
                    }
                    TextButton({ naming = false }, enabled = !busy) { Text("Отмена") }
                }
            } else {
                TextButton({ act(false) }, enabled = !tracks.isNullOrEmpty() && !busy && onEnqueue != null) { Text("Добавить в очередь") }
                TextButton({ name = artist; naming = true }, enabled = !tracks.isNullOrEmpty() && !busy && onSave != null) { Text("Создать плейлист") }
            }
            message?.let { Text(it, Modifier.padding(vertical = 8.dp)) }
            if (!naming) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                if (tracks?.isEmpty() == true) item { Text("Доступные композиции не найдены", Modifier.padding(vertical = 16.dp)) }
                items(tracks.orEmpty(), key = { it.id }) { track ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(displayAudioTitle(track))
                        Text(audioArtist(track).orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
