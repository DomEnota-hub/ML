package com.domenota.medialoader.ui.screens.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import com.domenota.medialoader.data.playback.*
import com.domenota.medialoader.ui.theme.musicPlaybackAccent
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import java.util.Locale

private fun timingLabel(ms:Long?):String=if(ms==null)"—:—" else
    String.format(Locale.ROOT,"%d:%02d.%01d",ms/60000,ms/1000%60,ms/100%10)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsTimingEditor(player:Player,positionMs:Long,durationMs:Long,initial:List<LyricTimingRow>,
    busy:Boolean,title:String,allowed:()->Boolean,loadWave:suspend ()->FloatArray,
    onClose:()->Unit,message:String?,onSave:(List<LyricTimingRow>?)->Unit) {
    val accent=musicPlaybackAccent;val colors=MaterialTheme.colorScheme
    val currentAllowed by rememberUpdatedState(allowed)
    val currentClose by rememberUpdatedState(onClose)
    var rows by remember{mutableStateOf(initial)}
    var selected by remember{mutableIntStateOf(initial.indexOfFirst{!it.confirmed}.coerceAtLeast(0))}
    var edgeStart by remember{mutableStateOf(true)}
    var realtime by remember{mutableStateOf(false)}
    var loop by remember{mutableStateOf(false)}
    var zoom by remember{mutableIntStateOf(1)}
    var center by remember{mutableLongStateOf(positionMs)}
    var scrub by remember{mutableLongStateOf(positionMs)}
    var dragging by remember{mutableStateOf(false)}
    var dragSnapshot by remember{mutableStateOf<List<LyricTimingRow>?>(null)}
    var peaks by remember{mutableStateOf(FloatArray(0))}
    var playing by remember{mutableStateOf(player.isPlaying)}
    var speed by remember{mutableFloatStateOf(player.playbackParameters.speed)}
    var undo by remember{mutableStateOf<List<List<LyricTimingRow>>>(emptyList())}
    var redo by remember{mutableStateOf<List<List<LyricTimingRow>>>(emptyList())}
    var notice by remember{mutableStateOf<String?>(null)}
    var closeConfirm by remember{mutableStateOf(false)}
    var restoreConfirm by remember{mutableStateOf(false)}
    var splitOpen by remember{mutableStateOf(false)}
    var splitAt by remember{mutableIntStateOf(0)}
    val list=rememberLazyListState()
    val row=rows.getOrNull(selected)
    val valid=LyricTiming.valid(rows,durationMs)
    fun usable()=!busy&&currentAllowed()
    fun seek(value:Long){if(usable()&&player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        player.seekTo(value.coerceIn(0,(durationMs-1).coerceAtLeast(0)))}
    fun change(next:List<LyricTimingRow>){if(!usable()||next==rows)return;if(!dragging)undo=(undo+listOf(rows)).takeLast(40);redo=emptyList();rows=next
        selected=selected.coerceIn(0,rows.lastIndex);notice=null}
    fun update(next:LyricTimingRow){change(rows.mapIndexed{i,r->if(i==selected)next else r})}
    fun select(index:Int){if(!usable()||index !in rows.indices)return;selected=index;edgeStart=true;loop=false
        rows[index].startMs?.let{center=it;seek(it)}}
    fun mark(start:Boolean,value:Long){val r=rows.getOrNull(selected)?:return
        if(!usable()||durationMs<=1)return
        val v=if(start)value.coerceIn(0,durationMs-1) else value.coerceIn(1,durationMs)
        update(if(start)r.copy(startMs=v,status=LyricTimingStatus.DRAFT) else r.copy(endMs=v,status=LyricTimingStatus.DRAFT));edgeStart=start}
    fun confirm():Boolean {
        if(!usable())return false
        val r=rows.getOrNull(selected)?:return false
        val next=rows.mapIndexed{i,item->if(i==selected)r.copy(status=LyricTimingStatus.MANUAL) else item}
        if(!LyricTiming.valid(next,durationMs)){notice="Проверьте границы и пересечение строк";return false}
        change(next);return true
    }
    fun nextLine(){if(selected<rows.lastIndex){selected++;edgeStart=true;loop=false}}
    fun close(){if(busy)return;if(rows!=initial)closeConfirm=true else currentClose()}
    LaunchedEffect(Unit){
        try{val wave=loadWave();if(currentAllowed())peaks=wave}catch(c:CancellationException){throw c}catch(_:Exception){}
    }
    DisposableEffect(player){
        val original=player.playbackParameters
        val originalMedia=player.currentMediaItem
        val listener=object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){playing=isPlaying}
            override fun onPlaybackParametersChanged(playbackParameters:PlaybackParameters){speed=playbackParameters.speed}
        }
        player.addListener(listener)
        onDispose{
            player.removeListener(listener)
            if(currentAllowed()&&player.currentMediaItem==originalMedia&&player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH))
                player.playbackParameters=original
        }
    }
    LaunchedEffect(selected){if(rows.isNotEmpty())list.animateScrollToItem(selected)}
    LaunchedEffect(positionMs,dragging,zoom){
        if(!dragging)scrub=positionMs.coerceIn(0,durationMs.coerceAtLeast(0))
        val span=(durationMs/zoom).coerceAtLeast(1)
        if(!dragging&&playing&&positionMs !in (center-span/2)..(center+span/2))center=positionMs
        val r=rows.getOrNull(selected)
        if(!dragging&&loop&&playing&&r?.startMs!=null&&r.endMs!=null&&r.endMs>r.startMs&&positionMs>=r.endMs)seek(r.startMs)
    }
    val span=(durationMs/zoom).coerceAtLeast(1)
    val left=(center-span/2).coerceIn(0,(durationMs-span).coerceAtLeast(0))
    val right=left+span
    LyricsExpandablePanel(onDismissRequest=::close,onBackRequest=::close,fullScreen=true){
        Column(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick=::close,enabled=!busy){Icon(Icons.AutoMirrored.Rounded.ArrowBack,"Назад",tint=accent)}
                Text("Синхронизация текста",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,color=accent)
                IconButton(onClick={restoreConfirm=true},enabled=!busy){Icon(Icons.Rounded.History,"Сбросить ручные интервалы")}
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleMedium)
                    Text("Редактор временных меток",style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)}
                Text("${rows.count{it.confirmed}}/${rows.size}",color=accent,style=MaterialTheme.typography.titleLarge)
            }
            LinearProgressIndicator(progress={rows.count{it.confirmed}.toFloat()/rows.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth().height(3.dp),color=accent)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(!realtime,{realtime=false},label={Text("Точная настройка")})
                FilterChip(realtime,{realtime=true;loop=false},label={Text("В реальном времени")})
            }
            Surface(modifier=Modifier.weight(1.7f),shape=RoundedCornerShape(18.dp),color=colors.surfaceContainerHigh){
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(row?.text.orEmpty(),style=MaterialTheme.typography.titleMedium,color=accent,fontWeight=FontWeight.Medium,
                        modifier=Modifier.heightIn(max=90.dp).verticalScroll(rememberScrollState()).testTag("timing-selected-text"))
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(timingLabel(scrub),style=MaterialTheme.typography.headlineSmall,color=accent,modifier=Modifier.weight(1f))
                        IconButton(onClick={if(usable()&&player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)){if(playing)player.pause() else player.play()}},enabled=!busy){
                            Icon(if(playing)Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing)"Пауза" else "Воспроизвести")}
                        TextButton(onClick={if(usable()&&player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)){
                            val next=if(speed>.9f).5f else if(speed<.7f).75f else 1f
                            player.playbackParameters=PlaybackParameters(next,1f)
                        }}){Text("${speed}×")}
                    }
                    val wave=peaks;val playhead=scrub
                    Canvas(Modifier.fillMaxWidth().height(76.dp).testTag("timing-wave")
                        .pointerInput(left,right,selected,edgeStart){
                            detectTapGestures{p->val v=left+(p.x/size.width).coerceIn(0f,1f).times(span).toLong();scrub=v;seek(v)}
                        }.pointerInput(left,right,selected){
                            var movingStart=false
                            detectDragGestures(onDragStart={p->
                                dragging=true;dragSnapshot=rows
                                val at=left+(p.x/size.width).coerceIn(0f,1f).times(span).toLong()
                                val r=rows.getOrNull(selected)
                                movingStart=if(r?.startMs==null)true else if(r.endMs==null)false else abs(at-r.startMs)<=abs(at-r.endMs)
                                edgeStart=movingStart
                            },onDragEnd={dragging=false;dragSnapshot?.let{if(it!=rows)undo=(undo+listOf(it)).takeLast(40)};dragSnapshot=null;seek(scrub)},onDragCancel={dragging=false;dragSnapshot?.let{rows=it};dragSnapshot=null}){change,_->
                                change.consume();val at=left+(change.position.x/size.width).coerceIn(0f,1f).times(span).toLong()
                                scrub=at;mark(movingStart,at)
                            }
                        }){
                        fun x(v:Long)=((v-left).toDouble()/span*size.width).toFloat()
                        row?.let{r->if(r.startMs!=null&&r.endMs!=null&&r.endMs>r.startMs){
                            val a=x(r.startMs).coerceIn(0f,size.width);val b=x(r.endMs).coerceIn(0f,size.width)
                            if(b>a)drawRect(accent.copy(alpha=.18f),Offset(a,0f),Size(b-a,size.height))
                        }}
                        if(wave.isNotEmpty())for(i in ((left*wave.size/durationMs.coerceAtLeast(1)).toInt().coerceIn(0,wave.lastIndex))..((right*wave.size/durationMs.coerceAtLeast(1)).toInt().coerceIn(0,wave.lastIndex))){
                            val time=i.toLong()*durationMs/wave.size;val px=x(time)
                            if(px in 0f..size.width){
                                val h=wave[i].coerceIn(0f,1f)*size.height*.45f
                                drawLine(if(row?.startMs?.let{time>=it}==true&&row?.endMs?.let{time<it}==true)accent else colors.onSurfaceVariant,
                                    Offset(px,size.height/2-h),Offset(px,size.height/2+h),strokeWidth=2.dp.toPx())
                            }
                        }
                        listOfNotNull(row?.startMs,row?.endMs).forEach{v->if(v in left..right)drawLine(accent,Offset(x(v),0f),Offset(x(v),size.height),3.dp.toPx())}
                        if(playhead in left..right)drawLine(colors.onSurface,Offset(x(playhead),0f),Offset(x(playhead),size.height),1.5.dp.toPx())
                    }
                    if(peaks.isEmpty())Text("Звуковая волна пока недоступна",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                    Slider(value=(scrub.toDouble()/durationMs.coerceAtLeast(1)).toFloat().coerceIn(0f,1f),
                        onValueChange={dragging=true;scrub=(it*durationMs).toLong()},onValueChangeFinished={dragging=false;center=scrub;seek(scrub)},enabled=!busy)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Text(timingLabel(left),style=MaterialTheme.typography.labelSmall)
                        TextButton(onClick={zoom=if(zoom>=16)1 else zoom*2;center=scrub}){Text("Масштаб ${zoom}×")}
                        Text(timingLabel(right),style=MaterialTheme.typography.labelSmall)
                    }
                    if(realtime){
                        Button(onClick={
                            val r=rows.getOrNull(selected)?:return@Button
                            if(!usable())return@Button
                            if(edgeStart){update(r.copy(startMs=player.currentPosition.coerceIn(0,durationMs-1),endMs=null,status=LyricTimingStatus.DRAFT));edgeStart=false}
                            else {
                                val candidate=r.copy(endMs=player.currentPosition,status=LyricTimingStatus.MANUAL)
                                val next=rows.mapIndexed{i,item->if(i==selected)candidate else item}
                                if(LyricTiming.valid(next,durationMs)){change(next);nextLine();edgeStart=true}
                                else notice="Проверьте начало и конец"
                            }
                        },modifier=Modifier.fillMaxWidth(),enabled=!busy&&row!=null){Text(if(edgeStart)"Начало строки" else "Конец строки")}
                    }else{
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            OutlinedButton(onClick={mark(true,player.currentPosition)},modifier=Modifier.weight(1f),enabled=!busy&&row!=null){Text("Начало")}
                            OutlinedButton(onClick={mark(false,player.currentPosition)},modifier=Modifier.weight(1f),enabled=!busy&&row!=null){Text("Конец")}
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf(true,false).forEach{start->
                                Surface(Modifier.weight(1f).clickable{edgeStart=start;(if(start)row?.startMs else row?.endMs)?.let{center=it;seek(it)}},
                                    shape=RoundedCornerShape(10.dp),color=if(edgeStart==start)accent.copy(alpha=.12f) else colors.surfaceContainerHighest){
                                    Column(Modifier.padding(8.dp)){Text(if(start)"Начало" else "Конец",style=MaterialTheme.typography.labelMedium)
                                        Text(timingLabel(if(start)row?.startMs else row?.endMs),style=MaterialTheme.typography.titleLarge,color=if(edgeStart==start)accent else colors.onSurface)}
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            listOf(-500L,-100L,100L,500L).forEach{delta->
                                TextButton(onClick={val base=(if(edgeStart)row?.startMs else row?.endMs)?:scrub;val v=(base+delta).coerceIn(0,durationMs);mark(edgeStart,v);seek(v)},enabled=!busy){
                                    Text((if(delta>0)"+" else "−")+(abs(delta)/1000f).toString().replace('.',','))
                                }
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(if(row?.startMs!=null&&row.endMs!=null&&row.endMs>row.startMs)
                                "Длина: "+String.format(Locale.ROOT,"%.1f с",(row.endMs-row.startMs)/1000.0) else "Укажите границы",
                                Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                            FilterChip(loop,{loop=!loop;if(loop)row?.startMs?.let{seek(it);if(usable()&&player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))player.play()}},
                                enabled=row?.startMs!=null&&row.endMs!=null&&row.endMs>row.startMs,label={Text("Цикл")})
                        }
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("Строки композиции",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                IconButton(onClick={if(undo.isNotEmpty()){redo=(redo+listOf(rows)).takeLast(40);rows=undo.last();undo=undo.dropLast(1);selected=selected.coerceIn(0,rows.lastIndex)}},enabled=!busy&&undo.isNotEmpty()){Icon(Icons.Rounded.Undo,"Отменить")}
                IconButton(onClick={if(redo.isNotEmpty()){undo=(undo+listOf(rows)).takeLast(40);rows=redo.last();redo=redo.dropLast(1);selected=selected.coerceIn(0,rows.lastIndex)}},enabled=!busy&&redo.isNotEmpty()){Icon(Icons.Rounded.Redo,"Повторить")}
                IconButton(onClick={val i=((selected+1 until rows.size).toList()+(0..selected).toList()).firstOrNull{!rows[it].confirmed};if(i!=null)select(i)},enabled=!busy){Icon(Icons.Rounded.SkipNext,"Следующая неподтверждённая")}
            }
            LazyColumn(state=list,modifier=Modifier.weight(1f).fillMaxWidth().testTag("timing-rows"),verticalArrangement=Arrangement.spacedBy(4.dp)){
                itemsIndexed(rows){i,r->
                    Surface(Modifier.fillMaxWidth().clickable{select(i)},shape=RoundedCornerShape(12.dp),
                        color=if(i==selected)accent.copy(alpha=.12f) else colors.surfaceContainerHigh){
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Icon(when{r.confirmed->Icons.Rounded.CheckCircle;r.startMs!=null||r.endMs!=null->Icons.Rounded.ErrorOutline;else->Icons.Rounded.RadioButtonUnchecked},null,
                                tint=if(r.confirmed)colors.tertiary else if(i==selected)accent else colors.onSurfaceVariant)
                            Column(Modifier.weight(1f)){
                                Text(r.text,color=if(i==selected)accent else colors.onSurface)
                                Text(if(r.startMs==null&&r.endMs==null)"Не синхронизирована" else timingLabel(r.startMs)+" – "+timingLabel(r.endMs)+
                                    if(r.status==LyricTimingStatus.AI)" · AI" else if(r.status==LyricTimingStatus.MANUAL)" · вручную" else "",
                                    style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                            }
                            if(i==selected)IconButton(onClick={update(LyricTimingRow(r.text,status=LyricTimingStatus.DRAFT))},enabled=!busy){Icon(Icons.Rounded.DeleteOutline,"Очистить метки")}
                        }
                    }
                }
            }
            var toolsOpen by remember{mutableStateOf(false)}
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={toolsOpen=true},enabled=!busy&&row!=null){Text("Инструменты")}
                Box{
                    DropdownMenu(expanded=toolsOpen,onDismissRequest={toolsOpen=false}){
                        for((label,range) in listOf("Строку" to selected..selected,"Последующие" to selected..rows.lastIndex,"Все строки" to rows.indices)){
                            for(delta in listOf(-100L,100L))DropdownMenuItem(text={Text(label+if(delta<0)" −0,1 с" else " +0,1 с")},onClick={
                                toolsOpen=false;val shifted=LyricTiming.shift(rows,range,delta,durationMs);if(shifted!=null)change(shifted) else notice="Сдвиг выходит за допустимые границы"})
                        }
                        DropdownMenuItem(text={Text("Разделить строку")},enabled=row?.text?.contains(' ')==true,onClick={toolsOpen=false;splitAt=0;splitOpen=true})
                        DropdownMenuItem(text={Text("Объединить со следующей")},enabled=selected<rows.lastIndex,onClick={
                            toolsOpen=false;val a=rows[selected];val b=rows[selected+1]
                            change(rows.take(selected)+LyricTimingRow(a.text+" "+b.text,a.startMs,b.endMs,LyricTimingStatus.DRAFT)+rows.drop(selected+2))
                        })
                    }
                }
                Spacer(Modifier.weight(1f))
                if(!realtime)TextButton(onClick={if(confirm())nextLine()},enabled=!busy&&row?.startMs!=null&&row.endMs!=null){Text("Подтвердить")}
            }
            (notice?:message)?.let{Text(it,color=colors.error,style=MaterialTheme.typography.bodySmall)}
            Button(onClick={if(usable())onSave(rows)},enabled=!busy&&valid,modifier=Modifier.fillMaxWidth().padding(bottom=6.dp).testTag("timing-save"),
                colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=colors.onPrimary)){
                Text(if(busy)"Сохранение…" else "Сохранить синхронизацию")
            }
        }
        if(closeConfirm)AlertDialog(onDismissRequest={closeConfirm=false},title={Text("Выйти без сохранения?")},
            confirmButton={TextButton(onClick={closeConfirm=false;currentClose()}){Text("Выйти")}},
            dismissButton={TextButton(onClick={closeConfirm=false}){Text("Продолжить")}})
        if(restoreConfirm)AlertDialog(onDismissRequest={restoreConfirm=false},title={Text("Удалить ручную синхронизацию?")},
            text={Text("Исходный текст и прежние AI/LRC метки сохранятся.")},
            confirmButton={TextButton(onClick={restoreConfirm=false;if(usable())onSave(null)}){Text("Удалить")}},
            dismissButton={TextButton(onClick={restoreConfirm=false}){Text("Отмена")}})
        if(splitOpen&&row!=null){
            val positions=row.text.indices.filter{row.text[it]==' '&&it>0&&it<row.text.lastIndex&&row.text[it-1]!=' '&&row.text[it+1]!=' '}
            AlertDialog(onDismissRequest={splitOpen=false},title={Text("Разделить строку")},
                text={Column{if(positions.isNotEmpty()){val p=positions[splitAt.coerceIn(0,positions.lastIndex)]
                    Text(row.text.substring(0,p));HorizontalDivider();Text(row.text.substring(p+1))
                    if(positions.size>1)Slider(value=splitAt.toFloat(),onValueChange={splitAt=it.toInt()},valueRange=0f..positions.lastIndex.toFloat(),steps=(positions.size-2).coerceAtLeast(0))}}},
                confirmButton={TextButton(enabled=positions.isNotEmpty(),onClick={
                    val p=positions[splitAt.coerceIn(0,positions.lastIndex)]
                    change(rows.take(selected)+listOf(LyricTimingRow(row.text.substring(0,p),row.startMs,status=LyricTimingStatus.DRAFT),
                        LyricTimingRow(row.text.substring(p+1),endMs=row.endMs,status=LyricTimingStatus.DRAFT))+rows.drop(selected+1));splitOpen=false
                }){Text("Разделить")}},dismissButton={TextButton(onClick={splitOpen=false}){Text("Отмена")}})
        }
    }
}
