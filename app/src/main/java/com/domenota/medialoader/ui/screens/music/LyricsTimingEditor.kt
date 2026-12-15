package com.domenota.medialoader.ui.screens.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.BorderStroke
import com.domenota.medialoader.ui.components.AppSlider as Slider
import com.domenota.medialoader.ui.components.EditorWindow
import com.domenota.medialoader.ui.components.AudioEditorViewport
import com.domenota.medialoader.ui.components.waveformColumnPeaks
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.contentDescription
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
    busy:Boolean,title:String,allowed:()->Boolean,loadWave:suspend ((FloatArray)->Unit)->FloatArray,
    onClose:()->Unit,message:String?,onSave:(List<LyricTimingRow>?)->Unit) {
    val accent=musicPlaybackAccent;val colors=MaterialTheme.colorScheme
    val currentAllowed by rememberUpdatedState(allowed)
    val currentBusy by rememberUpdatedState(busy)
    val currentClose by rememberUpdatedState(onClose)
    var rows by remember{mutableStateOf(initial)}
    // Repair missing intervals first; once coverage is complete, review the
    // earliest unconfirmed interval instead of reopening a confirmed row.
    var selected by remember{mutableIntStateOf(LyricTiming.missingIndices(initial).firstOrNull()
        ?:initial.indexOfFirst{!it.confirmed}.takeIf{it>=0}?:0)}
    var missingOnly by remember{mutableStateOf(LyricTiming.missingIndices(initial).isNotEmpty() && initial.any{LyricTiming.hasInterval(it)})}
    var edgeStart by remember{mutableStateOf(true)}
    var realtime by remember{mutableStateOf(false)}
    var loop by remember{mutableStateOf(false)}
    var zoom by remember{mutableIntStateOf(1)}
    var center by remember{mutableLongStateOf(positionMs)}
    var scrub by remember{mutableLongStateOf(positionMs)}
    var dragging by remember{mutableStateOf(false)}
    var dragSnapshot by remember{mutableStateOf<List<LyricTimingRow>?>(null)}
    var peaks by remember{mutableStateOf(FloatArray(0))}
    var waveLoading by remember{mutableStateOf(true)}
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
    val missing=remember(rows){LyricTiming.missingIndices(rows)}
    val visible=remember(rows,missingOnly,missing){if(missingOnly)missing else rows.indices.toList()}
    val row=rows.getOrNull(selected)
    // Only explicit edits become manual. Unchanged AI drafts retain provenance.
    val saveRows=remember(rows,initial){
        rows.map{r->
            if(r.status==LyricTimingStatus.DRAFT&&LyricTiming.hasInterval(r)&&r !in initial)
                r.copy(status=LyricTimingStatus.MANUAL) else r
        }
    }
    val valid=LyricTiming.valid(saveRows,durationMs)
    fun usable()=!currentBusy&&currentAllowed()
    fun seek(value:Long){if(usable()&&player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        player.seekTo(value.coerceIn(0,(durationMs-1).coerceAtLeast(0)))}
    fun change(next:List<LyricTimingRow>){if(!usable()||next==rows)return;if(!dragging)undo=(undo+listOf(rows)).takeLast(40);redo=emptyList();rows=next
        selected=selected.coerceIn(0,rows.lastIndex);notice=null}
    fun update(next:LyricTimingRow){change(rows.mapIndexed{i,r->if(i==selected)next else r})}
    fun select(index:Int){if(!usable()||index !in rows.indices)return;selected=index;edgeStart=true;loop=false
        val target=LyricTiming.repairPosition(rows,index).coerceIn(0,(durationMs-1).coerceAtLeast(0))
        center=target;scrub=target;seek(target)}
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
    fun nextLine(){
        val pending=LyricTiming.missingIndices(rows)
        val next=if(missingOnly)pending.firstOrNull{it>selected}?:pending.firstOrNull{it!=selected} else (selected+1).takeIf{it in rows.indices}
        if(next!=null)select(next) else if(missingOnly&&pending.isEmpty())missingOnly=false
    }
    fun close(){if(busy)return;if(rows!=initial)closeConfirm=true else currentClose()}
    LaunchedEffect(Unit){
        try{val wave=loadWave{preview->if(currentAllowed())peaks=preview};if(currentAllowed()&&wave.isNotEmpty())peaks=wave}catch(c:CancellationException){throw c}catch(_:Exception){}finally{waveLoading=false}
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
    LaunchedEffect(selected,visible){val index=visible.indexOf(selected);if(index>=0)list.animateScrollToItem(index)}
    LaunchedEffect(Unit){if(missingOnly)select(selected)}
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
    EditorWindow(onDismissRequest=::close){
        Surface(Modifier.fillMaxSize(),color=colors.surface){
        BoxWithConstraints(Modifier.fillMaxSize()){
        val smallWindow=maxHeight<580.dp
        val panelMax=(maxHeight-240.dp).coerceAtLeast(104.dp)
        Column(Modifier.fillMaxSize().padding(horizontal=12.dp,vertical=4.dp).testTag("timing-screen"),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick=::close,enabled=!busy){Icon(Icons.AutoMirrored.Rounded.ArrowBack,"Назад",tint=accent)}
                Text("Синхронизация текста",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,color=accent)
                IconButton(onClick={restoreConfirm=true},enabled=!busy){Icon(Icons.Rounded.History,"Сбросить ручные интервалы")}
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text("Синхронизировано: ${rows.size-missing.size}/${rows.size}",color=accent,style=MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(progress={(rows.size-missing.size).toFloat()/rows.size.coerceAtLeast(1)},modifier=Modifier.fillMaxWidth().height(3.dp),color=accent)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(!realtime,{realtime=false},modifier=Modifier.weight(1f),label={Text("Точная настройка",maxLines=1)})
                FilterChip(realtime,{realtime=true;loop=false},modifier=Modifier.weight(1f),label={Text("В реальном времени",maxLines=1)})
            }
            Surface(modifier=Modifier.fillMaxWidth().then(if(smallWindow)Modifier.heightIn(max=panelMax) else Modifier),shape=RoundedCornerShape(18.dp),color=colors.surfaceContainerHigh){
                Column(Modifier.fillMaxWidth().then(if(smallWindow)Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(row?.text.orEmpty(),style=MaterialTheme.typography.titleMedium,color=accent,fontWeight=FontWeight.Medium,
                        modifier=Modifier.heightIn(max=48.dp).verticalScroll(rememberScrollState()).testTag("timing-selected-text"))
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(timingLabel(scrub),style=MaterialTheme.typography.headlineSmall,color=accent,modifier=Modifier.weight(1f))
                        IconButton(onClick={if(usable()&&player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)){if(playing)player.pause() else player.play()}},enabled=!busy){
                            Icon(if(playing)Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(playing)"Пауза" else "Воспроизвести")}
                        TextButton(onClick={if(usable()&&player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)){
                            val next=if(speed>.9f).5f else if(speed<.7f).75f else 1f
                            player.playbackParameters=PlaybackParameters(next,1f)
                        }}){Text("${speed}×")}
                        TextButton(onClick={zoom=if(zoom>=16)1 else zoom*2
                            center=(if(edgeStart)row?.startMs else row?.endMs)?:scrub},
                            modifier=Modifier.testTag("timing-zoom").semantics{contentDescription="Масштаб ${zoom}×"}){Text("${zoom}×")}
                    }
                    val wave=peaks;val playhead=scrub
                    Canvas(Modifier.fillMaxWidth().height(58.dp).testTag("timing-wave")
                        .pointerInput(left,right,selected,edgeStart){
                            detectTapGestures{p->val v=left+(p.x/size.width).coerceIn(0f,1f).times(span).toLong();scrub=v;seek(v)}
                        }.pointerInput(zoom,selected,durationMs){
                            var movingStart:Boolean?=null
                            var panStart=0L
                            var totalDx=0f
                            var gestureLeft=0L
                            detectDragGestures(onDragStart={p->
                                dragging=true;dragSnapshot=rows;totalDx=0f
                                gestureLeft=AudioEditorViewport.centeredStart(center,durationMs,span)
                                panStart=gestureLeft
                                val r=rows.getOrNull(selected)
                                val a=r?.startMs?.let{AudioEditorViewport.xFor(it,size.width.toFloat(),gestureLeft,span)}
                                val b=r?.endMs?.let{AudioEditorViewport.xFor(it,size.width.toFloat(),gestureLeft,span)}
                                val near=24.dp.toPx()
                                movingStart=when{
                                    a!=null&&abs(a-p.x)<=near&&(b==null||abs(a-p.x)<=abs(b-p.x))->true
                                    b!=null&&abs(b-p.x)<=near->false
                                    else->null
                                }
                                movingStart?.let{edgeStart=it}
                            },onDragEnd={dragging=false;dragSnapshot?.let{if(it!=rows)undo=(undo+listOf(it)).takeLast(40)};dragSnapshot=null
                                if(movingStart!=null)seek(scrub)
                            },onDragCancel={dragging=false;dragSnapshot?.let{rows=it};dragSnapshot=null}){change,delta->
                                change.consume()
                                val marker=movingStart
                                if(marker!=null){
                                    val at=AudioEditorViewport.timeAt(change.position.x,size.width.toFloat(),gestureLeft,span,durationMs)
                                    scrub=at;mark(marker,at)
                                }else{
                                    totalDx+=delta.x
                                    center=AudioEditorViewport.pan(panStart,totalDx,size.width.toFloat(),span,durationMs)+span/2
                                }
                            }
                        }){
                        fun x(v:Long)=((v-left).toDouble()/span*size.width).toFloat()
                        row?.let{r->if(r.startMs!=null&&r.endMs!=null&&r.endMs>r.startMs){
                            val a=x(r.startMs).coerceIn(0f,size.width);val b=x(r.endMs).coerceIn(0f,size.width)
                            if(b>a)drawRect(accent.copy(alpha=.18f),Offset(a,0f),Size(b-a,size.height))
                        }}
                        val visible=AudioEditorViewport.visiblePeaks(wave.asList(),durationMs,left,right)
                        if(visible.isNotEmpty()){
                            val columns=(size.width/3.dp.toPx()).toInt().coerceIn(1,visible.size)
                            val values=waveformColumnPeaks(visible,columns)
                            val slot=size.width/columns
                            values.forEachIndexed{i,value->
                                val time=left+((i+.5)*span/columns).toLong()
                                val px=(i+.5f)*slot
                                val h=value.coerceIn(0f,1f)*size.height*.45f
                                drawLine(if(row?.startMs?.let{time>=it}==true&&row?.endMs?.let{time<it}==true)accent else colors.onSurfaceVariant,
                                    Offset(px,size.height/2-h),Offset(px,size.height/2+h),strokeWidth=(slot*.57f).coerceAtMost(2.dp.toPx()))
                            }
                        }
                        listOfNotNull(row?.startMs,row?.endMs).forEach{v->if(v in left..right)drawLine(accent,Offset(x(v),0f),Offset(x(v),size.height),3.dp.toPx())}
                        if(playhead in left..right)drawLine(colors.onSurface,Offset(x(playhead),0f),Offset(x(playhead),size.height),1.5.dp.toPx())
                    }
                    if(!realtime)Row(Modifier.fillMaxWidth().testTag("timing-nudges"),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        listOf(-500L,-100L,100L,500L).forEach{delta->
                            TimingNudgeButton(delta,Modifier.weight(1f),!busy&&row!=null,accent){
                                val r=rows.getOrNull(selected)
                                val base=(if(edgeStart)r?.startMs else r?.endMs)?:scrub
                                val v=(base+delta).coerceIn(0,durationMs)
                                mark(edgeStart,v);center=v;seek(v)
                            }
                        }
                    }
                    if(peaks.isEmpty())Text(if(waveLoading)"Загрузка звуковой волны…" else "Звуковая волна недоступна",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                    Slider(value=(scrub.toDouble()/durationMs.coerceAtLeast(1)).toFloat().coerceIn(0f,1f),
                        onValueChange={dragging=true;scrub=(it*durationMs).toLong()},onValueChangeFinished={dragging=false;center=scrub;seek(scrub)},enabled=!busy,accentColor=accent,modifier=Modifier.testTag("timing-seek"))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Text(timingLabel(left),style=MaterialTheme.typography.labelSmall)
                        Text("Шкала: ${zoom}×",style=MaterialTheme.typography.labelSmall)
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
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf(true,false).forEach{start->
                                Surface(Modifier.weight(1f).clickable{edgeStart=start;(if(start)row?.startMs else row?.endMs)?.let{center=it;seek(it)}},
                                    shape=RoundedCornerShape(10.dp),color=if(edgeStart==start)accent.copy(alpha=.12f) else colors.surfaceContainerHighest){
                                    Row(Modifier.padding(start=8.dp,top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text(if(start)"Начало" else "Конец",style=MaterialTheme.typography.labelSmall)
                                            Text(timingLabel(if(start)row?.startMs else row?.endMs),style=MaterialTheme.typography.titleMedium,color=if(edgeStart==start)accent else colors.onSurface)
                                        }
                                        IconButton(onClick={mark(start,player.currentPosition)},enabled=!busy&&row!=null,
                                            modifier=Modifier.size(40.dp)){Icon(Icons.Rounded.Add,if(start)"Установить начало" else "Установить конец")}
                                    }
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
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(!missingOnly,{missingOnly=false},label={Text("Все: ${rows.size}",maxLines=1)})
                FilterChip(missingOnly,{missingOnly=true;if(missing.isNotEmpty())select(missing.first())},
                    label={Text("Без интервала: ${missing.size}",maxLines=1)})
                Spacer(Modifier.weight(1f))
                if(missing.isNotEmpty()){
                    IconButton(onClick={select(missing.lastOrNull{it<selected}?:missing.last())},enabled=!busy){
                        Icon(Icons.Rounded.KeyboardArrowUp,"Предыдущая строка без интервала")
                    }
                    IconButton(onClick={select(missing.firstOrNull{it>selected}?:missing.first())},enabled=!busy){
                        Icon(Icons.Rounded.KeyboardArrowDown,"Следующая строка без интервала")
                    }
                }
            }
            LazyColumn(state=list,modifier=Modifier.weight(1f).fillMaxWidth().testTag("timing-rows"),verticalArrangement=Arrangement.spacedBy(4.dp)){
                if(visible.isEmpty())item{Text("Все строки синхронизированы",color=accent,modifier=Modifier.padding(8.dp))}
                itemsIndexed(visible,key={_,index->index}){_,i->
                    val r=rows[i]
                    Surface(Modifier.fillMaxWidth().clickable{select(i)},shape=RoundedCornerShape(12.dp),
                        color=if(i==selected)accent.copy(alpha=.12f) else colors.surfaceContainerHigh){
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Icon(when{LyricTiming.hasInterval(r)->Icons.Rounded.CheckCircle;r.startMs!=null||r.endMs!=null->Icons.Rounded.ErrorOutline;else->Icons.Rounded.RadioButtonUnchecked},null,
                                tint=if(LyricTiming.hasInterval(r))colors.tertiary else if(i==selected)accent else colors.onSurfaceVariant)
                            Column(Modifier.weight(1f)){
                                Text("${i+1}: ${r.text}",color=if(i==selected)accent else colors.onSurface)
                                Text(if(r.startMs==null&&r.endMs==null)"Не синхронизирована" else timingLabel(r.startMs)+" – "+timingLabel(r.endMs)+
                                    if(r.status==LyricTimingStatus.AI)" (AI)" else if(r.status==LyricTimingStatus.MANUAL)" (вручную)" else "",
                                    style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                            }
                            if(i==selected)IconButton(onClick={update(LyricTimingRow(r.text,status=LyricTimingStatus.DRAFT))},enabled=!busy){Icon(Icons.Rounded.DeleteOutline,"Очистить метки")}
                        }
                    }
                }
            }
            }
            // Footer is measured outside the weighted editor body: even a very
            // long line or a short window cannot push the save action off-screen.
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
            Button(onClick={if(usable())onSave(saveRows)},enabled=!busy&&valid,modifier=Modifier.fillMaxWidth().padding(bottom=4.dp).testTag("timing-save"),
                colors=ButtonDefaults.buttonColors(containerColor=accent,contentColor=colors.onPrimary)){
                Text(if(busy)"Сохранение…" else "Сохранить синхронизацию")
            }
        }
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

@Composable
private fun TimingNudgeButton(delta:Long,modifier:Modifier,enabled:Boolean,accent:androidx.compose.ui.graphics.Color,onNudge:()->Unit){
    val latest by rememberUpdatedState(onNudge)
    val scope=rememberCoroutineScope()
    val label=(if(delta>0)"+" else "−")+(abs(delta)/1000f).toString().replace('.',',')+" с"
    Surface(modifier.height(40.dp).testTag("timing-nudge-$delta")
        .then(if(enabled)Modifier.pointerInput(delta){
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                down.consume()
                // Initial step on press, then repeat after a deliberate hold.
                latest()
                val repeating=scope.launch{delay(400);while(true){latest();delay(100)}}
                try{var pressed=true;while(pressed){val event=awaitPointerEvent();pressed=event.changes.any{it.pressed};event.changes.forEach{it.consume()}}}
                finally{repeating.cancel()}
            }
        }else Modifier)
        .semantics{if(enabled)onClick{latest();true}else disabled()},
        shape=RoundedCornerShape(8.dp),border=BorderStroke(1.dp,accent.copy(alpha=if(enabled).65f else .25f)),
        color=MaterialTheme.colorScheme.surfaceContainerHigh){
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
            Text(label,color=accent.copy(alpha=if(enabled)1f else .4f),style=MaterialTheme.typography.labelMedium,maxLines=1)
        }
    }
}
