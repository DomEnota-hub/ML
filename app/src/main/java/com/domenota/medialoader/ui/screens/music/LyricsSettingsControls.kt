package com.domenota.medialoader.ui.screens.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.data.playback.LyricsOrigin
import com.domenota.medialoader.data.playback.TrackLyrics
import com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator
import com.domenota.medialoader.data.tasks.TaskStatus
import com.domenota.medialoader.ui.theme.musicPlaybackAccent

@Composable
internal fun LyricsSettingsGroup(content:@Composable ColumnScope.()->Unit) {
    Surface(modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
        color=MaterialTheme.colorScheme.surfaceContainerHighest,contentColor=MaterialTheme.colorScheme.onSurface) {
        Column(content=content)
    }
}

@Composable
internal fun LyricsSettingsAction(icon:ImageVector,label:String,onClick:()->Unit,enabled:Boolean=true) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .padding(horizontal=14.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Icon(icon,null,tint=if(enabled)musicPlaybackAccent else colors.onSurfaceVariant,modifier=Modifier.size(24.dp))
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,
            color=if(enabled)colors.onSurface else colors.onSurfaceVariant)
        Icon(Icons.Rounded.ChevronRight,null,tint=colors.onSurfaceVariant,modifier=Modifier.size(20.dp))
    }
}

@Composable
internal fun LyricsSourceSummary(data:TrackLyrics,experimentalAlignment:Boolean) {
    val source=when(data.origin){
        LyricsOrigin.LRCLIB->"LRCLIB"
        LyricsOrigin.EMBEDDED->"Встроен в аудио"
        LyricsOrigin.SIDECAR->"Локальный файл"
        LyricsOrigin.IMPORTED->"Локальный текст"
    }
    LyricsSettingsGroup {
        Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Lyrics,null,tint=musicPlaybackAccent,modifier=Modifier.size(28.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(if(data.timed.isNotEmpty()||data.timingRows?.any{com.domenota.medialoader.data.playback.LyricTiming.hasInterval(it)}==true)"Синхронизированный текст" else "Обычный текст",style=MaterialTheme.typography.titleMedium)
                Text(if(experimentalAlignment)"AI-синхронизация: $source" else source,
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun LyricsAlignmentCard(state:LyricsAlignmentCoordinator.State,forTrack:Boolean,notice:String?,message:String?,enabled:Boolean,
    onStart:()->Unit,onCancel:()->Unit,onPreview:(()->Unit)?=null,prepared:String?=null,onRepair:(()->Unit)?=null) {
    val colors=MaterialTheme.colorScheme
    val active=forTrack && state.running
    val failed=!active && (notice!=null || forTrack && state.terminalStatus==TaskStatus.FAILED)
    LyricsSettingsGroup {
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.GraphicEq,null,tint=musicPlaybackAccent,modifier=Modifier.size(28.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text("AI-синхронизация",style=MaterialTheme.typography.titleMedium)

                }
            }
            if(active) {
                val percent=state.percent?.coerceIn(0,100)
                Text(listOfNotNull(state.message,percent?.let{"$it%"}).joinToString(": "),
                    style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                if(percent==null)LyricsLookupProgress()
                else LinearProgressIndicator(progress={percent/100f},modifier=Modifier.fillMaxWidth().height(5.dp).testTag("lyrics-alignment-progress"),
                    color=musicPlaybackAccent,trackColor=colors.outlineVariant,drawStopIndicator={})
                OutlinedButton(onClick=onCancel,modifier=Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Close,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Отменить")
                }
            }else {
                if(failed)Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top) {
                    Icon(Icons.Rounded.ErrorOutline,null,tint=colors.error,modifier=Modifier.size(20.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                        Text("Не удалось синхронизировать",style=MaterialTheme.typography.bodyMedium,color=colors.error)
                        Text(notice?:message?:"Ошибка обработки аудио",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                        Text("Исходный текст сохранён",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                    }
                }else if(state.running) {
                    Text("Обрабатывается другая композиция",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }else if(prepared!=null || forTrack && message!=null) {
                    Text(prepared?:message.orEmpty(),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }
                if(onRepair!=null)TextButton(onClick=onRepair,enabled=!state.running,modifier=Modifier.fillMaxWidth()) { Text("К строкам без интервала") }
                if(onPreview!=null){
                    Button(onClick=onPreview,enabled=!state.running,modifier=Modifier.fillMaxWidth().testTag("lyrics-open-preview"),
                        colors=ButtonDefaults.buttonColors(containerColor=musicPlaybackAccent,contentColor=colors.onPrimary)) {
                        Icon(Icons.Rounded.Lyrics,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp))
                        Text("Просмотреть результат")
                    }
                    TextButton(onClick=onStart,enabled=enabled&&!state.running,modifier=Modifier.fillMaxWidth()) {
                        Text("Синхронизировать заново")
                    }
                }else Button(onClick=onStart,enabled=enabled&&!state.running,modifier=Modifier.fillMaxWidth(),
                    colors=ButtonDefaults.buttonColors(containerColor=musicPlaybackAccent,contentColor=colors.onPrimary)) {
                    Icon(Icons.Rounded.GraphicEq,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp))
                    Text(if(failed)"Повторить" else if(prepared!=null)"Синхронизировать заново" else "Синхронизировать")
                }
            }
        }
    }
}
