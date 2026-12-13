package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.core.model.RussianQuantity

import com.domenota.medialoader.ui.model.displayFileName
import com.domenota.medialoader.ui.components.AppNotice
import androidx.compose.foundation.border

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.domenota.medialoader.ui.components.NeutralTextButton as TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.domenota.medialoader.core.database.*
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.ui.components.*
import com.domenota.medialoader.ui.model.toUi
import com.domenota.medialoader.ui.screens.gallery.*
import com.domenota.medialoader.ui.screens.music.GalleryFastScroll
import com.domenota.medialoader.ui.screens.music.galleryFastScrollLaneWidth
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun GalleryModeScreen(
    items: List<DownloadEntity>, source: LibrarySource, loading: Boolean, message: String?,
    folders: List<CatalogFolderEntity>, assignments: List<CatalogAssignmentEntity>, header: @Composable () -> Unit,
    onOpen: (String, List<String>) -> Unit, onOpenPrivate: () -> Unit,
    onFavorite: suspend (String, Boolean) -> Unit, onSetFolder: suspend (String, String?) -> Unit,
    onCreateFolder: suspend (String) -> String, onShare: (String) -> Unit, onDelete: (String) -> Unit,
    onRename: (String, String) -> Unit, onMoveToPrivate: (String) -> Unit,
    searchVisible: Boolean? = null, tabOverride: Int? = null, scrollToTopRequest: Int = 0, onTabChange: (Int) -> Unit = {},
    deviceAlbums: Map<String, DeviceAlbum> = emptyMap(),
    onDetailChange: (Boolean) -> Unit = {}, onTrash: (() -> Unit)? = null,
    onDeleteSelected: ((List<String>) -> Unit)? = null,
    onDeleteFolder: suspend (String) -> Unit = {},
    onTrashFolderContents: ((String, List<String>) -> Unit)? = null,
    onTrashDeviceAlbum: ((String, List<String>) -> Unit)? = null,
    onDeviceAlbumsChanged: () -> Unit = {},
    datePickerRequest: Int = 0,
    albumRequest: GalleryAlbumRequest? = null,
    onAlbumRequestHandled: () -> Unit = {},
    onOpenFromAlbum: ((String, List<String>, String?) -> Unit)? = null,
    collectionContent: (@Composable () -> Unit)? = null,
    onAddCollection: ((List<String>)->Unit)? = null,
    onBatchPhotoEdit: ((List<String>)->Unit)? = null,
    hiddenFolderIds: Set<String> = emptySet(),
    onFolderVisibility: (suspend (String, Boolean) -> Unit)? = null,
    pendingVisibilityFolderId: String? = null,
    onShareFromAlbum: ((String,String?) -> Unit)? = null,
    preparedBrowse: BackgroundLibraryValue<GalleryBrowseInventory>? = null,
    preparedBrowseAccess: Any? = null,
    onOpenDuplicates: (() -> Unit)? = null,
    archiveRecovery:List<com.domenota.medialoader.data.catalog.visibility.SelectiveArchiveQaEntry> = emptyList(),
    archiveBusy:Boolean=false,
    archiveError:String?=null,
    onArchiveRefresh:(()->Unit)?=null,
    onArchivePreview:((String)->Unit)?=null,
    onArchiveRestore:((String)->Unit)?=null,
    onSimpleArchive: ((List<String>) -> Unit)? = null,
    onOpenSimpleArchive: (() -> Unit)? = null,
    unifiedDrawerRoutes:Boolean=false,
    onArchiveFolder: ((String) -> Unit)? = null,
    notes: com.domenota.medialoader.ui.screens.organization.MediaPassportNotes? = null,
    ocr: GalleryOcrController? = null,
    onCloseSearch: (() -> Unit)? = null,
    onOpenOcrTask: (() -> Unit)? = null,
    onShareSelected: ((List<String>,String?) -> Unit)? = null,
    onPrivateSelected: ((List<String>) -> Unit)? = null,
    albumCatalogComplete:Boolean=true,
    onScrollActive: (Boolean) -> Unit = {},
    thumbnailVersion: (DownloadEntity) -> String? = { null },
    startup: com.domenota.medialoader.ui.GalleryStartupDisplay? = null,
) {
    val context = LocalContext.current
    val albumStore = remember(context) { GalleryAlbumSettingsStore(context) }
    val albumFileSortStore = remember(context) { GalleryAlbumFileSortStore(context) }
    var albumSettings by remember(source) { mutableStateOf(albumStore.load(source.name)) }
    var settingsError by remember(source) { mutableStateOf<String?>(null) }
    fun saveSettings(next: GalleryAlbumSettings) {
        if (albumStore.save(source.name, next)) {
            albumSettings = next
            settingsError = null
        } else settingsError = "Не удалось сохранить расположение альбомов"
    }
    var deletingAlbum by remember(source) { mutableStateOf<GalleryAlbum?>(null) }
    var otherAlbumsExpanded by rememberSaveable(source.name) { mutableStateOf(false) }
    var archiveOpen by rememberSaveable(source.name) { mutableStateOf(false) }
    var search by rememberSaveable(source.name) { mutableStateOf("") }
    var localTab by rememberSaveable { mutableIntStateOf(0) }
    var selection by rememberSaveable(source.name) { mutableStateOf("all") }
    var selectionTitle by rememberSaveable(source.name) { mutableStateOf("") }
    var albumFileSort by remember(source.name, selection) {
        mutableStateOf(albumFileSortStore.read(source.name, selection))
    }
    var albumSortMenuExpanded by remember { mutableStateOf(false) }
    var folderTarget by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var handledDateRequest by rememberSaveable { mutableStateOf(datePickerRequest) }
    LaunchedEffect(datePickerRequest) {
        if (handledDateRequest != datePickerRequest) { handledDateRequest = datePickerRequest; showDatePicker = true }
    }
    var selectedJumpDate by remember { mutableStateOf<LocalDate?>(null) }
    val detailOpen = selectionTitle.isNotEmpty()
    // Only the actual explicitly scoped hidden album is sensitive, not every
    // ordinary album simply because another hidden folder exists.
    if (detailOpen && selection.startsWith("folder:") && selection.removePrefix("folder:") in hiddenFolderIds)
        ProtectRecentsSurface()
    LaunchedEffect(detailOpen) { onDetailChange(detailOpen) }
    DisposableEffect(Unit) { onDispose { onDetailChange(false) } }
    val tab = tabOverride ?: localTab
    fun selectTab(value: Int) { localTab = value; onTabChange(value) }
    fun openAlbum(key: String, title: String) { selection = key; selectionTitle = title; selectTab(0) }
    fun closeAlbum() { selection = "all"; selectionTitle = ""; selectTab(1) }
    // An update can restore the previous Activity's saved virtual album route.
    LaunchedEffect(selection) { if (selection.startsWith("smart:")) closeAlbum() }
    fun shareMedia(id:String) {
        val origin=selection.takeIf { detailOpen && it.startsWith("folder:") }
        if(onShareFromAlbum!=null) onShareFromAlbum(id,origin) else onShare(id)
    }
    fun openMedia(id: String, queue: List<String>) {
        val origin = selection.takeIf { detailOpen && (it.startsWith("folder:") || it.startsWith("device:")) }
        if (onOpenFromAlbum != null) onOpenFromAlbum(id,queue,origin) else onOpen(id,queue)
    }
    var jumpToMedia by remember { mutableStateOf<String?>(null) }
    var highlightedMedia by remember { mutableStateOf<String?>(null) }
    BackHandler(detailOpen || tab != 0) { if (detailOpen) closeAlbum() else selectTab(0) }
    BackHandler(archiveOpen) { archiveOpen = false }
    LaunchedEffect(searchVisible) { if (searchVisible == false) search = "" }
    // Multi-select can include the entire phone library. Keep large IDs in
    // transient screen state instead of serializing them into Android Bundles.
    var selectedIds by remember(source.name, selection, search, tab) { mutableStateOf(arrayListOf<String>()) }
    var moveSnapshot by remember { mutableStateOf<List<DownloadEntity>?>(null) }
    var removingDeviceAlbum by remember(source) { mutableStateOf<String?>(null) }
    val selecting = selectedIds.isNotEmpty()
    fun toggle(id: String) { selectedIds = ArrayList(if (id in selectedIds) selectedIds - id else selectedIds + id) }
    BackHandler(selecting) { selectedIds = arrayListOf() }
    val searchFocus = androidx.compose.ui.platform.LocalFocusManager.current
    BackHandler(searchVisible == true && onCloseSearch != null && !selecting && !archiveOpen) {
        search = ""
        searchFocus.clearFocus()
        onCloseSearch?.invoke()
    }
    val scope = rememberCoroutineScope()
    fun mutate(action: suspend () -> Unit) { scope.launch {
        try { action(); error = null } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Не удалось выполнить действие" }
    } }
    fun logicalArchive(key: String) = key.startsWith("folder:") && onArchiveFolder != null &&
        key.removePrefix("folder:") !in hiddenFolderIds
    fun ordinaryVisibility(key: String) = key.startsWith("folder:") && onFolderVisibility != null
    fun albumMediaExcluded(key: String): Boolean = if (ordinaryVisibility(key)) key.removePrefix("folder:") in hiddenFolderIds
        else key in albumSettings.excludedFromMedia
    fun toggleAlbumMedia(key: String) {
        if (logicalArchive(key)) {
            onArchiveFolder?.invoke(key.removePrefix("folder:"))
            return
        }
        val callback = onFolderVisibility
        if (ordinaryVisibility(key) && callback != null) {
            val id = key.removePrefix("folder:")
            if (pendingVisibilityFolderId == null || pendingVisibilityFolderId == id)
                mutate { callback(id,id !in hiddenFolderIds) }
        } else {
            val next = if (key in albumSettings.excludedFromMedia) albumSettings.excludedFromMedia - key
                else albumSettings.excludedFromMedia + key
            saveSettings(albumSettings.copy(excludedFromMedia=next))
        }
    }
    // Root navigation supplies the worker-built snapshot. Small independent
    // callers/tests can still use the same pure builder without a root host.
    val browse = if(preparedBrowse!=null) preparedBrowse.value ?: GalleryBrowseInventory.EMPTY
        else remember(items, folders, assignments, source, deviceAlbums, hiddenFolderIds) {
        GalleryBrowseInventory.build(items, folders, assignments, source, deviceAlbums, hiddenFolderIds)
    }
    val catalog = browse.catalog
    val buckets = browse.buckets
    val albums = browse.albums
    val checkingAlbum = loading || !albumCatalogComplete || preparedBrowse?.ready == false
    LaunchedEffect(albumRequest, browse, checkingAlbum) {
        val request = albumRequest ?: return@LaunchedEffect
        val found = albums.firstOrNull { it.key == request.album.key }
        if (found != null && browse.select(found.key, "").any { it.id == request.itemId }) {
            search = ""; selection = found.key; selectionTitle = found.name; if (tab != 0) selectTab(0); jumpToMedia = request.itemId
            onAlbumRequestHandled()
        } else if (!checkingAlbum) { AppNotice.post(context, "Альбом недоступен"); onAlbumRequestHandled() }
        else if(message!=null&&!loading) { AppNotice.post(context,"Не удалось проверить альбом"); onAlbumRequestHandled() }
    }
    val orderedAlbums = remember(albums, albumSettings.order) { orderedGalleryAlbums(albums, albumSettings) }
    val visibleAlbums = remember(orderedAlbums,albumSettings.hiddenAlbums) {
        orderedAlbums.filter { it.key !in albumSettings.hiddenAlbums }
    }
    val cameraCover = remember(visibleAlbums) { galleryStandardAlbums(visibleAlbums)
        .firstOrNull { galleryStandardAlbumKind(it) == GalleryQuickKind.CAMERA }?.cover }
    val cameraVersion = cameraCover?.let(thumbnailVersion)
    val cameraPriority = remember(source, tab, cameraCover?.savedUri, cameraVersion, preparedBrowse?.usable) {
        if (tab == 1 && cameraCover?.savedUri != null && cameraVersion != null && preparedBrowse?.usable != false)
            kotlinx.coroutines.CompletableDeferred<Unit>() else null
    }
    LaunchedEffect(cameraPriority) {
        if (cameraPriority != null) try {
            val cover = requireNotNull(cameraCover)
            prepareGalleryQuickThumbnail(context, requireNotNull(cover.savedUri), cover.toUi().kind, requireNotNull(cameraVersion))
        } finally { cameraPriority.complete(Unit) }
    }
    val standardQuickKeys = remember(visibleAlbums) {
        galleryStandardAlbums(visibleAlbums).map { it.key }.toSet()
    }
    // The five fixed shortcuts come first; device Camera/Screenshots never duplicate pinned cards.
    val quickAlbums = remember(visibleAlbums,albumSettings.quickAlbums,standardQuickKeys) {
        visibleAlbums.filter { it.key in albumSettings.quickAlbums && it.key !in standardQuickKeys }
    }
    val regularAlbums = remember(visibleAlbums,albumSettings.quickAlbums,standardQuickKeys) {
        visibleAlbums.filter { it.key !in albumSettings.quickAlbums && it.key !in standardQuickKeys }
    }
    val otherAlbums = remember(orderedAlbums,albumSettings.hiddenAlbums) {
        orderedAlbums.filter { it.key in albumSettings.hiddenAlbums }
    }
    val noteQuery = search.trim()
    var noteMatches by remember(noteQuery, notes?.searchKey) { mutableStateOf(emptySet<String>()) }
    var noteStatus by remember(noteQuery,notes?.searchKey){mutableStateOf(if(notes?.searchKey==null)"NOT_READY" else "PENDING")}
    var noteSearchNotice by remember(noteQuery, notes?.searchKey) {
        mutableStateOf(if (noteQuery.isEmpty()) null else if (notes?.searchKey == null)
            "Поиск заметок недоступен" else "Поиск по заметкам…")
    }
    LaunchedEffect(noteQuery, notes?.searchKey) {
        if (noteQuery.isNotEmpty() && notes?.searchKey != null) {
            delay(160)
            try {
                val result = notes.search(noteQuery)
                noteMatches = result.ids
                noteSearchNotice = if (result.incomplete) "Поиск заметок частично недоступен" else null
                noteStatus=if(result.incomplete)"PARTIAL" else if(result.ids.isEmpty())"EMPTY" else "COMPLETE"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                noteMatches = emptySet()
                noteSearchNotice = "Поиск заметок недоступен"
                noteStatus="ERROR"
            }
        }
    }
    var ocrMatches by remember(noteQuery,ocr?.address) { mutableStateOf(emptySet<String>()) }
    var ocrStatus by remember(noteQuery,ocr?.searchKey){mutableStateOf(if(ocr?.searchKey==null)"NOT_READY" else "PENDING")}
    LaunchedEffect(noteQuery,ocr?.searchKey) {
        if (noteQuery.isNotEmpty() && ocr?.searchKey != null) {
            delay(160)
            try {
                val result=ocr.search(noteQuery)
                ocrMatches=result.ids
                ocrStatus=if(result.status==OcrSearchStatus.COMPLETE&&result.ids.isEmpty())"EMPTY" else result.status.name
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { ocrMatches = emptySet();ocrStatus="ERROR" }
        }
    }
    val matches = remember(noteMatches,ocrMatches) { noteMatches + ocrMatches }
    val gridKey=GalleryGridKey(selection,search,detailOpen,tab,albumFileSort,albumSettings.excludedFromMedia,
        LocalDate.now(),ZoneId.systemDefault(),matches)
    val canPrepare=preparedBrowse?.usable!=false
    val grid=if(preparedBrowse==null)remember(browse,gridKey){browse.prepareGrid(gridKey)} else {
        // A routine data refresh retains the previous safe grid until its new
        // generation is ready; a permission/scope/search change never does.
        val cached=remember(browse,gridKey,canPrepare){if(canPrepare)browse.cachedGrid(gridKey) else null}
        var retained by remember(gridKey,canPrepare,preparedBrowseAccess){mutableStateOf(cached,referentialEqualityPolicy())}
        LaunchedEffect(browse,gridKey,canPrepare,preparedBrowseAccess){
            if(canPrepare) {
                val prepared=cached?:withContext(Dispatchers.Default){browse.prepareGrid(gridKey)}
                // While the admitted startup grid is still painting, prime
                // matching canonical first-screen frames from memory/disk.
                // No original decode, no stale token reuse, no wait on misses.
                if(cached==null&&tab==0&&!detailOpen&&selection=="all"&&search.isBlank()&&startup!=null&&startup.valid()) {
                    val started=android.os.SystemClock.elapsedRealtime()
                    val candidates=prepared.ordered.take(8).mapNotNull { row ->
                        val uri=row.savedUri?:return@mapNotNull null
                        val version=thumbnailVersion(row)?:return@mapNotNull null
                        Triple(uri,row.toUi().kind,version)
                    }
                    val hits=withTimeoutOrNull(120L) {
                        coroutineScope {
                            candidates.map { (uri,kind,version) -> async {
                                if(startup.valid())primeCachedGalleryQuickThumbnail(context,uri,kind,version) else false
                            } }.awaitAll().count { it }
                        }
                    }
                    com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-handoff-prime",
                        "Gallery handoff prime · candidates=${candidates.size} · ready=${hits?:-1} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
                }
                retained=prepared
            }
        }
        // A current prepared grid needs no whole-catalog retention scan.
        // Keep the synchronous removal guard for an older grid.
        if(!canPrepare)null else cached?:remember(retained,browse,gridKey){
            retained?.retainAllowed(gridKey,browse::containsAddress)
        }
    }
    val gridReady=grid!=null
    LaunchedEffect(gridReady, selection, source) {
        if (gridReady && preparedBrowse?.ready != false)
            com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.ALBUM_CONTENT,
                rows = grid?.visible?.size ?: 0)
    }
    val shortcutAllMedia=grid?.allVisible ?: browse.media.takeIf{albumSettings.excludedFromMedia.isEmpty()}.orEmpty()
    val shortcutVideos = browse.videos
    val shortcutFavorites = browse.favorites
    val defaultQuickItems = remember(visibleAlbums, shortcutAllMedia, shortcutVideos, shortcutFavorites) {
        galleryDefaultQuickItems(visibleAlbums, shortcutAllMedia, shortcutVideos, shortcutFavorites)
    }
    val visibleDisplayed=grid?.visible.orEmpty()
    var lastSearchLog by remember(noteQuery,selection,source){mutableStateOf<String?>(null)}
    var lastSearchLogAt by remember(noteQuery,selection,source){mutableStateOf(0L)}
    LaunchedEffect(noteQuery,gridReady,visibleDisplayed,noteStatus,ocrStatus,selection,tab,detailOpen){
        val log=com.domenota.medialoader.core.logging.AppLog
        // Only the public all-media scope. Never count explicitly opened hidden albums.
        if(log.isExtended()&&noteQuery.isNotEmpty()&&gridReady&&selection=="all"&&tab==0&&!detailOpen&&noteStatus!="PENDING"&&ocrStatus!="PENDING"){
            delay(200)
            val counts=withContext(Dispatchers.Default){
                val public=visibleDisplayed.filter{!it.isPrivate&&!it.hidden}
                listOf(public.count{it.originalName.contains(noteQuery,true)},public.count{it.id in noteMatches},public.count{it.id in ocrMatches},public.size)
            }
            val message="SEARCH result=${if(counts[3]==0)"EMPTY_VISIBLE" else "MATCHES"} filename=${counts[0]} notes=${counts[1]} ocr=${counts[2]} noteStatus=$noteStatus ocrStatus=$ocrStatus total=${counts[3]}"
            val now=android.os.SystemClock.elapsedRealtime()
            if(message!=lastSearchLog&&(lastSearchLog==null||now-lastSearchLogAt>=15_000L||ocrStatus in setOf("COMPLETE","EMPTY","ERROR","BLOCKED"))){
                log.d("GallerySearch",message);lastSearchLog=message;lastSearchLogAt=now
            }
        }
    }
    val orderedDisplayed=grid?.ordered.orEmpty()
    val queue=grid?.queue.orEmpty()
    val queueSet=grid?.queueSet.orEmpty()
    LaunchedEffect(queue,gridReady,canPrepare) {
        if(!canPrepare)selectedIds=arrayListOf()
        else if(gridReady)selectedIds=ArrayList(selectedIds.filter{it in queueSet})
    }
    val selectedSet = remember(selectedIds) { selectedIds.toHashSet() }
    val mediaGridState = rememberLazyGridState()
    val albumGridState = rememberLazyGridState()
    val reportScroll by rememberUpdatedState(onScrollActive)
    LaunchedEffect(mediaGridState, albumGridState) {
        snapshotFlow { mediaGridState.isScrollInProgress || albumGridState.isScrollInProgress }.collect { reportScroll(it) }
    }
    DisposableEffect(Unit) { onDispose { reportScroll(false) } }
    val density = LocalDensity.current
    var galleryOverlayHeightPx by remember { mutableIntStateOf(0) }
    val edgeHeightPx = with(density) { 84.dp.toPx() }
    var draggingAlbumKey by remember { mutableStateOf<String?>(null) }
    var draggedPointer by remember { mutableStateOf(Offset.Zero) }
    var albumViewport by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(draggingAlbumKey, tab) {
        if (tab == 1 && draggingAlbumKey != null) {
            // The gesture stays on the grid, not on its recyclable items.
            // This continues scrolling even if the source card leaves the viewport.
            while (draggingAlbumKey != null) {
                val delta = galleryAlbumEdgeScrollDelta(
                    draggedPointer.y, albumViewport.height.toFloat(), edgeHeightPx)
                if (delta != 0f) albumGridState.scrollBy(delta)
                delay(16L)
            }
        }
    }
    // The worker snapshot includes date grouping and labels, including exact
    // LazyVerticalGrid offsets. No catalog-wide date parsing on the UI thread.
    val selectableDateRange=grid?.dateRange
    val dateSections=grid?.sections.orEmpty()
    val daySelectionCounts=remember(grid,selectedSet){grid?.selectionCounts(selectedSet).orEmpty()}
    val galleryScrollLabels=grid?.labels.orEmpty()
    LaunchedEffect(jumpToMedia, orderedDisplayed, detailOpen, tab, albumFileSort) {
        val id = jumpToMedia ?: return@LaunchedEffect
        if (!detailOpen || tab != 0) return@LaunchedEffect
        val grouped = GalleryAlbumFileOrder.groupedByDate(albumFileSort)
        val groups = if (grouped) grid?.dayIds?.values?.toList().orEmpty() else listOf(queue)
        val index = GalleryLibraryState.gridIndex(groups,id,grouped) ?: return@LaunchedEffect
        mediaGridState.scrollToItem(index)
        jumpToMedia = null; highlightedMedia = id
    }
    LaunchedEffect(highlightedMedia) { if (highlightedMedia != null) { delay(2600); highlightedMedia = null } }
    // Keep the long-press drag detector on the grid, not a recycled cell:
    // otherwise automatic scrolling would cancel the gesture.
    var dragSelectionAnchor by remember { mutableStateOf<String?>(null) }
    var dragSelectionPointer by remember { mutableStateOf(Offset.Zero) }
    var dragSelectionBase by remember { mutableStateOf(emptySet<String>()) }
    var dragSelectionEnd by remember { mutableStateOf<String?>(null) }
    com.domenota.medialoader.ui.components.ReportDrawerScreen(
        !archiveOpen && !selecting && folderTarget==null && renameTarget==null &&
            !creating && !(showDatePicker&&selectableDateRange!=null) &&
            deletingAlbum==null && !albumSortMenuExpanded &&
            moveSnapshot==null && removingDeviceAlbum==null && draggingAlbumKey==null &&
            dragSelectionAnchor==null)
    fun galleryItemAt(point: Offset): String? {
        val visible = mediaGridState.layoutInfo.visibleItemsInfo.filter { it.key.toString() in queueSet }
        val hit = visible.firstOrNull { cell ->
            point.x >= cell.offset.x && point.x < cell.offset.x + cell.size.width &&
                point.y >= cell.offset.y && point.y < cell.offset.y + cell.size.height
        }
        return hit?.key?.toString() ?: when {
            point.y <= 0f -> visible.firstOrNull()?.key?.toString()
            point.y >= mediaGridState.layoutInfo.viewportEndOffset ->
                visible.lastOrNull()?.key?.toString()
            else -> null
        }
    }
    fun updateGalleryDrag(point: Offset) {
        val anchor = dragSelectionAnchor ?: return
        val current = galleryItemAt(point) ?: return
        if (current == dragSelectionEnd) return
        dragSelectionEnd = current
        selectedIds = ArrayList(galleryRangeSelection(dragSelectionBase, queue, anchor, current))
    }
    LaunchedEffect(dragSelectionAnchor, tab) {
        if (tab != 0 || dragSelectionAnchor == null) return@LaunchedEffect
        while (dragSelectionAnchor != null) {
            val delta = galleryAlbumEdgeScrollDelta(
                dragSelectionPointer.y,
                mediaGridState.layoutInfo.viewportSize.height.toFloat(),
                edgeHeightPx,
            )
            if (delta != 0f) {
                mediaGridState.scrollBy(delta)
                updateGalleryDrag(dragSelectionPointer)
            }
            delay(16L)
        }
    }
    LaunchedEffect(queue) { dragSelectionAnchor = null }
    // Only an explicit new "top" request may reset scrolling. Recomposition
    // after closing a viewer must preserve LazyGridState and its exact offset.
    val topRequestTracker = remember { GalleryScrollRequestTracker(scrollToTopRequest) }
    LaunchedEffect(scrollToTopRequest, tab) {
        if (topRequestTracker.shouldScrollToTop(scrollToTopRequest, tab == 0)) {
            mediaGridState.scrollToItem(0)
        }
    }
    LaunchedEffect(selectedJumpDate, dateSections, tab, albumFileSort, detailOpen) {
        if (tab == 0 && (!detailOpen || GalleryAlbumFileOrder.groupedByDate(albumFileSort))) {
            selectedJumpDate?.let { chosen ->
                galleryDateSectionIndex(grid?.daySizes.orEmpty(), chosen)?.let {
                    mediaGridState.animateScrollToItem(it)
                }
            }
        }
    }
    val archiveCandidates=remember(folders,assignments) {
        val counts=assignments.groupingBy { it.folderId }.eachCount()
        folders.map { ArchiveQaFolder(it.id,it.name,counts[it.id] ?: 0) }
            .filter { it.count>0 }
    }
    if (archiveOpen) ArchiveOverviewScreen(
        knownHiddenFolders=hiddenFolderIds.size,
        onClose={ archiveOpen=false },
        onOpenFolders={ archiveOpen=false; selectTab(1) },
        candidates=archiveCandidates,
        recovery=archiveRecovery,
        busy=archiveBusy,error=archiveError,
        onRefresh=onArchiveRefresh,
        onPreview=onArchivePreview,
        onRestore=onArchiveRestore,
    ) else Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (selecting) {
        val selectedBatch=remember(queue,selectedSet){queue.filter{it in selectedSet}}
        val batchReady=gridReady&&selectedBatch.isNotEmpty()
        val allFavorite=selectedBatch.isNotEmpty()&&selectedBatch.all{catalog[it]?.isFavorite==true}
        // Preserve the existing storage transaction's supported download scope.
        // Mixed selections must not silently dispatch a partial transfer.
        val privateBatchReady=batchReady&&orderedDisplayed.count{it.id in selectedSet&&it.providerId!="device"}==selectedBatch.size
        Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=3.dp).testTag("gallery-selection-toolbar")) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                IconButton({selectedIds=arrayListOf()}){Icon(Icons.Rounded.Close,"Отменить выбор")}
                Text("${selectedIds.size}",Modifier.weight(1f).semantics{contentDescription="Выбрано: ${selectedIds.size}"},
                    fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={selectedIds=if(selectedIds.size==queue.size)arrayListOf() else ArrayList(queue)},
                    enabled=gridReady,modifier=Modifier.testTag("gallery-selection-all")){
                    Icon(Icons.Rounded.SelectAll,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp))
                    Text(if(selectedIds.size==queue.size)"Снять выбор" else "Выбрать все")
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                BulkSelectionAction("Поделиться","Поделиться",Modifier.weight(1f).testTag("gallery-selected-share"),batchReady&&onShareSelected!=null,
                    {onShareSelected?.invoke(selectedBatch,selection.takeIf{detailOpen&&it.startsWith("folder:")})}){Icon(Icons.Rounded.Share,null,Modifier.size(22.dp))}
                BulkSelectionAction(if(allFavorite)"Не избранное" else "Избранное",if(allFavorite)"Убрать из избранного" else "В избранное",
                    Modifier.weight(1f),batchReady,{mutate{selectedBatch.forEach{onFavorite(it,!allFavorite)}}}){Icon(if(allFavorite)Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,null,Modifier.size(22.dp))}
                BulkSelectionAction("Альбом","Переместить выбранные в альбом",Modifier.weight(1f),batchReady,
                    {moveSnapshot=orderedDisplayed.filter{it.id in selectedSet}}){Icon(Icons.Rounded.DriveFileMove,null,Modifier.size(22.dp))}
                BulkSelectionAction("Коллекция","Добавить в коллекцию",Modifier.weight(1f),batchReady&&onAddCollection!=null,
                    {onAddCollection?.invoke(selectedBatch)}){Icon(Icons.Rounded.CollectionsBookmark,null,Modifier.size(22.dp))}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                BulkSelectionAction("В архив","В архив",Modifier.weight(1f).testTag("gallery-selected-archive"),batchReady&&onSimpleArchive!=null,
                    {onSimpleArchive?.invoke(selectedBatch)}){ArchiveActionIcon(null,tint=MaterialTheme.colorScheme.onSurface)}
                BulkSelectionAction("Личное","Переместить в личное",Modifier.weight(1f),privateBatchReady&&onPrivateSelected!=null,
                    {onPrivateSelected?.invoke(selectedBatch)}){Icon(Icons.Rounded.Lock,null,Modifier.size(22.dp))}
                BulkSelectionAction("Удалить","Удалить выбранное",Modifier.weight(1f),batchReady&&onDeleteSelected!=null,
                    {onDeleteSelected?.invoke(selectedBatch)},danger=true){Icon(Icons.Rounded.Delete,null,Modifier.size(22.dp))}
                Spacer(Modifier.weight(1f))
            }
        }
        val batchPhotos=orderedDisplayed.filter { it.id in selectedSet && it.mediaType==MediaType.PHOTO && !it.isPrivate && !it.hidden && it.savedUri!=null }
        if(onBatchPhotoEdit!=null && batchPhotos.size>=2) {
            val photoIds=batchPhotos.map { it.id }.toSet()
            Surface(onClick={onBatchPhotoEdit(queue.filter { it in photoIds })},
                modifier=Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),
                shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceVariant,
                border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary)) {
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Layers,null,tint=MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Пакетный редактор",fontWeight=FontWeight.SemiBold)
                        Text("${batchPhotos.size} фото",style=MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Rounded.ChevronRight,null)
                }
            }
        }
        }
        Box(Modifier.weight(1f)) {
        // A cold or revoked catalogue has no authorized rows to render. Keep
        // navigation outside the lazy grid during this phase; never fabricate
        // album counts or expose an unverified cached cover.
        val awaitingGrid = !canPrepare || (!gridReady &&
            (tab == 0 || albumSettings.excludedFromMedia.isNotEmpty()))
        if (awaitingGrid) {
            Column(Modifier.fillMaxSize().testTag("gallery-catalog-pending")) {
                if (!detailOpen) header() else Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(::closeAlbum) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Все альбомы") }
                    Text(selectionTitle, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val previewBlock = when {
                    startup==null -> "NO_SNAPSHOT"
                    !startup.valid() -> "REVOKED"
                    !startup.hasAlbumSummary && (tab!=0 || selection!="all" || detailOpen) -> "SCOPE"
                    search.isNotBlank() || searchVisible==true -> "SEARCH"
                    selecting || archiveOpen -> "MODE"
                    startup.excludedFromMedia!=albumSettings.excludedFromMedia -> "EXCLUSION_CHANGED"
                    message!=null || settingsError!=null || error!=null -> "ERROR"
                    tab==1 || (!detailOpen && selection=="all") -> null
                    albumFileSort==GalleryAlbumFileSort.DATE_NEW &&
                        (selection=="all" || selection=="videos" || selection=="favorites" ||
                            startup.snapshot.albums.any{album->album.album.key==selection}) -> null
                    else -> "SORT_OR_ALBUM"
                }
                LaunchedEffect(startup!=null,previewBlock,source,tab) {
                    if(com.domenota.medialoader.core.logging.AppLog.isDetailedPerformance())
                        com.domenota.medialoader.core.logging.AppLog.i("Library",
                            "Gallery startup presentation · source=$source · reason=${previewBlock?:"READY"} · kind=${when{startup==null->"NONE";startup.hasAlbumSummary->"SQL";else->"PROVIDER"}} · tab=$tab · excluded=${albumSettings.excludedFromMedia.size} · previewExcluded=${startup?.excludedFromMedia?.size?:0}")
                }
                val preview = startup?.takeIf { previewBlock==null && it.valid() }
                if(preview!=null) GalleryStartupPreview(preview,tab,selection,albumSettings,
                    if(tab==1)albumGridState else mediaGridState,::openAlbum,
                    Modifier.weight(1f),bottomPadding=with(density){galleryOverlayHeightPx.toDp()})
                else Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (message == null && settingsError == null && error == null) {
                            var showSlowFallback by remember(source,tab,selection){mutableStateOf(false)}
                            LaunchedEffect(source,tab,selection) {
                                delay(1500L)
                                showSlowFallback=true
                            }
                            if(showSlowFallback) {
                                GalleryScanProgress(Modifier.widthIn(max = 240.dp))
                                Text("Подготовка галереи", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else LibraryStatus(false, message, settingsError ?: error, false, "Нет фото и видео")
                    }
                }
            }
        } else {
        LazyVerticalGrid(columns = GridCells.Fixed(if (tab == 1) 6 else 4), state = if (tab == 1) albumGridState else mediaGridState,
            modifier = Modifier.fillMaxSize().testTag("gallery-library")
                .onSizeChanged { albumViewport = it }
                .pointerInput(tab, queue) {
                    if (tab != 0) return@pointerInput
                    detectDragGesturesAfterLongPress(
                        onDragStart = { point ->
                            val first = galleryItemAt(point)
                            if (first != null) {
                                dragSelectionAnchor = first
                                dragSelectionPointer = point
                                dragSelectionBase = selectedIds.toSet()
                                dragSelectionEnd = null
                                updateGalleryDrag(point)
                            }
                        },
                        onDrag = { change, distance ->
                            if (dragSelectionAnchor != null) {
                                change.consume()
                                dragSelectionPointer += distance
                                updateGalleryDrag(dragSelectionPointer)
                            }
                        },
                        onDragEnd = {
                            dragSelectionAnchor = null
                            dragSelectionEnd = null
                        },
                        onDragCancel = {
                            dragSelectionAnchor = null
                            dragSelectionEnd = null
                        },
                    )
                }
                .pointerInput(tab, albums, albumSettings.hiddenAlbums, otherAlbumsExpanded) {
                    if (tab != 1) return@pointerInput
                    detectDragGesturesAfterLongPress(
                        onDragStart = { point ->
                            val hit = albumGridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                item.key.toString().startsWith("album:") &&
                                    point.x >= item.offset.x && point.x < item.offset.x + item.size.width &&
                                    point.y >= item.offset.y && point.y < item.offset.y + item.size.height
                            }
                            draggingAlbumKey = hit?.key?.toString()?.removePrefix("album:")
                            draggedPointer = point
                        },
                        onDrag = { change, distance ->
                            if (draggingAlbumKey != null) {
                                change.consume()
                                draggedPointer += distance
                            }
                        },
                        onDragEnd = {
                            val from = draggingAlbumKey
                            if (from != null) {
                                val visible = albumGridState.layoutInfo.visibleItemsInfo
                                val hit = visible.firstOrNull { item -> draggedPointer.x >= item.offset.x && draggedPointer.x < item.offset.x + item.size.width &&
                                    draggedPointer.y >= item.offset.y && draggedPointer.y < item.offset.y + item.size.height }
                                val hitKey = hit?.key?.toString()
                                val target = hitKey?.takeIf { it.startsWith("album:") }?.removePrefix("album:")
                                val boundary = visible.firstOrNull { it.key == "albums-title" }?.offset?.y
                                val toQuick = when {
                                    boundary != null -> draggedPointer.y < boundary
                                    hitKey == "quick-title" || hitKey?.startsWith("quick:") == true -> true
                                    target != null -> target in albumSettings.quickAlbums
                                    hitKey == "albums-title" || hitKey == "other-albums-title" -> false
                                    else -> null
                                }
                                if (toQuick != null && draggedPointer.x in 0f..albumViewport.width.toFloat() && draggedPointer.y in 0f..albumViewport.height.toFloat())
                                    saveSettings(dropGalleryAlbum(albumSettings, albums, from, target, toQuick))
                            }
                            draggingAlbumKey = null
                            draggedPointer = Offset.Zero
                        },
                        onDragCancel = {
                            draggingAlbumKey = null
                            draggedPointer = Offset.Zero
                        },
                    )
                },
            horizontalArrangement = Arrangement.spacedBy(if (tab == 1) 0.dp else 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            // Media flows beneath the floating switcher, rather than ending in
            // a fixed, opaque 106dp blank strip.
            // Leave enough scroll tail to expose the final row above the overlay.
            // The tail lives *inside* the scrollable grid, not in Scaffold.
            contentPadding = PaddingValues(end = if (tab == 0 && orderedDisplayed.size > 4) galleryFastScrollLaneWidth else 0.dp,
                bottom = with(density) { galleryOverlayHeightPx.toDp() } + 12.dp)) {
            item(key = "gallery-controls", span = { GridItemSpan(maxLineSpan) }) {
                if (!selecting) Column {
                    if (!detailOpen) header() else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(::closeAlbum) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Все альбомы") }
                        Text(if(selection=="all")"Все файлы" else selectionTitle, Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box {
                            IconButton(
                                onClick = { albumSortMenuExpanded = true },
                                modifier = Modifier.testTag("album-file-sort"),
                            ) {
                                Icon(Icons.Rounded.Sort, "Сортировка файлов альбома", tint = Color.White)
                            }
                            DropdownMenu(
                                expanded = albumSortMenuExpanded,
                                onDismissRequest = { albumSortMenuExpanded = false },
                            ) {
                                GalleryAlbumFileSort.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label, color = if (albumFileSort == option) com.domenota.medialoader.ui.theme.musicPlaybackAccent else MaterialTheme.colorScheme.onSurface) },
                                        onClick = {
                                            albumSortMenuExpanded = false
                                            albumFileSortStore.save(source.name, selection, option)
                                            albumFileSort = option
                                            selectedJumpDate = null
                                        },
                                    )
                                }
                            }
                        }
                        if (onTrash != null) IconButton(onTrash) {
                            Icon(Icons.Rounded.DeleteOutline, "Корзина")
                        }
                    }
                    if (searchVisible != false) OutlinedTextField(search, { search = it },
                        Modifier.fillMaxWidth().padding(horizontal = 17.dp).padding(bottom = 12.dp),
                        singleLine = true, label = { Text("Поиск фото и видео") }, shape = RoundedCornerShape(12.dp),
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                if(search.isNotEmpty())IconButton({search=""}){Icon(Icons.Rounded.Close,"Очистить поиск")}
                                if(!detailOpen && ocr!=null && onOpenOcrTask!=null)GalleryOcrIndicator(ocr,onOpenOcrTask)
                            }
                        })
                    if (searchVisible == true && !detailOpen && noteQuery.isNotEmpty())
                        noteSearchNotice?.let { Text(it,Modifier.padding(horizontal=17.dp,vertical=4.dp),
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (searchVisible == true && !detailOpen && ocr != null)
                        GalleryOcrNotice(ocr,Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=2.dp))
                    if (searchVisible == true && !detailOpen && onOpenDuplicates != null)
                        DuplicateSearchShortcut(onOpenDuplicates, Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 4.dp))
                    Box(Modifier.padding(horizontal = 17.dp)) { LibraryStatus(loading || (tab==0 && !gridReady), message, settingsError ?: error,
                        tab == 0 && gridReady && visibleDisplayed.isEmpty(), "Нет фото и видео") }
                }
            }
            if (tab == 1) {
                if (source==LibrarySource.APP && !unifiedDrawerRoutes) item(key="archive-entry",span={GridItemSpan(maxLineSpan)}) {
                    Surface(onClick={ if (onOpenSimpleArchive != null) onOpenSimpleArchive() else archiveOpen=true },
                        modifier=Modifier.fillMaxWidth().padding(horizontal=17.dp,vertical=8.dp)
                            .testTag("gallery-archive-entry"),
                        shape=RoundedCornerShape(16.dp),
                        color=MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(15.dp),
                            verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.Archive,"Архив",Modifier.size(28.dp),
                                tint=MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("Архив",fontWeight=FontWeight.SemiBold)
                                Text("Папки и выбранные файлы",fontSize=12.sp,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.Rounded.ChevronRight,null)
                        }
                    }
                }
                if(collectionContent!=null)item(key="collections",span={GridItemSpan(maxLineSpan)}){collectionContent()}
                // The root supplies only complete album generations. Do not
                // fabricate zero-count quick shortcuts on cold/denied access.
                if(preparedBrowse?.usable != false) {
                item(key = "quick-title", span = { GridItemSpan(maxLineSpan) }) { GallerySectionTitle("Быстрый доступ") }
                itemsIndexed(defaultQuickItems, key = { _, shortcut -> "quick:${shortcut.key}" },
                    span = { _, _ -> GridItemSpan(3) }) { index, shortcut ->
                    GalleryQuickAccessCell(
                        shortcut = shortcut,
                        index = index,
                        thumbnailVersion = shortcut.cover?.let(thumbnailVersion),
                        thumbnailPriority = cameraPriority.takeUnless { shortcut.kind == GalleryQuickKind.CAMERA },
                        onOpen = { openAlbum(shortcut.key, shortcut.title) },
                    )
                }
                itemsIndexed(quickAlbums, key = { _, album -> "album:${album.key}" },
                    span = { _, _ -> GridItemSpan(3) }) { index, album ->
                    GalleryQuickAccessCell(
                        shortcut = GalleryQuickItem(album.key, album.name, GalleryQuickKind.ALBUM,
                            album.count, album.cover),
                        index = index + defaultQuickItems.size,
                        thumbnailVersion = album.cover?.let(thumbnailVersion),
                        thumbnailPriority = cameraPriority,
                        dragged = draggingAlbumKey == album.key,
                        mediaExcluded = albumMediaExcluded(album.key),
                        systemVisibility = ordinaryVisibility(album.key),
                        logicalArchive = logicalArchive(album.key),
                        visibilityPending = ordinaryVisibility(album.key) && pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                        visibilityEnabled = !ordinaryVisibility(album.key) || pendingVisibilityFolderId == null || pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                        onOpen = { openAlbum(album.key, album.name) },
                        onUnpin = { saveSettings(albumSettings.copy(
                            quickAlbums = albumSettings.quickAlbums - album.key)) },
                        onToggleMedia = { toggleAlbumMedia(album.key) },
                        onDelete = { deletingAlbum = album },
                    )
                }
                item(key = "albums-title", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { GallerySectionTitle(if (source == LibrarySource.APP) "Мои папки" else "Альбомы") }
                        IconButton({ creating = true }, Modifier.padding(end = 8.dp)) { Icon(Icons.Rounded.Add, "Создать папку") }
                    }
                }
                itemsIndexed(regularAlbums, key = { _, album -> "album:${album.key}" },
                    span = { _, _ -> GridItemSpan(2) }) { index, album ->
                    GalleryAlbumCell(
                        album = album, index = index, hidden = false,
                        thumbnailVersion = album.cover?.let(thumbnailVersion), thumbnailPriority = cameraPriority,
                        mediaExcluded = albumMediaExcluded(album.key),
                        systemVisibility = ordinaryVisibility(album.key),
                        logicalArchive = logicalArchive(album.key),
                        visibilityPending = ordinaryVisibility(album.key) && pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                        visibilityEnabled = !ordinaryVisibility(album.key) || pendingVisibilityFolderId == null || pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                        dragged = draggingAlbumKey == album.key,
                        columns = 3,
                        onOpen = { openAlbum(album.key, album.name) },
                        onHide = {
                            saveSettings(albumSettings.copy(hiddenAlbums = albumSettings.hiddenAlbums + album.key))
                        },
                        onToggleMedia = { toggleAlbumMedia(album.key) },
                        onDelete = { deletingAlbum = album },
                    )
                }
                if (otherAlbums.isNotEmpty()) {
                    item(key = "other-albums-title", span = { GridItemSpan(maxLineSpan) }) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 10.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            onClick = { otherAlbumsExpanded = !otherAlbumsExpanded },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, null,
                                    tint = MaterialTheme.colorScheme.onSurface)
                                Text("Другие альбомы", modifier = Modifier.weight(1f),
                                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text("${otherAlbums.size}",
                                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Icon(if (otherAlbumsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    if (otherAlbumsExpanded) "Свернуть" else "Развернуть")
                            }
                        }
                    }
                    if (otherAlbumsExpanded) {
                        itemsIndexed(otherAlbums, key = { _, album -> "album:${album.key}" },
                            span = { _, _ -> GridItemSpan(2) }) { index, album ->
                            GalleryAlbumCell(
                                album = album, index = index, hidden = true,
                                thumbnailVersion = album.cover?.let(thumbnailVersion), thumbnailPriority = cameraPriority,
                                mediaExcluded = albumMediaExcluded(album.key),
                                systemVisibility = ordinaryVisibility(album.key),
                        logicalArchive = logicalArchive(album.key),
                                visibilityPending = ordinaryVisibility(album.key) && pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                                visibilityEnabled = !ordinaryVisibility(album.key) || pendingVisibilityFolderId == null || pendingVisibilityFolderId == album.key.removePrefix("folder:"),
                                dragged = draggingAlbumKey == album.key,
                                columns = 3,
                                onOpen = { openAlbum(album.key, album.name) },
                                onHide = {
                                    saveSettings(albumSettings.copy(
                                        hiddenAlbums = albumSettings.hiddenAlbums - album.key))
                                },
                                onToggleMedia = { toggleAlbumMedia(album.key) },
                                onDelete = { deletingAlbum = album },
                            )
                        }
                    }
                }
                }
            } else {
                if (detailOpen && !GalleryAlbumFileOrder.groupedByDate(albumFileSort)) {
                    items(orderedDisplayed, key = { it.id }) { row ->
                        GalleryMediaCell(row, catalog[row.id]?.isFavorite == true,
                            { if (selecting) toggle(row.id) else openMedia(row.id, queue) },
                            { mutate { onFavorite(row.id, catalog[row.id]?.isFavorite != true) } },
                            { folderTarget = row.id }, { shareMedia(row.id) }, { onDelete(row.id) },
                            { renameTarget = row }, { onMoveToPrivate(row.id) },
                            selecting = selecting, selected = row.id in selectedSet,
                            onSelect = { toggle(row.id) },
                            onLongSelect = { selectedIds = ArrayList(selectedIds.toSet() + row.id) }, highlighted = row.id == highlightedMedia, thumbnailVersion = thumbnailVersion(row),
                            onArchive = onSimpleArchive?.let { action -> { action(listOf(row.id)) } })
                    }
                } else dateSections.forEach { (date, rows) ->
                        item(key = "date:$date", span = { GridItemSpan(maxLineSpan) }) {
                            val dayIds = grid?.dayIds?.get(date).orEmpty()
                            val selectedInDay = daySelectionCounts[date] ?: 0
                            Row(
                                Modifier.fillMaxWidth().padding(start = 17.dp, end = 9.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val today = LocalDate.now()
                                Column(Modifier.weight(1f)) {
                                    Text(when(date) { today -> "Сегодня"; today.minusDays(1) -> "Вчера"; else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) },
                                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(if (selectedInDay > 0) "${selectedInDay}/${rows.size} выбрано" else RussianQuantity.FILE.count(rows.size),
                                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(
                                    onClick = {
                                        selectedIds = ArrayList(toggleGalleryDaySelection(selectedSet, queue, dayIds))
                                    },
                                    modifier = Modifier.testTag("select-day:$date").semantics {
                                        contentDescription = "Выбрать все файлы за $date"
                                    },
                                ) {
                                    Icon(when {
                                        selectedInDay == dayIds.size -> Icons.Rounded.CheckCircle
                                        selectedInDay > 0 -> Icons.Rounded.RemoveCircleOutline
                                        else -> Icons.Rounded.RadioButtonUnchecked
                                    }, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (selectedInDay == dayIds.size) "Снять выбор" else "Выбрать все", fontSize = 12.sp)
                                }
                            }
                        }
                        items(rows, key = { it.id }) { row ->
                            GalleryMediaCell(row, catalog[row.id]?.isFavorite == true, { if (selecting) toggle(row.id) else openMedia(row.id, queue) },
                                { mutate { onFavorite(row.id, catalog[row.id]?.isFavorite != true) } }, { folderTarget = row.id },
                                { shareMedia(row.id) }, { onDelete(row.id) }, { renameTarget = row }, { onMoveToPrivate(row.id) },
                                selecting = selecting, selected = row.id in selectedSet,
                                onSelect = { toggle(row.id) },
                                onLongSelect = { selectedIds = ArrayList(selectedIds.toSet() + row.id) }, highlighted = row.id == highlightedMedia, thumbnailVersion = thumbnailVersion(row),
                            onArchive = onSimpleArchive?.let { action -> { action(listOf(row.id)) } })
                        }
                    }
            }
        }
        }
        if (!awaitingGrid && tab == 0 && dragSelectionAnchor == null) {
            GalleryFastScroll(mediaGridState, galleryScrollLabels,
                Modifier.align(Alignment.CenterEnd)
                    .padding(bottom = with(density) { galleryOverlayHeightPx.toDp() })
                    .zIndex(4f))
        }
        // Floating drag preview remains present even when its original row scrolls out of view.
        draggingAlbumKey?.let { key ->
            orderedAlbums.firstOrNull { it.key == key }?.let { album ->
                Surface(
                    modifier = Modifier.offset {
                        IntOffset(
                            (draggedPointer.x - with(density) { 67.dp.toPx() }).roundToInt()
                                .coerceAtLeast(0),
                            (draggedPointer.y - with(density) { 48.dp.toPx() }).roundToInt()
                                .coerceAtLeast(0)
                        )
                    }.width(134.dp).zIndex(5f).alpha(0.93f),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 9.dp,
                ) {
                    Column(Modifier.padding(9.dp)) {
                        album.cover?.let { cover ->
                            DownloadThumbnail(cover.savedUri, cover.previewUrl,
                                cover.toUi().kind,
                                Modifier.fillMaxWidth().height(65.dp).clip(RoundedCornerShape(9.dp)), progressive = true,
                                galleryVersion = thumbnailVersion(cover))
                        }
                        Text(album.name, fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
            .onSizeChanged { galleryOverlayHeightPx = it.height }.zIndex(6f)) {
            if (!detailOpen && !selecting) LibraryBottomSwitcher(AppMode.GALLERY, tab, ::selectTab)
        }
        }
    }
    moveSnapshot?.let { snapshot ->
        GalleryBulkAlbumMoveSheet(
            selected = snapshot,
            albums = albums,
            deviceAlbums = buckets,
            source = source,
            onCreateFolder = onCreateFolder,
            onSetFolder = onSetFolder,
            onDismiss = { moveSnapshot = null; removingDeviceAlbum = null },
            removingDeviceAlbum = removingDeviceAlbum,
            onDeviceMoveCompleted = onDeviceAlbumsChanged,
            onFinished = { done, message ->
                selectedIds = ArrayList(GalleryAlbumMovePolicy.remainingSelection(selectedIds, done))
                val removedAlbum = removingDeviceAlbum
                moveSnapshot = null; removingDeviceAlbum = null
                if (removedAlbum != null && done.size == snapshot.size)
                    saveSettings(removeGalleryAlbumSettings(albumSettings, "device:$removedAlbum"))
                error = if (done.size == snapshot.size) null else message
                AppNotice.post(context, message)
            },
        )
    }
    deletingAlbum?.let { album ->
        val appFolder = album.key.startsWith("folder:")
        val albumRows = browse.select(album.key, "")
        var includeContents by remember(album.key) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { deletingAlbum = null },
            title = { Text("Удалить альбом?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (includeContents)
                        "В альбоме «${album.name}» ${RussianQuantity.FILE.count(albumRows.size)}. Содержимое будет перемещено в корзину с возможностью восстановления."
                    else if (appFolder) "Альбом «${album.name}» будет удалён из MediaLoader. Файлы сохранятся в «Медиа»."
                    else "Чтобы убрать альбом «${album.name}», перемести его ${RussianQuantity.FILE.count(albumRows.size)} в другую папку телефона. Папку можно выбрать следующим шагом.")
                    if (albumRows.isNotEmpty() && (if (appFolder) onTrashFolderContents != null else onTrashDeviceAlbum != null)) {
                        val mark = if (includeContents) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(includeContents, role = Role.Checkbox, onValueChange = { includeContents = it }),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(24.dp).border(2.dp,mark,CircleShape).background(if (includeContents) mark else Color.Transparent,CircleShape),
                                contentAlignment = Alignment.Center) {
                                if (includeContents) Icon(Icons.Rounded.Check,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onPrimary)
                            }
                            Text("Удалить также содержимое")
                        }
                        if (includeContents) Text(if(appFolder && album.key.removePrefix("folder:") in hiddenFolderIds)
                            "Скрытые файлы сначала будут восстановлены в исходные места, затем перенесены в корзину. При неполном переносе альбом сохранится."
                        else "Файлы исчезнут и из других обычных представлений. При неполном переносе альбом сохранится.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingAlbum = null
                        if (appFolder && includeContents) {
                            onTrashFolderContents?.invoke(album.key.removePrefix("folder:"), albumRows.map { it.id })
                        } else if (appFolder) {
                            mutate {
                                onDeleteFolder(album.key.removePrefix("folder:"))
                                saveSettings(removeGalleryAlbumSettings(albumSettings, album.key))
                            }
                        } else if (!PhysicalAlbumPolicy.fullAccess(context)) {
                            val reason = "Для удаления альбома нужен полный доступ к фото и видео Android 11+."
                            error = reason
                            AppNotice.post(context,reason)
                        } else if (includeContents) {
                            onTrashDeviceAlbum?.invoke(album.key.removePrefix("device:"), albumRows.map { it.id })
                        } else {
                            removingDeviceAlbum = album.key.removePrefix("device:")
                            moveSnapshot = albumRows.toList()
                        }
                    },
                    enabled = !loading && (appFolder || (album.key.startsWith("device:") && onTrashDeviceAlbum != null && albumRows.isNotEmpty()))
                ) { Text(if (includeContents) "В корзину" else if (appFolder) "Удалить" else "Выбрать папку", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ deletingAlbum = null }) { Text("Отмена") } },
        )
    }
    if (showDatePicker && selectableDateRange != null) {
        GalleryDatePicker(
            range = selectableDateRange,
            onDismiss = { showDatePicker = false },
            onPick = { chosen ->
                showDatePicker = false
                selectedJumpDate = chosen
            },
        )
    }
    if (creating) LibraryNameDialog("Новая папка", "", { creating = false }) { name ->
        val id = onCreateFolder(name); creating = false; openAlbum("folder:$id", name)
    }
    renameTarget?.let { row -> LibraryNameDialog("Переименовать", row.originalName, { renameTarget = null }) { name ->
        onRename(row.id, name); renameTarget = null
    } }
    folderTarget?.let { id ->
        if (browse.items.any { it.id == id } && preparedBrowse?.usable != false) {
            GalleryFolderPickerSheet(folders, catalog[id]?.folderId, { folderTarget = null }) { folder ->
                mutate { onSetFolder(id, folder); folderTarget = null }
            }
        } else LaunchedEffect(id) { folderTarget = null }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryFolderPickerSheet(folders: List<CatalogFolderEntity>, currentFolder: String?,
    onDismiss: () -> Unit, onChoose: (String?) -> Unit) {
    var search by remember { mutableStateOf("") }
    com.domenota.medialoader.ui.components.NoticeSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Выбрать папку", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold)
                IconButton(onDismiss) { Icon(Icons.Rounded.Close, "Закрыть") }
            }
            if (folders.size > 5) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                singleLine = true, placeholder = { Text("Поиск папки") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(12.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                GalleryFolderPickerRow("Без папки", null, currentFolder == null) { onChoose(null) }
                if (folders.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 5.dp))
                folders.filter { it.name.contains(search.trim(), ignoreCase = true) }.forEach { folder ->
                    GalleryFolderPickerRow(folder.name, folder.id, currentFolder == folder.id) { onChoose(folder.id) }
                }
            }
        }
    }
}

@Composable
private fun GalleryFolderPickerRow(name: String, id: String?, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (id == null) Icons.Rounded.FolderOff else Icons.Rounded.Folder, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Icon(Icons.Rounded.Check, "Текущая папка", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryAlbumCell(
    album: GalleryAlbum, index: Int, hidden: Boolean, mediaExcluded: Boolean,
    dragged: Boolean, onOpen: () -> Unit, onHide: () -> Unit,
    onToggleMedia: () -> Unit, onDelete: () -> Unit, columns: Int = 2, pinned: Boolean = false,
    systemVisibility: Boolean = false, visibilityPending: Boolean = false, visibilityEnabled: Boolean = true,
    logicalArchive: Boolean = false,
    thumbnailVersion: String? = null,
    thumbnailPriority: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
) {
    var menu by remember { mutableStateOf(false) }
    com.domenota.medialoader.ui.components.ReportDrawerOverlay(menu)
    Column(
        Modifier
            .alpha(if (dragged) 0.30f else 1f)
            .padding(start = 8.dp, end = 8.dp, bottom = 18.dp)
            .fillMaxWidth()
            .clickable(onClick = onOpen)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            val cover = album.cover
            if (cover != null) DownloadThumbnail(
                cover.savedUri, cover.previewUrl, cover.toUi().kind, Modifier.fillMaxSize(), progressive = true,
                galleryVersion = thumbnailVersion, galleryPriority = thumbnailPriority
            )
            else Icon(Icons.Rounded.PhotoLibrary, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (mediaExcluded) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(3.dp)
                        .background(Color.Black.copy(alpha = .65f), RoundedCornerShape(8.dp))
                        .padding(5.dp)
                ) {
                    Icon(Icons.Rounded.VisibilityOff, "Файлы скрыты из «Медиа»",
                        Modifier.size(19.dp), tint = Color.White)
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                IconButton({ menu = true }, modifier = Modifier.size(48.dp)) {
                    Box(Modifier.fillMaxSize().padding(4.dp), contentAlignment = Alignment.TopEnd) {
                        Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = .55f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.MoreVert, "Управление альбомом ${album.name}", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(if (pinned) "Убрать из быстрого доступа" else if (hidden) "Вернуть в альбомы" else "В другие альбомы") },
                        { menu = false; onHide() },
                        leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) })
                    DropdownMenuItem({
                        Text(if (logicalArchive) "В архив" else if (visibilityPending) "Продолжить перенос"
                        else if (systemVisibility) { if (mediaExcluded) "Показывать в медиатеке" else "Скрыть из медиатеки" }
                        else if (mediaExcluded) "Показывать файлы в «Медиа»" else "Скрыть файлы из «Медиа»")
                    }, { menu = false; onToggleMedia() }, enabled = visibilityEnabled,
                        leadingIcon = { if (logicalArchive) com.domenota.medialoader.ui.components.ArchiveActionIcon(null) else Icon(Icons.Rounded.RemoveRedEye, null) })
                    DropdownMenuItem({ Text("Удалить альбом", color = MaterialTheme.colorScheme.error) },
                        { menu = false; onDelete() },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) })
                }
            }
        }
        Text(album.name, Modifier.padding(top = 8.dp), fontSize = 13.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (visibilityPending) "Перенос не завершён" else RussianQuantity.FILE.count(album.count), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(album.origin, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GallerySectionTitle(text: String) { Text(text, Modifier.padding(horizontal = 17.dp, vertical = 15.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryMediaCell(item: DownloadEntity, favorite: Boolean, onOpen: () -> Unit, onFavorite: () -> Unit,
                             onFolder: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit, onRename: () -> Unit, onPrivate: () -> Unit,
                             selecting: Boolean, selected: Boolean, onSelect: () -> Unit,
                             onLongSelect: () -> Unit, highlighted: Boolean = false, thumbnailVersion: String? = null,
                             onArchive: (() -> Unit)? = null) {
    val shownName = displayFileName(item)
    val thumbnailKind = remember(item.mediaType) { item.toUi().kind }
    var menu by remember { mutableStateOf(false) }
    com.domenota.medialoader.ui.components.ReportDrawerOverlay(menu)
    Box(Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainer)
        .semantics { contentDescription = shownName }
        .combinedClickable(onClick = onOpen, onLongClick = onLongSelect, onLongClickLabel = "Выбрать файл")) {
        DownloadThumbnail(item.savedUri, item.previewUrl, thumbnailKind, Modifier.fillMaxSize(), progressive = true,
            galleryVersion = thumbnailVersion)
        if (highlighted) Box(Modifier.matchParentSize().border(3.dp, if (com.domenota.medialoader.ui.theme.isDarkPalette) com.domenota.medialoader.ui.theme.AppGold else com.domenota.medialoader.ui.theme.LightAppAccent))
        if(selecting) {
            val accent=if(com.domenota.medialoader.ui.theme.isDarkPalette)com.domenota.medialoader.ui.theme.AppGold else com.domenota.medialoader.ui.theme.LightAppAccent
            if(selected)Box(Modifier.matchParentSize().border(2.dp,accent))
            Box(Modifier.align(Alignment.TopStart).size(40.dp).clickable(onClick=onSelect)
                .semantics{contentDescription=if(selected)"Снять выделение" else "Выбрать файл"}){
                Box(Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp)
                    .background(if(selected)accent else Color.Black.copy(alpha=.48f),CircleShape)
                    .border(1.5.dp,if(selected)accent else Color.White,CircleShape),contentAlignment=Alignment.Center){
                    if(selected)Icon(Icons.Rounded.Check,null,Modifier.size(16.dp),tint=if(com.domenota.medialoader.ui.theme.isDarkPalette)Color.Black else Color.White)
                }
            }
        }
        else IconButton({ menu = true }, Modifier.align(Alignment.TopEnd).size(32.dp)) {
            Icon(Icons.Rounded.MoreVert, "Действия: $shownName", tint = Color.White,
                modifier = Modifier.background(Color.Black.copy(alpha = .3f), RoundedCornerShape(8.dp)).size(22.dp))
        }
        if (item.mediaType == MediaType.VIDEO) Row(Modifier.align(Alignment.BottomEnd).padding(4.dp)
            .background(Color.Black.copy(alpha = .45f), RoundedCornerShape(4.dp)).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PlayArrow, "Видео", Modifier.size(13.dp), Color.White)
            val seconds = (item.durationMs ?: 0) / 1000
            Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", color = Color.White, fontSize = 10.sp)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(if (favorite) "Убрать из избранного" else "В избранное") }, { menu = false; onFavorite() }, leadingIcon = { Icon(Icons.Rounded.FavoriteBorder, null) })
            DropdownMenuItem({ Text("Добавить в папку") }, { menu = false; onFolder() }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) })
            if (onArchive != null) DropdownMenuItem({ Text("В архив") }, { menu = false; onArchive() },
                leadingIcon = { ArchiveActionIcon(null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
            DropdownMenuItem({ Text("Поделиться") }, { menu = false; onShare() }, leadingIcon = { Icon(Icons.Rounded.Share, null) })
            if (item.providerId != "device") {
                DropdownMenuItem({ Text("Переименовать") }, { menu = false; onRename() }, leadingIcon = { Icon(com.domenota.medialoader.ui.components.MediaEditOutline, null) })
                DropdownMenuItem({ Text("Переместить в личное") }, { menu = false; onPrivate() }, leadingIcon = { Icon(Icons.Rounded.Lock, null) })
            }
            DropdownMenuItem({ Text("Удалить", color = MaterialTheme.colorScheme.error) }, { menu = false; onDelete() },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) })
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryDatePicker(range: GalleryDateRange, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val selectableDates = remember(range) { object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean = range.contains(
            Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate())
        override fun isSelectableYear(year: Int): Boolean = year in range.years
    } }
    val state = rememberDatePickerState(yearRange = range.years, selectableDates = selectableDates)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { millis ->
                    // Material DatePicker encodes dates in UTC, not the phone's current timezone.
                    val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                    if (range.contains(date)) onPick(date)
                }
            }, enabled = state.selectedDateMillis?.let { millis ->
                range.contains(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
            } == true) { Text("Перейти") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    ) {
        DatePicker(state = state)
    }
}
