package com.domenota.medialoader.ui.screens.gallery

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.core.model.RussianQuantity
import com.domenota.medialoader.data.library.StartupMedia
import com.domenota.medialoader.ui.GalleryStartupDisplay
import com.domenota.medialoader.ui.components.prepareGalleryQuickThumbnail
import com.domenota.medialoader.ui.components.prepareGalleryStartupDetail
import com.domenota.medialoader.ui.screens.music.galleryFastScrollLaneWidth
import com.domenota.medialoader.data.library.GalleryThumbnailDiskFence
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.domenota.medialoader.ui.model.toUi
import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The independent snapshot is presentation-only. Album navigation is safe,
 * but no media action, selection, queue, deletion or share is exposed before
 * the canonical inventory has been admitted. */
@Composable
internal fun GalleryStartupPreview(display:GalleryStartupDisplay,tab:Int,selection:String,
    settings:GalleryAlbumSettings,grid:LazyGridState,onAlbum:(String,String)->Unit,
    modifier:Modifier=Modifier,bottomPadding:Dp=0.dp) {
    val snapshot=display.snapshot
    val initialRows=remember(display,selection) {
        when(selection) {
            "all" -> snapshot.first
            snapshot.cameraKey -> snapshot.cameraFirst
            else -> emptyList()
        }
    }
    var pageRows by remember(display,selection){mutableStateOf(initialRows)}
    var exhausted by remember(display,selection){mutableStateOf(false)}
    val nearEnd by remember(grid, pageRows) { derivedStateOf {
        val last=grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        last >= (grid.layoutInfo.totalItemsCount - 12).coerceAtLeast(0)
    } }
    LaunchedEffect(display,selection,tab,nearEnd,pageRows.size,exhausted) {
        if(tab==0&&!exhausted&&(pageRows.isEmpty()||nearEnd)&&display.valid()) {
            val next=display.page(selection,pageRows.size)
            if(next==null||!display.valid()||next.isEmpty())exhausted=true
            else {
                val known=pageRows.mapTo(HashSet()){it.id}
                if(next.any{!known.add(it.id)})exhausted=true
                else pageRows=pageRows+next
            }
        }
    }
    val metadata=remember(snapshot){snapshot.albums.map{view->
        GalleryAlbum(view.album.key,view.album.name,view.album.origin,view.album.count,null)
    }}
    val ordered=remember(metadata,settings){orderedGalleryAlbums(metadata,settings).filter{it.key !in settings.hiddenAlbums}}
    val covers=remember(snapshot){snapshot.albums.associate{it.album.key to it.cover}}
    val camera=ordered.firstOrNull{galleryStandardAlbumKind(it)==GalleryQuickKind.CAMERA}
    val screenshots=ordered.firstOrNull{galleryStandardAlbumKind(it)==GalleryQuickKind.SCREENSHOTS}
    if(!display.valid())return
    val sections=remember(pageRows){pageRows.groupBy{Instant.ofEpochMilli(it.date).atZone(ZoneId.systemDefault()).toLocalDate()}}
    // Resolve the actual visible media cells before speculative refinement.
    // Header/album keys are not media IDs. This never delays first paint.
    val quickResults=remember(display,selection,tab){mutableStateMapOf<String,Boolean>()}
    val proofGate=remember(display,selection,tab){Semaphore(6)}
    val pageIds=remember(pageRows){pageRows.mapTo(HashSet()){it.id}}
    val viewportIds by remember(grid,pageIds){derivedStateOf {
        grid.layoutInfo.visibleItemsInfo.mapNotNull{it.key as? String}.filter{it in pageIds}
    }}
    val viewportSettled by remember(quickResults,viewportIds){derivedStateOf {
        viewportIds.isNotEmpty()&&viewportIds.all{quickResults.containsKey(it)}
    }}
    var refinementDeadline by remember(display,selection,tab){mutableStateOf(false)}
    LaunchedEffect(display,selection,tab) {
        delay(700L)
        refinementDeadline=true
    }
    val allowDetail=tab!=0||viewportSettled||refinementDeadline
    LaunchedEffect(display,tab,viewportIds,viewportSettled) {
        if(tab==0&&viewportSettled&&display.valid()){
            val ready=viewportIds.count{quickResults[it]==true}
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Thumbnail","gallery-preview-viewport",
                "Gallery preview viewport · ready=$ready · visible=${viewportIds.size}")
            if(ready==viewportIds.size)com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.PREVIEW_VIEWPORT_READY, rows=ready, once=true)
        }
    }
    LazyVerticalGrid(columns=GridCells.Fixed(if(tab==1)6 else 4),state=grid,
        modifier=modifier.fillMaxWidth().testTag("gallery-startup-preview"),
        horizontalArrangement=Arrangement.spacedBy(if(tab==1)0.dp else 2.dp),
        verticalArrangement=Arrangement.spacedBy(2.dp),
        contentPadding=PaddingValues(end=if(tab==0&&pageRows.size>4)galleryFastScrollLaneWidth else 0.dp,
            bottom=bottomPadding+12.dp)) {
        if(tab==1){
            item(key="quick-title",span={GridItemSpan(maxLineSpan)}) {
                Text("Быстрый доступ",Modifier.padding(horizontal=17.dp,vertical=15.dp),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
            }
            val quick=buildList {
                add(GalleryQuickItem("all","Все файлы",GalleryQuickKind.ALL,snapshot.total,null) to snapshot.allCover)
                camera?.let{add(GalleryQuickItem(it.key,"Камера",GalleryQuickKind.CAMERA,it.count,null) to covers[it.key])}
                screenshots?.let{add(GalleryQuickItem(it.key,"Снимки экрана",GalleryQuickKind.SCREENSHOTS,it.count,null) to covers[it.key])}
                add(GalleryQuickItem("videos","Видео",GalleryQuickKind.VIDEO,snapshot.videos,null) to snapshot.videoCover)
                add(GalleryQuickItem("favorites","Избранное",GalleryQuickKind.FAVORITES,snapshot.favorites,null) to snapshot.favoriteCover)
            }
            itemsIndexed(quick,key={_,pair->"quick:${pair.first.key}"},span={_,_->GridItemSpan(3)}){index,pair->
                GalleryQuickAccessCell(pair.first,index,onOpen={onAlbum(pair.first.key,pair.first.title)},
                    startupThumbnail={StartupThumbnail(display,pair.second)})
            }
            val standard=galleryStandardAlbums(ordered).mapTo(HashSet()){it.key}
            val pinned=ordered.filter{it.key in settings.quickAlbums&&it.key !in standard}
            itemsIndexed(pinned,key={_,album->"album:${album.key}"},span={_,_->GridItemSpan(3)}){index,album->
                GalleryQuickAccessCell(GalleryQuickItem(album.key,album.name,GalleryQuickKind.ALBUM,album.count,null),
                    index+quick.size,onOpen={onAlbum(album.key,album.name)},
                    startupThumbnail={StartupThumbnail(display,covers[album.key])})
            }
            item(key="albums-title",span={GridItemSpan(maxLineSpan)}) {
                Text("Альбомы",Modifier.padding(horizontal=17.dp,vertical=15.dp),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
            }
            items(ordered.filter{it.key !in standard&&it.key !in settings.quickAlbums},
                key={"album:${it.key}"},span={GridItemSpan(2)}){album->
                Column(Modifier.padding(start=8.dp,end=8.dp,bottom=18.dp).fillMaxWidth().clickable{onAlbum(album.key,album.name)}) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),contentAlignment=Alignment.Center){
                        Icon(Icons.Rounded.PhotoLibrary,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                        StartupThumbnail(display,covers[album.key])
                    }
                    Text(album.name,Modifier.padding(top=8.dp),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(RussianQuantity.FILE.count(album.count),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(album.origin,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            sections.forEach{(date,items)->
                item(key="date:$date",span={GridItemSpan(maxLineSpan)}){
                    val today=LocalDate.now()
                    Text(when(date){today->"Сегодня";today.minusDays(1)->"Вчера";else->date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))},
                        Modifier.padding(start=17.dp,end=9.dp,top=4.dp,bottom=4.dp),
                        fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                }
                items(items,key={it.id}){row->
                    Box(Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)){
                        // Lazy layout owns the real viewport. Do not spend proof
                        // permits on prefetched off-screen cells once it is known.
                        val visible=viewportIds.isEmpty()||row.id in viewportIds
                        DisposableEffect(display,row.id) {
                            onDispose { quickResults.remove(row.id) }
                        }
                        StartupThumbnail(display,row,allowDetail=allowDetail,proofGate=proofGate,
                            allowQuick=visible,onQuickFinished={ready->quickResults[row.id]=ready})
                    }
                }
            }
        }
        // A valid presentation is already the gallery. No loading row.
    }
}

@Composable
private fun StartupThumbnail(display:GalleryStartupDisplay,media:StartupMedia?,
    allowDetail:Boolean=true,proofGate:Semaphore?=null,allowQuick:Boolean=true,
    onQuickFinished:(Boolean)->Unit={}) {
    val context=LocalContext.current
    val epoch=GalleryThumbnailDiskFence.generation(media?.version)
    fun valid()=display.valid()&&GalleryThumbnailDiskFence.current(epoch)
    var bitmap by remember(display,media,epoch){mutableStateOf<Bitmap?>(null)}
    var detail by remember(display,media,epoch){mutableStateOf<Bitmap?>(null)}
    var detailSize by remember(display,media,epoch){mutableStateOf(IntSize.Zero)}
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(display,media,epoch,allowQuick){
        val row=media?:return@LaunchedEffect
        val version=row.version?:run{onQuickFinished(false);return@LaunchedEffect}
        if(!allowQuick||!valid())return@LaunchedEffect
        if(bitmap!=null) {
            onQuickFinished(true)
            return@LaunchedEffect
        }
        val started=SystemClock.elapsedRealtime()
        val verified=if(proofGate==null)display.verify(row) else proofGate.withPermit{display.verify(row)}
        val proofMs=SystemClock.elapsedRealtime()-started
        if(!verified) {
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Thumbnail","gallery-preview-proof-denied",
                "Gallery preview thumbnail · result=DENIED · proofMs=$proofMs")
            onQuickFinished(false)
            return@LaunchedEffect
        }
        if(!valid())return@LaunchedEffect
        val quick=prepareGalleryQuickThumbnail(context,row.uri,row.row().toUi().kind,version)
        if(valid()) {
            bitmap=quick
            onQuickFinished(quick!=null)
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Thumbnail","gallery-preview-thumb",
                "Gallery preview thumbnail · result=${if(quick!=null)"READY" else "MISSING"} · proofMs=$proofMs · quickMs=${SystemClock.elapsedRealtime()-started-proofMs}")
        }
    }
    LaunchedEffect(display,media,epoch,bitmap,size,allowDetail,allowQuick) {
        val row=media?:return@LaunchedEffect
        val version=row.version?:return@LaunchedEffect
        if(!allowQuick||!allowDetail||(detail!=null&&detailSize==size)||bitmap==null||size.width<=96||size.height<=0||!valid())return@LaunchedEffect
        // The cheap frame gets its own draw opportunity. Refinement is
        // cancellable when the cell leaves the screen or the live grid takes over.
        withFrameNanos { }
        delay(180L)
        val started=SystemClock.elapsedRealtime()
        if(!valid())return@LaunchedEffect
        val measured=size
        val refined=prepareGalleryStartupDetail(context,row.uri,row.row().toUi().kind,version,
            measured.width,measured.height,::valid){display.verify(row)}
        if(refined!=null&&valid()&&size==measured) {
            detail=refined
            detailSize=measured
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Thumbnail","gallery-preview-detail",
                "Gallery preview detail · result=READY · ms=${SystemClock.elapsedRealtime()-started}")
        }
    }
    val shown=detail?:bitmap
    Box(Modifier.fillMaxSize().onSizeChanged{size=it}) {
        if(shown!=null&&valid())Image(shown.asImageBitmap(),null,Modifier.fillMaxSize().drawWithContent {
            if(valid()) {
                drawContent()
                com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                    com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.PREVIEW_DRAW, once = true)
                if(detail!=null)com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                    com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.PREVIEW_DETAIL_DRAW, once = true)
            }
        },contentScale=ContentScale.Crop)
    }
}
