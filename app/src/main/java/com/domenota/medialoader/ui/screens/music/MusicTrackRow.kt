package com.domenota.medialoader.ui.screens.music

import com.domenota.medialoader.ui.model.displayAudioTitle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Subject
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.library.PhoneMediaLibrary
import com.domenota.medialoader.data.playback.AudioBookmarkAdmission
import com.domenota.medialoader.data.playback.LocalTrackLyrics
import com.domenota.medialoader.data.playback.LyricsPresence
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.domenota.medialoader.ui.components.editorSliderYellow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.ui.components.DownloadThumbnail
import com.domenota.medialoader.ui.model.toUi
import com.domenota.medialoader.ui.screens.audioArtist
import com.domenota.medialoader.ui.screens.audioTitle


/** Access is supplied only by the live, public catalog projection. */
internal class LyricsBadgeScope(
    private val refs:Map<String,LibraryMediaRef>,private val blocked:Set<String>,
    val privacyEpoch:Long,val accessEpoch:Long,val scanEpoch:Int,
    val archiveRevision:Long
) {
    fun ref(track:DownloadEntity):LibraryMediaRef? {
        val uri=track.savedUri ?: return null
        if(track.isPrivate||track.hidden||track.state!=DownloadState.COMPLETED||track.mediaType!=MediaType.AUDIO)return null
        val ref=refs[track.id]?.takeIf{it.item.savedUri==uri&&!it.item.isPrivate&&!it.item.hidden} ?: return null
        if((ref.aliases+ref.key+track.id+listOfNotNull(ref.appDownloadId)+PublicMediaIdentity.uriKeys(uri)).any{it in blocked})return null
        return ref
    }
}
internal val LocalLyricsBadgeScope=staticCompositionLocalOf<LyricsBadgeScope?>{null}

@Composable private fun TrackLyricsBadge(track:DownloadEntity) {
    val scope=LocalLyricsBadgeScope.current ?: return
    val ref=scope.ref(track) ?: return
    val context=LocalContext.current.applicationContext
    val revision by LocalTrackLyrics.presenceChanges.collectAsState()
    val store=remember(context){LocalTrackLyrics(context)}
    var presence by remember(scope,ref){mutableStateOf<LyricsPresence?>(null)}
    LaunchedEffect(scope,ref,revision) {
        val job=currentCoroutineContext()[Job]
        val access=AudioBookmarkAdmission(ref,scope.privacyEpoch)
        fun allowed()=job?.isActive!=false&&DuplicatePrivacyGuard.generation(context)==scope.privacyEpoch&&
            com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(scope.archiveRevision)&&
            (ref.appDownloadId!=null||PhoneMediaLibrary.canRead(MediaType.AUDIO,android.os.Build.VERSION.SDK_INT){
                ContextCompat.checkSelfPermission(context,it)==android.content.pm.PackageManager.PERMISSION_GRANTED
            })
        val value=store.presence(access,scope.accessEpoch,scope.scanEpoch,::allowed)
        if(allowed())presence=value else presence=null
    }
    val kind=presence ?: return
    if(kind==LyricsPresence.NONE)return
    val color=if(kind==LyricsPresence.TIMED)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.size(18.dp),contentAlignment=Alignment.Center){
        Icon(Icons.Rounded.Subject,if(kind==LyricsPresence.TIMED)"Синхронизированный текст песни" else "Текст песни",Modifier.size(18.dp),tint=color)
        if(kind==LyricsPresence.TIMED)Icon(Icons.Rounded.Schedule,null,Modifier.align(Alignment.BottomEnd).size(10.dp)
            .background(MaterialTheme.colorScheme.surface,CircleShape),tint=color)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MusicLibraryTrackRow(track: DownloadEntity, onPlay: () -> Unit, isCurrent: Boolean = false,
                                  isPlaying: Boolean = false, rank: Int? = null, listeningCount: Long? = null,
                                  compact: Boolean = false, secondaryTime: String? = null, showDuration: Boolean = true,
                                  selectionMode: Boolean = false, selected: Boolean = false,
                                  onArtworkLongPress: (() -> Unit)? = null,
                                  onToggleSelection: (() -> Unit)? = null,
                                  themedCurrent:Boolean=false,
                                  trailing: @Composable () -> Unit) {
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < .5f
    Row(Modifier.fillMaxWidth().background(if (isCurrent) {
        if(themedCurrent) MaterialTheme.colorScheme.primary.copy(alpha=.11f)
        else if (darkTheme) editorSliderYellow.copy(alpha = .11f) else Color(0xFFFFF2CE)
    } else Color.Transparent)
        .clickable(onClick = if(selectionMode) onToggleSelection ?: onPlay else onPlay).semantics { if(isCurrent) stateDescription=if(isPlaying) "Воспроизводится" else "Пауза" }.testTag("music-track-${track.id}").heightIn(min = if(compact)56.dp else 76.dp).padding(horizontal = if(compact)12.dp else 17.dp, vertical = if(compact)4.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if(compact)8.dp else 12.dp)) {
        if (isCurrent) Box(Modifier.width(3.dp).height(49.dp)
            .background(if(themedCurrent)MaterialTheme.colorScheme.primary else editorSliderYellow, RoundedCornerShape(3.dp)))
        rank?.let { Text(it.toString(),Modifier.widthIn(min=20.dp),color=MaterialTheme.colorScheme.primary,fontWeight=androidx.compose.ui.text.font.FontWeight.Medium) }
        Box(Modifier.size(if(compact)38.dp else 53.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .combinedClickable(
                onClick = if(selectionMode) onToggleSelection ?: onPlay else onPlay,
                onLongClick = onArtworkLongPress,
                onLongClickLabel = "Выбрать трек",
            ).testTag("music-artwork-${track.id}")) {
            DownloadThumbnail(track.savedUri, track.recognitionArtworkUrl ?: track.sourceAudioArtworkUrl ?: track.previewUrl,
                track.toUi().kind, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(displayAudioTitle(track), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if(isCurrent&&themedCurrent) MaterialTheme.colorScheme.primary
                    else if (isCurrent && darkTheme) editorSliderYellow else MaterialTheme.colorScheme.onSurface)
            val artist = audioArtist(track)
            if (artist != null) Text(artist,
                Modifier.padding(top = 5.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            listeningCount?.let { Text("Прослушиваний: $it",Modifier.padding(top=4.dp),fontSize=11.sp,color=MaterialTheme.colorScheme.primary) }
        }
        if(secondaryTime!=null)Text(secondaryTime,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        else if(showDuration)Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            TrackLyricsBadge(track)
            track.durationMs?.takeIf { it > 0 }?.let { duration ->
            val seconds = duration / 1000
            Text(if (seconds >= 3600) "%d:%02d:%02d".format(seconds/3600,seconds/60%60,seconds%60)
                else "%d:%02d".format(seconds/60,seconds%60), fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(selectionMode && onToggleSelection!=null) {
            Box(Modifier.size(48.dp).testTag("music-selection-${track.id}")
                .toggleable(value=selected,role=Role.Checkbox,
                    onValueChange={ onToggleSelection() }),
                contentAlignment=Alignment.Center) {
                Box(Modifier.size(24.dp).border(2.dp,if(selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,CircleShape)
                    .background(if(selected) MaterialTheme.colorScheme.primary else Color.Transparent,CircleShape),
                    contentAlignment=Alignment.Center) {
                    if(selected) Icon(Icons.Rounded.Check,"Выбрано",Modifier.size(17.dp),
                        tint=MaterialTheme.colorScheme.onPrimary)
                }
            }
        } else trailing()
    }
}
