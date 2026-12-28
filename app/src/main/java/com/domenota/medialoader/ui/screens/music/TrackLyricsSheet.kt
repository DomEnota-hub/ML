package com.domenota.medialoader.ui.screens.music

import androidx.compose.animation.core.animate
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.playback.*
import com.domenota.medialoader.data.storage.HistoricalRecoverySignals
import com.domenota.medialoader.ui.components.InAppNoticeHost
import com.domenota.medialoader.ui.components.MusicSyncProgress
import com.domenota.medialoader.ui.theme.musicPlaybackAccent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean


internal enum class LyricsPanelPosition { HIDDEN, NORMAL, FULL }

/** Height measured upwards from the safe bottom edge; gesture release is position-based. */
internal object LyricsPanelAnchors {
    fun normal(full:Float)=full*.65f
    fun target(height:Float,full:Float):LyricsPanelPosition {
        val ordinary=normal(full)
        return when {
            height<ordinary*.5f->LyricsPanelPosition.HIDDEN
            height>=ordinary+(full-ordinary)*.5f->LyricsPanelPosition.FULL
            else->LyricsPanelPosition.NORMAL
        }
    }
    fun height(position:LyricsPanelPosition,full:Float)=when(position){
        LyricsPanelPosition.HIDDEN->0f
        LyricsPanelPosition.NORMAL->normal(full)
        LyricsPanelPosition.FULL->full
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LyricsExpandablePanel(onDismissRequest:()->Unit,onBackRequest:()->Unit,fullScreen:Boolean=false,content:@Composable ()->Unit) {
    val hostView=LocalView.current
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    val scope=rememberCoroutineScope()
    var settled by rememberSaveable(fullScreen){mutableStateOf(if(fullScreen)LyricsPanelPosition.FULL.name else LyricsPanelPosition.NORMAL.name)}
    Dialog(onDismissRequest=onBackRequest,properties=DialogProperties(
        dismissOnBackPress=true,dismissOnClickOutside=false,usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        com.domenota.medialoader.ui.theme.TransparentWindowNavigation()
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha=.24f))){
            // The dialog may dispatch zero/consumed Compose navigation insets on
            // some edge-to-edge devices. Combine native window geometry and Compose
            // safeDrawing (including IME), by maximum, never by summing padding.
            val dialogView=LocalView.current
            val configuration=LocalConfiguration.current
            val density=LocalDensity.current
            // The first composition can precede both dialog attachment and the
            // OEM navigation-bar inset dispatch. Read again after layout, not
            // just once per configuration. Do not replace any framework listener.
            fun readNativeInsets():androidx.core.graphics.Insets {
                val types=WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.tappableElement()
                val host=ViewCompat.getRootWindowInsets(hostView)?.getInsetsIgnoringVisibility(types)
                val dialog=ViewCompat.getRootWindowInsets(dialogView)?.getInsetsIgnoringVisibility(types)
                val metrics=if(Build.VERSION.SDK_INT>=30) {
                    hostView.context.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.windowInsets
                        ?.let{WindowInsetsCompat.toWindowInsetsCompat(it).getInsetsIgnoringVisibility(types)}
                }else null
                val all=listOfNotNull(host,dialog,metrics)
                val reportedBottom=all.maxOfOrNull{it.bottom}?:0
                // Some OEM edge-to-edge dialogs report zero despite three-button
                // navigation. Reserve the platform navigation dimension in portrait
                // only when all native sources are zero; union rather than add.
                val bottom=if(configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT){
                    val res=hostView.resources
                    val id=res.getIdentifier("navigation_bar_height","dimen","android")
                    // Native sources can also return an undersized nonzero value.
                    // The resource follows the device navigation mode. Reserve at
                    // least that height, not an extra additive inset.
                    maxOf(reportedBottom,if(id!=0)res.getDimensionPixelSize(id) else with(density){48.dp.roundToPx()})
                }else reportedBottom
                return androidx.core.graphics.Insets.of(all.maxOfOrNull{it.left}?:0,
                    all.maxOfOrNull{it.top}?:0,all.maxOfOrNull{it.right}?:0,bottom)
            }
            var nativeGeometry by remember(configuration,hostView,dialogView,density){
                mutableStateOf(readNativeInsets())
            }
            DisposableEffect(configuration,hostView,dialogView,density){
                fun refresh(){
                    val updated=readNativeInsets()
                    if(updated!=nativeGeometry)nativeGeometry=updated
                }
                val observer=dialogView.viewTreeObserver
                val listener=android.view.ViewTreeObserver.OnGlobalLayoutListener { refresh() }
                val attachment=object:android.view.View.OnAttachStateChangeListener{
                    override fun onViewAttachedToWindow(view:android.view.View){refresh()}
                    override fun onViewDetachedFromWindow(view:android.view.View)=Unit
                }
                observer.addOnGlobalLayoutListener(listener)
                dialogView.addOnAttachStateChangeListener(attachment)
                refresh()
                onDispose {
                    dialogView.removeOnAttachStateChangeListener(attachment)
                    if(observer.isAlive)observer.removeOnGlobalLayoutListener(listener)
                    else if(dialogView.viewTreeObserver.isAlive)dialogView.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                }
            }
            val nativeInsets=WindowInsets(left=nativeGeometry.left,top=nativeGeometry.top,
                right=nativeGeometry.right,bottom=nativeGeometry.bottom)
            val safeInsets=WindowInsets.safeDrawing.union(WindowInsets.navigationBarsIgnoringVisibility)
                .union(WindowInsets.tappableElement).union(nativeInsets)
            BoxWithConstraints(Modifier.fillMaxSize().padding(safeInsets.asPaddingValues())){
                val density=LocalDensity.current
                val full=with(density){maxHeight.toPx()}.coerceAtLeast(1f)
                var height by remember(full){mutableFloatStateOf(LyricsPanelAnchors.height(LyricsPanelPosition.valueOf(settled),full))}
                var animation by remember(full){mutableStateOf<Job?>(null)}
                DisposableEffect(full){onDispose{animation?.cancel()}}
                fun settle(target:LyricsPanelPosition) {
                    animation?.cancel()
                    if(target!=LyricsPanelPosition.HIDDEN)settled=target.name
                    animation=scope.launch {
                        animate(initialValue=height,targetValue=LyricsPanelAnchors.height(target,full),animationSpec=tween(220)){value,_->height=value}
                        if(target==LyricsPanelPosition.HIDDEN)latestDismiss()
                    }
                }
                val drag=rememberDraggableState{delta->height=(height-delta).coerceIn(0f,full)}
                val panelHeight=with(density){height.coerceIn(0f,full).toDp()}.coerceAtMost(maxHeight)
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.fillMaxWidth().weight(1f).clickable(
                        interactionSource=remember{MutableInteractionSource()},indication=null,onClick=onDismissRequest)
                        .semantics{contentDescription="Закрыть текст песни"})
                    Surface(Modifier.fillMaxWidth().height(panelHeight),
                        shape=if(fullScreen)RoundedCornerShape(0.dp) else RoundedCornerShape(topStart=24.dp,topEnd=24.dp),
                        color=if(fullScreen)MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.fillMaxSize().clipToBounds()){
                            if(!fullScreen)Box(Modifier.fillMaxWidth().height(40.dp).testTag("lyrics-panel-handle").draggable(
                                state=drag,orientation=Orientation.Vertical,
                                onDragStarted={animation?.cancel()},
                                onDragStopped={settle(LyricsPanelAnchors.target(height,full))}
                            ).semantics{
                                contentDescription="Высота текста песни"
                                customActions=listOf(
                                    CustomAccessibilityAction("Развернуть"){settle(LyricsPanelPosition.FULL);true},
                                    CustomAccessibilityAction("Свернуть"){settle(LyricsPanelPosition.NORMAL);true},
                                    CustomAccessibilityAction("Закрыть"){settle(LyricsPanelPosition.HIDDEN);true})
                            },contentAlignment=Alignment.Center){
                                Box(Modifier.width(32.dp).height(4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.7f),RoundedCornerShape(4.dp)))
                            }
                            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(),propagateMinConstraints=true){
                                content()
                                Box(Modifier.matchParentSize().clipToBounds()) {
                                    InAppNoticeHost(Modifier.align(Alignment.BottomCenter),bottomPadding=20.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlainLyricsList(lines:List<String>,state:LazyListState,modifier:Modifier=Modifier) {
    LazyColumn(state=state,modifier=modifier.fillMaxWidth().clipToBounds().testTag("lyrics-plain-list"),
        contentPadding=PaddingValues(top=4.dp,bottom=24.dp),userScrollEnabled=true) {
        itemsIndexed(lines){_,line->Text(line,Modifier.fillMaxWidth().padding(vertical=3.dp),style=MaterialTheme.typography.bodyLarge)}
    }
}

@Composable
internal fun LyricsLookupProgress() {
    // Unknown duration: use the existing themed scanner, not a fake progress bar.
    MusicSyncProgress(modifier=Modifier.height(44.dp),accent=musicPlaybackAccent)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TrackLyricsSheet(
    player:Player, identity:PlaybackDurationIdentity, positionMs:Long, durationMs:Long,
    seekAvailable:Boolean, blocked:Set<String>, permissionEpoch:Long,
    resolve:suspend (MediaItem)->LibraryMediaRef?, onDismiss:()->Unit,
) {
    val context=LocalContext.current
    val store=remember(context){LocalTrackLyrics(context)}
    val experimental=com.domenota.medialoader.ui.navigation.rememberExperimentalLyrics(context)
    val alignmentState by com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.state.collectAsState()
    val model=remember(context){com.domenota.medialoader.data.editor.GigaAmModelStore(context)}
    val stage13Models=remember(context){com.domenota.medialoader.data.playback.alignment.Stage13Models(context)}
    val correctionPreferences=remember(context){LyricsCorrectionPreferences(context)}
    var correctionStep by remember(correctionPreferences){mutableLongStateOf(correctionPreferences.read())}
    val scope=rememberCoroutineScope()
    val latestResolve by rememberUpdatedState(resolve)
    val latestBlocked by rememberUpdatedState(blocked)
    val privacyEpoch by DuplicatePrivacyGuard.changes.collectAsState()
    val recovery by HistoricalRecoverySignals.isRunning.collectAsState()
    val key=remember(identity,blocked,privacyEpoch,permissionEpoch,recovery){Any()}
    val latestKey by rememberUpdatedState(key)
    val alive=remember(key){AtomicBoolean(true)}
    DisposableEffect(player,identity,alive){
        val listener=object:Player.Listener {
            override fun onMediaItemTransition(mediaItem:MediaItem?,reason:Int) {
                if(mediaItem==null || AudioPlaybackMetadata.durationIdentity(mediaItem)!=identity)alive.set(false)
            }
        }
        player.addListener(listener)
        onDispose{alive.set(false);player.removeListener(listener)}
    }
    var lyrics by remember(key){mutableStateOf<TrackLyrics?>(null)}
    var alignmentNotice by remember(key,experimental){mutableStateOf<String?>(null)}
    var loadedVersion by remember(key){mutableStateOf<String?>(null)}
    var alignedLyrics by remember(key,experimental,lyrics,loadedVersion){mutableStateOf<TrackLyrics?>(null)}
    var timingOpen by remember(key){mutableStateOf(false)}
    var manualTiming by remember(key){mutableStateOf<List<LyricTimingRow>?>(null)}
    var timingReady by remember(key){mutableStateOf(false)}
    var editing by remember(key){mutableStateOf(false)}
    var addingText by remember(key){mutableStateOf(false)}
    var manualDraft by remember(key){mutableStateOf("")}
    var searchJob by remember(key){mutableStateOf<Job?>(null)}
    DisposableEffect(key){onDispose{searchJob?.cancel()}}
    var editBase by remember(key){mutableStateOf<TrackLyrics?>(null)}
    var changes by remember(key){mutableStateOf<Map<Int,String>>(emptyMap())}
    var selectedLine by remember(key){mutableIntStateOf(-1)}
    var restoreConfirm by remember(key){mutableStateOf(false)}
    var access by remember(key){mutableStateOf<AudioBookmarkAdmission?>(null)}
    var loading by remember(key){mutableStateOf(true)}
    var busy by remember(key){mutableStateOf(false)}
    var message by remember(key){mutableStateOf<String?>(null)}
    var correction by remember(key){mutableLongStateOf(0L)}
    var follow by remember(key){mutableStateOf(true)}
    var networkTarget by remember(key){mutableStateOf<NetworkLyricsTarget?>(null)}
    var networkArchiveRevision by remember(key){mutableLongStateOf(-1L)}
    var candidates by remember(key){mutableStateOf<List<NetworkLyricsHit>>(emptyList())}
    var settingsOpen by remember(key){mutableStateOf(false)}
    var manualPrepared by remember(key){mutableStateOf(false)}
    var manualOpen by remember(key){mutableStateOf(false)}
    var manualTitle by remember(key){mutableStateOf("")}
    var manualArtist by remember(key){mutableStateOf("")}
    fun currentMedia():MediaItem?=player.currentMediaItem?.takeIf {
        !recovery && AudioPlaybackMetadata.durationIdentity(it)==identity &&
            !PrivatePlaybackPolicy.blocked(it,false,latestBlocked) &&
            !PrivatePlaybackPolicy.blocked(it,false,DuplicatePrivacyGuard.currentBlockedKeys())
    }
    suspend fun authorize():AudioBookmarkAdmission {
        val media=currentMedia() ?: error("Трек изменился")
        val epoch=DuplicatePrivacyGuard.generation(context)
        val ref=latestResolve(media) ?: error("Трек недоступен")
        check(currentMedia()!=null && key===latestKey && alive.get())
        return AudioBookmarkAdmission(ref,epoch).also{it.requireCurrent(context)}
    }
    suspend fun read(verified:AudioBookmarkAdmission):Pair<String?,TrackLyrics?> {
        val job=currentCoroutineContext()[Job]
        return withContext(Dispatchers.IO) {
            val allowed={alive.get() && job?.isActive!=false}
            val version=store.versionKey(verified,allowed)
            val result=store.read(verified,allowed)
            if(version!=null && store.versionKey(verified,allowed)==version) version to result else null to null
        }
    }
    suspend fun lookup(verified:AudioBookmarkAdmission,manual:Pair<String,String>?=null,expanded:Boolean=false) {
        val job=currentCoroutineContext()[Job]
        val archiveRevision=com.domenota.medialoader.data.archive.SimpleArchiveStore.revision()
        val allowed={alive.get() && job?.isActive!=false && com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(archiveRevision)}
        val target=withContext(Dispatchers.IO){store.networkMetadata(verified,manual,allowed)}
        if(key!==latestKey || currentMedia()==null || !allowed())return
        if(manual==null && target!=null){manualTitle=target.signature.title;manualArtist=target.signature.artist;manualPrepared=true}
        if(target==null || !target.signature.eligible){message="Недостаточно подтверждённых метаданных для поиска";return}
        if(target.version!=loadedVersion){message="Трек изменился";return}
        networkTarget=target;networkArchiveRevision=archiveRevision
        val provider=LrclibLyricsProvider.shared
        val current={store.networkCurrent(verified,target,allowed)}
        val result=if(expanded)provider.searchExpanded(target.signature,current) else provider.search(target.signature,current)
        if(key!==latestKey || currentMedia()==null || !allowed())return
        when(result) {
            is LyricsLookup.Matches -> {
                val exact=if(manual==null && !expanded)LrclibProtocol.automatic(target.signature,result.hits) else null
                if(exact?.candidate?.instrumental==true){message="Инструментальная композиция";return}
                val found=exact?.lyrics
                if(found!=null) {
                    val saved=withContext(Dispatchers.IO){store.saveNetwork(verified,target,found,allowed)}
                    if(key===latestKey && currentMedia()!=null){
                        if(saved!=null){lyrics=saved;loadedVersion=target.version;message=null}
                        else message="Не удалось сохранить текст"
                    }
                } else {
                    candidates=result.hits.filter{it.lyrics!=null}
                    message=if(candidates.isEmpty())"Текст не найден" else null
                    if(candidates.isNotEmpty()){settingsOpen=true;manualOpen=false}
                }
            }
            is LyricsLookup.RetryLater -> message="LRCLIB временно ограничил запросы. Повтор через ${result.seconds} с или позже."
            LyricsLookup.Unavailable -> message="LRCLIB временно недоступен"
            LyricsLookup.Revoked -> message="Трек недоступен"
        }
    }
    LaunchedEffect(key) {
        loading=true
        try {
            val verified=authorize()
            val (version,found)=read(verified)
            if(currentMedia()!=null && key===latestKey) {
                access=verified;lyrics=found;loadedVersion=version
                if(found==null){busy=true;try{lookup(verified)}finally{if(key===latestKey)busy=false}}
            }
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){if(key===latestKey)message="Трек недоступен"}
        finally {if(key===latestKey)loading=false}
    }
    fun closeEditor(){editing=false;editBase=null;changes=emptyMap();selectedLine=-1}
    fun closeAdd(){addingText=false;manualDraft=""}
    fun openAdd(){if(busy || lyrics!=null || loadedVersion==null)return;addingText=true;settingsOpen=false;message=null}
    fun savePlain(){
        val version=loadedVersion?:return
        val draft=manualDraft
        if(busy || draft.isBlank() || lyrics!=null)return
        busy=true;message=null
        scope.launch {
            try {
                val archiveRevision=com.domenota.medialoader.data.archive.SimpleArchiveStore.revision()
                val verified=authorize()
                val job=currentCoroutineContext()[Job]
                val saved=withContext(Dispatchers.IO){store.savePlainText(verified,version,draft){alive.get() && job?.isActive!=false &&
                    com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(archiveRevision)}}
                if(key===latestKey && currentMedia()!=null){
                    if(saved!=null){lyrics=saved;candidates=emptyList();correction=0L;closeAdd()}
                    else message="Текст уже существует или трек недоступен"
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(key===latestKey)message="Не удалось сохранить текст"}
            finally{if(key===latestKey)busy=false}
        }
    }
    fun openManualSearch(){
        if(busy)return
        settingsOpen=true;manualOpen=true;message=null
        if(!manualPrepared){
            busy=true
            scope.launch {
                try{
                    val verified=authorize()
                    val job=currentCoroutineContext()[Job]
                    val target=withContext(Dispatchers.IO){store.networkMetadata(verified,null){alive.get() && job?.isActive!=false}}
                    if(key===latestKey && currentMedia()!=null && target!=null){
                        manualTitle=target.signature.title;manualArtist=target.signature.artist;manualPrepared=true
                    }
                }catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){if(key===latestKey)message="Метаданные недоступны"}
                finally{if(key===latestKey)busy=false}
            }
        }
    }
    fun beginLookup(expanded:Boolean){
        if(busy || manualTitle.isBlank() || manualArtist.isBlank())return
        val query=manualTitle to manualArtist
        busy=true;message=null;candidates=emptyList()
        searchJob=scope.launch {
            try{lookup(authorize(),query,expanded)}
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(key===latestKey)message="Поиск недоступен"}
            finally{if(key===latestKey)busy=false}
        }
    }
    fun saveEdits(expected:TrackLyrics,edits:Map<Int,String>?) {
        val version=loadedVersion ?: return
        if(busy)return
        busy=true;message=null
        scope.launch {
            try {
                val archiveRevision=com.domenota.medialoader.data.archive.SimpleArchiveStore.revision()
                val verified=authorize()
                val job=currentCoroutineContext()[Job]
                val saved=withContext(Dispatchers.IO){store.editText(verified,version,expected,edits){alive.get() && job?.isActive!=false &&
                    com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(archiveRevision)}}
                if(key===latestKey && currentMedia()!=null){
                    if(saved!=null){lyrics=saved;if(edits==null)manualTiming=null;closeEditor()} else message="Текст изменился или недоступен"
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(key===latestKey)message="Не удалось сохранить поправки"}
            finally{if(key===latestKey)busy=false}
        }
    }
    val ready=access!=null && currentMedia()!=null && !loading
    LaunchedEffect(key,experimental,lyrics,loadedVersion,alignmentState.serial,ready,busy){
        alignedLyrics=null
        val expected=lyrics
        val version=loadedVersion
        if(!experimental || !ready || busy || expected==null || expected.timed.isNotEmpty() || version==null)return@LaunchedEffect
        try {
            val verified=authorize()
            val job=currentCoroutineContext()[Job]
            val found=withContext(Dispatchers.IO){
                val allowed={alive.get() && job?.isActive!=false && com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess.allowed(context)}
                if(store.versionKey(verified,allowed)!=version)null
                else store.readWithExperimentalAlignment(verified,allowed)?.takeIf{store.versionKey(verified,allowed)==version}
            }
            if(key===latestKey && currentMedia()!=null && lyrics==expected && loadedVersion==version &&
                com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess.allowed(context))alignedLyrics=found
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){/* Ordinary lyrics stay available. */}
    }
    LaunchedEffect(key,lyrics,loadedVersion,ready) {
        timingReady=false;manualTiming=null
        val base=lyrics?:return@LaunchedEffect
        val version=loadedVersion?:return@LaunchedEffect
        if(!ready)return@LaunchedEffect
        try {
            val verified=authorize();val job=currentCoroutineContext()[Job]
            val rows=withContext(Dispatchers.IO){
                val allowed={alive.get()&&job?.isActive!=false}
                if(store.versionKey(verified,allowed)==version)store.readManualTiming(verified,base,allowed) else null
            }
            if(key===latestKey&&currentMedia()!=null&&lyrics==base){manualTiming=rows;timingReady=true}
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){/* fail closed */}
    }
    val availablePlayback=remember(lyrics,ready,timingReady,manualTiming,alignedLyrics,durationMs,experimental){
        lyrics?.takeIf{ready}?.let{base->
            LyricTiming.playback(base,manualTiming.takeIf{timingReady},alignedLyrics?.takeIf{timingReady},durationMs,experimental)
        }
    }
    val playback=availablePlayback
    val data=playback?.lyrics
    val currentPlayback by rememberUpdatedState(playback)
    fun startAlignment(){
        val expected=lyrics?:return
        val version=loadedVersion?:return
        if(!experimental || busy || expected.timed.isNotEmpty())return
        busy=true;alignmentNotice=null
        scope.launch {
            try {
                val verified=authorize()
                val job=currentCoroutineContext()[Job]
                val actual=withContext(Dispatchers.IO){
                    val allowed={alive.get() && job?.isActive!=false && com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess.allowed(context)}
                    if(store.versionKey(verified,allowed)==version)store.read(verified,allowed) else null
                }
                if(actual!=expected || key!==latestKey || currentMedia()==null){
                    if(key===latestKey)alignmentNotice="Текст изменился или трек недоступен"
                    return@launch
                }
                if(!model.installed()){alignmentNotice="GigaAM не установлена. Откройте раздел AI-моделей.";return@launch}
                if(!stage13Models.installed()){alignmentNotice="Установите пакет UVR + TIFA в AI-моделях.";return@launch}
                com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.start(context,verified,version,expected)
            }catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(key===latestKey && com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess.allowed(context))
                alignmentNotice=if(error is SecurityException)"Трек недоступен" else "Не удалось начать синхронизацию. Проверьте Центр задач."}
            finally{if(key===latestKey)busy=false}
        }
    }
    val alignmentForTrack=experimental && loadedVersion!=null && alignmentState.version==loadedVersion
    val plainLines=remember(data){data?.plain?.lines().orEmpty()}
    val listState=rememberLazyListState()
    val plainListState=rememberLazyListState()
    val settingsListState=rememberLazyListState()
    LaunchedEffect(settingsOpen,manualOpen){if(settingsOpen && manualOpen)settingsListState.scrollToItem(0)}
    val previewDrafts=playback?.includeDrafts==true
    // The full player samples its progress every 400 ms. Lyrics need a finer clock,
    // but only the selected row must invalidate Compose when that clock advances.
    var active by remember(key,data,correction,previewDrafts){
        mutableIntStateOf(data?.active(positionMs,correction,includeDrafts=previewDrafts) ?: -1)
    }
    LaunchedEffect(player,key,data,correction,previewDrafts,ready,settingsOpen,timingOpen,editing,addingText){
        val displayed=data
        if(!ready||displayed==null){active=-1;return@LaunchedEffect}
        if(settingsOpen||timingOpen||editing||addingText)return@LaunchedEffect
        fun updateActive(){
            active=if(alive.get()&&key===latestKey&&currentMedia()!=null)
                displayed.active(player.currentPosition.coerceAtLeast(0L),correction,includeDrafts=previewDrafts)
            else -1
        }
        val listener=object:Player.Listener{
            override fun onEvents(player:Player,events:Player.Events){
                if(events.contains(Player.EVENT_POSITION_DISCONTINUITY)||
                    events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)||
                    events.contains(Player.EVENT_IS_PLAYING_CHANGED)||
                    events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED))updateActive()
            }
        }
        player.addListener(listener)
        try{
            while(alive.get()&&key===latestKey){
                updateActive()
                delay(if(player.isPlaying)50L else 200L)
            }
        }finally{player.removeListener(listener)}
    }
    var browsing by remember(key){mutableStateOf(false)}
    LaunchedEffect(listState,key){
        listState.interactionSource.interactions.collect{event->
            if(event is DragInteraction.Start)browsing=true
        }
    }
    LaunchedEffect(data,active,follow,browsing,settingsOpen) {
        if(follow && !browsing && active>=0 && !settingsOpen){
            // Scroll the current row near the middle, including after a seek or reopening.
            val height=listState.layoutInfo.viewportEndOffset-listState.layoutInfo.viewportStartOffset
            val rowHeight=listState.layoutInfo.visibleItemsInfo.firstOrNull{it.index==active}?.size
                ?:listState.layoutInfo.visibleItemsInfo.firstOrNull()?.size?:0
            val offset=-((height-rowHeight)/2).coerceAtLeast(0)
            listState.animateScrollToItem(active,offset)
        }
    }
    fun seek(index:Int) {
        val target=data?.seek(index,correction,durationMs,includeDrafts=previewDrafts) ?: return
        if(!ready || busy || !seekAvailable) return
        scope.launch {
            try {
                val verified=authorize()
                check(verified.keys.any{it in access?.keys.orEmpty()} && currentMedia()!=null)
                if(key!==latestKey || currentPlayback!=playback)return@launch
                if(playback?.experimental==true && !com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess.allowed(context))return@launch
                val actual=player.duration.takeIf{it>0} ?: durationMs
                if(target<actual && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) player.seekTo(target)
            } catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(key===latestKey)message="Позиция недоступна"}
        }
    }
    if(timingOpen && ready && timingReady && lyrics!=null && data!=null) {
        val base=requireNotNull(lyrics);val seed=remember(key){LyricTiming.seed(requireNotNull(data))}
        val expected=manualTiming
        val editorArchiveRevision=remember(key){com.domenota.medialoader.data.archive.SimpleArchiveStore.revision()}
        val verifiedAccess=access
        val version=loadedVersion
        LyricsTimingEditor(player=player,positionMs=positionMs,durationMs=durationMs,initial=seed,busy=busy,
            title=player.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty(),
            allowed={alive.get()&&currentMedia()!=null&&key===latestKey&&verifiedAccess!=null&&
                com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(editorArchiveRevision)&&
                runCatching{verifiedAccess.requireCurrent(context)}.isSuccess},
            loadWave={ publish ->
                val verified=authorize();val job=currentCoroutineContext()[Job]
                withContext(Dispatchers.IO){
                    val allowed={alive.get()&&job?.isActive!=false&&runCatching{verified.requireCurrent(context)}.isSuccess}
                    val repo=com.domenota.medialoader.data.MediaRepository.get(context)
                    val gate=WaveformAdmission.read(context,repo)
                    val uri=requireNotNull(verified.ref.item.savedUri)
                    if(!allowed()||!gate.allowsLyricsRef(context,verified.ref)||store.versionKey(verified,allowed)!=version)floatArrayOf()
                    else {
                        val parsed=android.net.Uri.parse(uri)
                        val cancelled={ !allowed() || !gate.currentFast(context,repo,uri) }
                        suspend fun current()=!cancelled()&&gate.current(context,repo)&&store.versionKey(verified,allowed)==version
                        val cached=com.domenota.medialoader.ui.components.readCachedAudioWaveform(context,parsed,durationMs)
                        if(!current())return@withContext floatArrayOf()
                        if(cached!=null){
                            withContext(Dispatchers.Main){if(allowed())publish(cached.toFloatArray())}
                            if(cached.size==com.domenota.medialoader.ui.components.AUDIO_WAVEFORM_BUCKETS)
                                return@withContext cached.toFloatArray()
                        }
                        val detail=com.domenota.medialoader.ui.components.loadAudioWaveform(context,parsed,durationMs,isCancelled=cancelled)
                        if(current())(detail.takeIf{it.isNotEmpty()}?:cached.orEmpty()).toFloatArray() else floatArrayOf()
                    }
                }
            },
            onClose={timingOpen=false},message=message,onSave={rows->
                if(!busy && version!=null){
                    busy=true;message=null
                    scope.launch {
                        try{
                            val revision=editorArchiveRevision
                            val verified=authorize();val job=currentCoroutineContext()[Job]
                            val saved=withContext(Dispatchers.IO){store.saveManualTiming(verified,version,base,expected,rows,durationMs){
                                alive.get()&&job?.isActive!=false&&com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(revision)}}
                            if(key===latestKey&&currentMedia()!=null){if(saved){manualTiming=rows?.map{if(it.status==LyricTimingStatus.AI)it.copy(status=LyricTimingStatus.MANUAL) else it};correction=0;timingOpen=false}
                                else message="Текст изменился или не удалось сохранить интервалы"}
                        }catch(cancelled:CancellationException){throw cancelled}
                        catch(_:Exception){if(key===latestKey)message="Не удалось сохранить интервалы"}
                        finally{if(key===latestKey)busy=false}
                    }
                }
            })
        return
    }
    LyricsExpandablePanel(onDismissRequest=onDismiss,onBackRequest={if(addingText && !busy)closeAdd() else if(editing)closeEditor() else if(settingsOpen && manualOpen)manualOpen=false else if(settingsOpen)settingsOpen=false else onDismiss()}) {
        if(restoreConfirm)AlertDialog(onDismissRequest={restoreConfirm=false},title={Text("Восстановить оригинал?")},
            text={Text("Локальные поправки текста и ручные интервалы будут удалены. Исходный текст сохранится.")},
            confirmButton={TextButton(onClick={restoreConfirm=false;lyrics?.let{saveEdits(it,null)}}){Text("Восстановить")}},
            dismissButton={TextButton(onClick={restoreConfirm=false}){Text("Отмена")}})
        Column(Modifier.fillMaxSize().padding(horizontal=20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                if(settingsOpen || addingText) {
                    IconButton(onClick={if(addingText)closeAdd() else if(editing)closeEditor() else if(manualOpen)manualOpen=false else settingsOpen=false},enabled=!addingText || !busy) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack,"Назад к тексту")
                    }
                    }
                Text(if(addingText)"Добавление текста" else if(editing)"Редактирование" else if(settingsOpen && manualOpen)"Уточнить поиск" else if(settingsOpen)"Настройки текста" else "Текст песни",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if(editing)TextButton(onClick={editBase?.let{saveEdits(it,changes)}},enabled=!busy && changes.isNotEmpty() && changes.values.all{it.isNotBlank()}){Text("Готово")}
                if(!settingsOpen && !addingText)IconButton(onClick={settingsOpen=true}) {
                    Icon(Icons.Rounded.Settings,"Настройки текста")
                    }
            }
            if(loading || busy) LyricsLookupProgress()
            if(busy && searchJob?.isActive==true)TextButton(onClick={searchJob?.cancel()},modifier=Modifier.fillMaxWidth()){Text("Отменить поиск")}
            if(addingText) {
                if(ready) {
                    OutlinedTextField(value=manualDraft,onValueChange={if(it.length<=LyricsParser.MAX_TEXT)manualDraft=it},
                        modifier=Modifier.fillMaxWidth().weight(1f),enabled=!busy,placeholder={Text("Вставить текст песни…")})
                    Button(onClick=::savePlain,enabled=!busy && manualDraft.isNotBlank(),modifier=Modifier.fillMaxWidth().padding(bottom=12.dp)){Text("Сохранить")}
                }
                message?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            } else if(editing) {
                val original=editBase
                if(original!=null && ready)LazyColumn(modifier=Modifier.fillMaxWidth().weight(1f),contentPadding=PaddingValues(bottom=24.dp),
                    verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(LyricsTextEdits.rows(original)){index,line->
                        if(index==selectedLine)OutlinedTextField(value=changes[index]?:line,onValueChange={value->
                            if(value.length<=LyricsParser.MAX_TEXT && value.none{it=='\n'||it=='\r'||it=='\u0000'}){
                                changes=if(value==line)changes-index else changes+(index to value)
                            }
                        },enabled=!busy,modifier=Modifier.fillMaxWidth(),singleLine=true)
                        else Text(changes[index]?:line,Modifier.fillMaxWidth().clickable(enabled=!busy){selectedLine=index}.padding(vertical=9.dp),
                            color=if(index in changes)musicPlaybackAccent else MaterialTheme.colorScheme.onSurface)
                    }
                }
                message?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            } else if(settingsOpen) {
                // One scrolling page; no song lines or nested scrolling in settings.
                LazyColumn(state=settingsListState,modifier=Modifier.fillMaxWidth().weight(1f),
                    contentPadding=PaddingValues(top=4.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!manualOpen && ready && data!=null) {
                        item { LyricsSourceSummary(data,playback?.experimental==true) }
                    }
                    if(!manualOpen && ready) {
                        item {
                            LyricsSettingsGroup {
                                if(lyrics!=null && loadedVersion!=null){
                                    LyricsSettingsAction(Icons.Rounded.Edit,"Редактировать текст",{editBase=lyrics;changes=emptyMap();selectedLine=-1;editing=true},enabled=!busy && timingReady && manualTiming==null)
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant,modifier=Modifier.padding(start=50.dp,end=14.dp))
                                    LyricsSettingsAction(Icons.Rounded.Settings,"Настроить синхронизацию",{message=null;timingOpen=true},enabled=!busy && timingReady && seekAvailable && durationMs>0 && !alignmentState.running)
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant,modifier=Modifier.padding(start=50.dp,end=14.dp))
                                    LyricsSettingsAction(Icons.Rounded.History,"Восстановить оригинал",{restoreConfirm=true},enabled=!busy)
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant,modifier=Modifier.padding(start=50.dp,end=14.dp))
                                }
                                LyricsSettingsAction(Icons.Rounded.Search,if(data!=null)"Сменить версию текста" else "Уточнить поиск",::openManualSearch,enabled=!busy)
                                if(data==null && loadedVersion!=null){
                                    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant,modifier=Modifier.padding(start=50.dp,end=14.dp))
                                    LyricsSettingsAction(Icons.Rounded.Add,"Добавить текст вручную",::openAdd,enabled=!busy)
                                }
                            }
                        }
                    }
                    if(!manualOpen && experimental && ready && lyrics?.timed?.isEmpty()==true && !editing && (data?.timed?.isEmpty()==true || data?.timingRows?.any{!it.confirmed}==true)) {
                        item {
                            LyricsAlignmentCard(alignmentState,alignmentForTrack,alignmentNotice,
                                com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.messageFor(alignmentState,data).takeIf{alignmentForTrack},
                                enabled=!busy && !alignmentState.running,onStart=::startAlignment,
                                onCancel={com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.cancel()},
                                prepared=availablePlayback?.takeIf{it.experimental}?.lyrics?.timingRows?.let{rows->
                                    "Синхронизировано: ${rows.count{LyricTiming.hasInterval(it)}}/${rows.size}"
                                },
                                onRepair=availablePlayback?.lyrics?.timingRows?.takeIf{LyricTiming.missingIndices(it).isNotEmpty()}?.let{
                                    {message=null;timingOpen=true}
                                }?.takeIf{!busy&&timingReady&&seekAvailable&&durationMs>0&&!alignmentState.running})
                        }
                    }
                    if(!manualOpen && playback?.hasTiming==true) {
                        item {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween) {
                                Text("Автопрокрутка",Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                                Switch(checked=follow,onCheckedChange={follow=it;if(it)browsing=false})
                            }
                        }
                        item {
                            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text("Сдвиг синхронизации",style=MaterialTheme.typography.titleSmall)
                                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                                    TextButton(onClick={correction=LyricsCorrectionSteps.adjust(correction,correctionStep,false)}) {
                                        Text("− "+LyricsCorrectionSteps.label(correctionStep))
                                    }
                                    TextButton(onClick={correction=0L},modifier=Modifier.semantics{contentDescription="Сбросить сдвиг синхронизации"}) {
                                        Text(String.format(java.util.Locale.forLanguageTag("ru-RU"),"%+.2f с",correction/1000.0))
                                    }
                                    TextButton(onClick={correction=LyricsCorrectionSteps.adjust(correction,correctionStep,true)}) {
                                        Text("+ "+LyricsCorrectionSteps.label(correctionStep))
                                    }
                                }
                                Text("Шаг сдвига",style=MaterialTheme.typography.labelMedium)
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    LyricsCorrectionSteps.options.forEach { step ->
                                        FilterChip(selected=correctionStep==step,onClick={
                                            correctionPreferences.save(step)
                                            correctionStep=step
                                        },label={Text(LyricsCorrectionSteps.label(step))})
                                    }
                                }
                            }
                        }
                    }
                    if(candidates.isNotEmpty() && ready && !busy) {
                        item { Text("Выбрать совпадение",style=MaterialTheme.typography.titleSmall) }
                        itemsIndexed(candidates.flatMap{hit->hit.variants.map{hit to it}}){_,entry->
                            val (hit,version)=entry
                            val signature=hit.candidate.signature
                            TextButton(onClick={
                                val target=networkTarget ?: return@TextButton
                                val archiveRevision=networkArchiveRevision
                                busy=true;message=null
                                scope.launch {
                                    try {
                                        val verified=authorize()
                                        val job=currentCoroutineContext()[Job]
                                        val found=withContext(Dispatchers.IO){
                                            store.replaceNetwork(verified,target,version){alive.get() && job?.isActive!=false &&
                                                com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(archiveRevision)}
                                        }
                                        if(key===latestKey && currentMedia()!=null){
                                            if(found!=null){lyrics=found;loadedVersion=target.version;candidates=emptyList();correction=0L}
                                            else message="Не удалось сохранить текст"
                                        }
                                    } catch(cancelled:CancellationException){throw cancelled}
                                    catch(_:Exception){if(key===latestKey)message="Трек недоступен"}
                                    finally{if(key===latestKey)busy=false}
                                }
                            },modifier=Modifier.fillMaxWidth()){
                                Column {
                                    Text(signature.title+": "+signature.artist,color=MaterialTheme.colorScheme.onSurface)
                                    Text(if(version.timed.isEmpty())"Обычный текст" else "С синхронизацией",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(signature.album.orEmpty()+": "+(signature.durationMs/1000)+" с",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if(ready && manualOpen) {
                        item {
                            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value=manualTitle,onValueChange={if(it.length<=512)manualTitle=it},
                                    label={Text("Название")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                                OutlinedTextField(value=manualArtist,onValueChange={if(it.length<=512)manualArtist=it},
                                    label={Text("Исполнитель")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
                                val suggestions=remember(manualArtist){LyricsSearchVariants.artistSuggestions(manualArtist).take(6)}
                                if(suggestions.isNotEmpty()){
                                    Text("Варианты написания",style=MaterialTheme.typography.labelMedium)
                                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        suggestions.forEach{variant->SuggestionChip(onClick={manualArtist=variant},label={Text(variant,maxLines=2)},enabled=!busy)}
                                    }
                                }
                                Button(onClick={beginLookup(false)},enabled=!busy && manualTitle.isNotBlank() && manualArtist.isNotBlank(),
                                    modifier=Modifier.fillMaxWidth()){Text("Найти текст")}
                                OutlinedButton(onClick={beginLookup(true)},enabled=!busy && manualTitle.isNotBlank() && manualArtist.isNotBlank(),
                                    modifier=Modifier.fillMaxWidth()){Text("Расширенный поиск")}
                            }
                        }
                    }
                    message?.let { notice -> item { Text(notice,color=if(notice=="Текст не найден" || notice=="Инструментальная композиция")MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) } }
                }
            } else {
                if(data!=null) {
                    if(data.timed.isNotEmpty() || data.timingRows!=null) {
                        LazyColumn(state=listState,modifier=Modifier.fillMaxWidth().weight(1f).clipToBounds().testTag("lyrics-timed-list"),
                            contentPadding=PaddingValues(top=4.dp,bottom=24.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(data.timingRows?.map{it.text}?:data.timed.map{it.text}){index,line->
                                val tint=if(index==active)musicPlaybackAccent else MaterialTheme.colorScheme.onSurfaceVariant
                                Text(line,
                                    modifier=Modifier.fillMaxWidth().clickable(enabled=seekAvailable && data.seek(index,correction,durationMs,includeDrafts=previewDrafts)!=null){seek(index)}.padding(vertical=9.dp),
                                    style=MaterialTheme.typography.titleMedium,
                                    color=tint,
                                    fontWeight=if(index==active)FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                        if(browsing && follow && active>=0)TextButton(onClick={browsing=false},
                            modifier=Modifier.align(Alignment.CenterHorizontally).padding(bottom=12.dp).testTag("lyrics-return-current")){
                            Icon(Icons.Rounded.MyLocation,null,modifier=Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp));Text("К текущей строке")
                        }
                    } else PlainLyricsList(plainLines,plainListState,Modifier.weight(1f))
                } else if(!loading && !busy && ready && loadedVersion!=null) {
                    val notFound=message==null || message=="Текст не найден"
                    LazyColumn(modifier=Modifier.fillMaxWidth().weight(1f),horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.Center,contentPadding=PaddingValues(vertical=12.dp)) {
                        item {
                            Box(Modifier.size(68.dp).background(musicPlaybackAccent.copy(alpha=.12f),CircleShape),contentAlignment=Alignment.Center){
                                Icon(Icons.Rounded.Lyrics,null,tint=musicPlaybackAccent,modifier=Modifier.size(36.dp))
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if(notFound)"Текст не найден" else if(message=="Инструментальная композиция")"Инструментальная композиция" else "Текст недоступен",
                                style=MaterialTheme.typography.titleLarge,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth())
                            Text(if(notFound)"Возможно, название или исполнитель указаны в базе иначе." else if(message=="Инструментальная композиция")"Доступно ручное добавление текста." else message.orEmpty(),
                                color=if(notFound || message=="Инструментальная композиция")MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().padding(top=6.dp,bottom=16.dp))
                            Button(onClick=::openManualSearch,modifier=Modifier.fillMaxWidth()){
                                Icon(Icons.Rounded.Search,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Уточнить поиск")
                            }
                            TextButton(onClick=::openAdd,modifier=Modifier.fillMaxWidth()){
                                Icon(Icons.Rounded.Add,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Добавить текст вручную")
                            }
                        }
                    }
                } else if(!loading && !busy) Text("Нет подтверждённого доступа к треку.",color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(data!=null || !ready || loadedVersion==null)message?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
            }
        }
    }
}
