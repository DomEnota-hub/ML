package com.domenota.medialoader.ui.screens.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.data.library.MediaPlaylist
import com.domenota.medialoader.ui.theme.TransparentWindowNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistTracksSheet(credit: String, rows: List<DownloadEntity>, blocked: Set<String>,
    onDismiss: () -> Unit, onEnqueue: (suspend (List<DownloadEntity>) -> Unit)?,
    onSave: (suspend (String, List<DownloadEntity>) -> Unit)?,
    playlists:List<MediaPlaylist> = emptyList(),
    onAddToPlaylist:(suspend (String,List<DownloadEntity>)->Unit)? = null,
    currentId:String?=null, playing:Boolean=false,
    onPreview:(suspend (String,List<DownloadEntity>)->Unit)?=null) {
    val artists = remember(credit) { ArtistTrackPolicy.artists(credit) }
    var artist by remember(credit) { mutableStateOf(artists.firstOrNull().orEmpty()) }
    val request = remember(artist, rows, blocked) { Any() }
    var result by remember { mutableStateOf<Pair<Any, List<DownloadEntity>>?>(null) }
    LaunchedEffect(request) {
        val matching = withContext(Dispatchers.Default) { ArtistTrackPolicy.tracks(artist, rows, blocked) }
        result = request to matching
    }
    val tracks = result?.takeIf { it.first === request }?.second
    val liveRows by rememberUpdatedState(rows)
    val liveBlocked by rememberUpdatedState(blocked)
    val liveRequest by rememberUpdatedState(request)
    val liveEnqueue by rememberUpdatedState(onEnqueue)
    val liveSave by rememberUpdatedState(onSave)
    val liveAdd by rememberUpdatedState(onAddToPlaylist)
    val livePreview by rememberUpdatedState(onPreview)
    var chosen by remember(request) { mutableStateOf<Set<String>>(emptySet()) }
    val selected = tracks.orEmpty().filter { it.id in chosen }
    val selectionMode = selected.isNotEmpty()
    var naming by remember(request) { mutableStateOf(false) }
    var choosing by remember(request) { mutableStateOf(false) }
    var name by remember(request) { mutableStateOf(artist) }
    var busy by remember { mutableStateOf(false) }
    var message by remember(request) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Native anchored sheet: full-height content supplies partial + expanded anchors;
    // nested LazyColumn handles scroll and hands vertical gestures to the sheet.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded=false, confirmValueChange={ value -> !busy || value!=SheetValue.Hidden })
    fun toggle(id:String) {
        if(!busy && tracks.orEmpty().any{it.id==id}) {
            chosen=if(id in chosen)chosen-id else chosen+id
            message=null
        }
    }
    fun act(action:String, target:String?=null) {
        val snapshot = tracks ?: return
        val requested=if(selectionMode)selected else snapshot
        val requestedName=name.trim()
        if(busy || requested.isEmpty())return
        busy=true; message=null
        scope.launch {
            try {
                val checked = withContext(Dispatchers.Default) { ArtistTrackPolicy.tracks(artist, liveRows, liveBlocked) }
                check(request===liveRequest && checked.map { it.id to it.savedUri } == snapshot.map { it.id to it.savedUri })
                val requestedIds=requested.mapTo(hashSetOf()){it.id}
                val safe=checked.filter{it.id in requestedIds}
                check(safe.map{it.id to it.savedUri}==requested.map{it.id to it.savedUri})
                when(action) {
                    "create" -> { checkNotNull(liveSave)(requestedName,safe); message="Плейлист создан" }
                    "add" -> { checkNotNull(liveAdd)(requireNotNull(target),safe);message="Добавлено в плейлист: ${safe.size}" }
                    "preview" -> { checkNotNull(livePreview)(requireNotNull(target),safe);onDismiss() }
                    else -> { checkNotNull(liveEnqueue)(safe);message="Список добавлен в очередь" }
                }
                naming=false;choosing=false;chosen=emptySet()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){message="Список или доступ изменился. Попробуйте ещё раз."}
            finally{busy=false}
        }
    }
    ModalBottomSheet(onDismissRequest={if(!busy)onDismiss()},sheetState=sheetState,
        containerColor=MaterialTheme.colorScheme.surface) {
        TransparentWindowNavigation()
        Column(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal=16.dp).testTag("artist-tracks-sheet")) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceContainer,modifier=Modifier.size(48.dp)) {
                    Box(contentAlignment=Alignment.Center){Icon(Icons.Rounded.Person,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(26.dp))}
                }
                Column(Modifier.weight(1f)) {
                    Text(artist,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,
                        color=MaterialTheme.colorScheme.onSurface,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(tracks?.let{"Композиций: ${it.size}"}?:"Собираем список…",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick={scope.launch {
                    if(sheetState.currentValue==SheetValue.Expanded && sheetState.hasPartiallyExpandedState)sheetState.partialExpand()
                    else sheetState.expand()
                }},enabled=!busy) {
                    Icon(if(sheetState.currentValue==SheetValue.Expanded)Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                        if(sheetState.currentValue==SheetValue.Expanded)"Свернуть список" else "Развернуть список")
                }
                IconButton(onDismiss,enabled=!busy){Icon(Icons.Rounded.Close,"Закрыть")}
            }
            if(artists.size>1)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                artists.forEach{value->FilterChip(selected=value==artist,onClick={artist=value},enabled=!busy,label={Text(value)})}
            }
            val ready=!tracks.isNullOrEmpty()&&!busy
            if(selectionMode)Row(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically){
                Text("Выбрано: ${selected.size}",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                TextButton({chosen=if(selected.size==tracks?.size)emptySet() else tracks.orEmpty().mapTo(hashSetOf()){it.id}},enabled=!busy){
                    Text(if(selected.size==tracks?.size)"Снять всё" else "Выбрать всё",fontSize=12.sp)
                }
                IconButton({chosen=emptySet();choosing=false;naming=false},enabled=!busy){Icon(Icons.Rounded.Close,"Отменить выбор")}
            }
            if(naming) {
                OutlinedTextField(name,{name=it},Modifier.fillMaxWidth().padding(top=8.dp),label={Text("Название плейлиста")},singleLine=true,enabled=!busy)
                Row {
                    TextButton({act("create")},enabled=ready&&name.isNotBlank()&&onSave!=null){Text(if(busy)"Сохранение…" else "Создать")}
                    TextButton({naming=false},enabled=!busy){Text("Отмена")}
                }
            } else if(choosing) {
                Text("Добавить в плейлист",Modifier.padding(vertical=8.dp),style=MaterialTheme.typography.titleMedium)
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    if(onAddToPlaylist!=null)items(playlists,key={it.id}){entry->
                        TextButton({act("add",entry.id)},enabled=ready,modifier=Modifier.fillMaxWidth()){
                            Icon(Icons.Rounded.PlaylistAdd,null);Spacer(Modifier.width(8.dp));Text(entry.name,Modifier.weight(1f))
                        }
                    }
                    if(onSave!=null)item{
                        TextButton({name=artist;choosing=false;naming=true},enabled=ready){Icon(Icons.Rounded.Add,null);Text("Новый плейлист")}
                    }
                    item{TextButton({choosing=false},enabled=!busy){Text("Отмена")}}
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button({act("queue")},Modifier.weight(1f),enabled=ready&&onEnqueue!=null,
                        shape=RoundedCornerShape(13.dp),contentPadding=PaddingValues(horizontal=6.dp,vertical=10.dp)){
                        Icon(Icons.Rounded.QueueMusic,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp))
                        Text(if(selectionMode)"В очередь" else "Добавить в очередь",fontSize=12.sp)
                    }
                    FilledTonalButton({if(selectionMode)choosing=true else {name=artist;naming=true}},
                        Modifier.weight(1f),enabled=ready&&(onSave!=null||(selectionMode&&onAddToPlaylist!=null)),
                        shape=RoundedCornerShape(13.dp),contentPadding=PaddingValues(horizontal=6.dp,vertical=10.dp)){
                        Icon(Icons.Rounded.PlaylistAdd,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp))
                        Text(if(selectionMode)"В плейлист" else "Создать плейлист",fontSize=12.sp)
                    }
                }
                message?.let{Text(it,Modifier.padding(vertical=4.dp),color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(bottom=12.dp)) {
                    if(tracks?.isEmpty()==true)item{Text("Доступные композиции не найдены",Modifier.padding(vertical=16.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    items(tracks.orEmpty(),key={it.id}){track->
                        val tap={if(selectionMode)toggle(track.id) else if(onPreview!=null)act("preview",track.id)}
                        MusicLibraryTrackRow(track,tap,track.id==currentId,playing,compact=true,showDuration=false,
                            selectionMode=selectionMode,selected=track.id in chosen,onArtworkLongPress={toggle(track.id)},
                            onToggleSelection={toggle(track.id)},themedCurrent=true){
                            if(onPreview!=null)IconButton(tap,enabled=!busy){Icon(Icons.Rounded.PlayArrow,"Воспроизвести",tint=MaterialTheme.colorScheme.onSurfaceVariant)}
                        }
                    }
                }
            }
            if(naming||choosing)message?.let{Text(it,Modifier.padding(vertical=4.dp),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            Spacer(Modifier.height(8.dp))
        }
    }
}
