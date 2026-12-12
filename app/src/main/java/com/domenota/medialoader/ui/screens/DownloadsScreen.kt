package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.ui.model.displayFileName
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.SelectAll
import com.domenota.medialoader.ui.components.BulkSelectionAction
import com.domenota.medialoader.ui.components.ArchiveActionIcon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import com.domenota.medialoader.ui.components.DownloadGroupCard
import com.domenota.medialoader.data.catalog.runFileBatch
import com.domenota.medialoader.data.storage.SavedFileStatus
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.domenota.medialoader.ui.components.NeutralTextButton as TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.domenota.medialoader.ui.components.AppNotice
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.ui.components.AppCard
import com.domenota.medialoader.ui.components.DownloadRow
import com.domenota.medialoader.ui.components.DownloadThumbnail
import com.domenota.medialoader.ui.components.BulkProgressCard
import com.domenota.medialoader.data.bulk.BulkState
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.ui.components.EmptyStateCard
import com.domenota.medialoader.ui.components.SectionTitle
import com.domenota.medialoader.ui.components.SourceIcon
import com.domenota.medialoader.ui.model.HistorySearch
import com.domenota.medialoader.ui.model.ThumbnailPrefetchPolicy
import com.domenota.medialoader.ui.model.DownloadUiItem
import com.domenota.medialoader.ui.model.DownloadUiState
import com.domenota.medialoader.ui.model.DownloadCatalogSelection
import com.domenota.medialoader.ui.model.MediaKind
import com.domenota.medialoader.ui.model.VkDownloadGroup
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import com.domenota.medialoader.ui.components.prepareDownloadThumbnail

private enum class DownloadSourceFilter(
    val label: String,
    val preferenceKey: String,
) {
    INSTAGRAM("Instagram", "downloads_filter_instagram"),
    YOUTUBE("YouTube", "downloads_filter_youtube"),
    VK("VK", "downloads_filter_vk"),
    RUTUBE("RUTUBE", "downloads_filter_rutube"),
    OTHER("Другие", "downloads_filter_other"),
}

private enum class DownloadTypeFilter(
    val label: String,
    val preferenceKey: String,
    val kind: MediaKind,
    val icon: ImageVector,
) {
    MUSIC("Музыка", "downloads_type_audio", MediaKind.AUDIO, Icons.Rounded.MusicNote),
    VIDEO("Видео", "downloads_type_video", MediaKind.VIDEO, Icons.Rounded.Videocam),
    PHOTO("Фото", "downloads_type_photo", MediaKind.IMAGE, Icons.Rounded.Image),
}

private fun sourceOf(providerId: String?): DownloadSourceFilter = when (providerId?.lowercase()) {
    "instagram" -> DownloadSourceFilter.INSTAGRAM
    "youtube" -> DownloadSourceFilter.YOUTUBE
    "vk" -> DownloadSourceFilter.VK
    "rutube" -> DownloadSourceFilter.RUTUBE
    else -> DownloadSourceFilter.OTHER
}

@Composable
fun DownloadsScreen(
    items: List<DownloadUiItem>,
    scrollToTopRequest: Int = 0,
    catalogFolders: List<CatalogFolderEntity> = emptyList(),
    catalogAssignments: List<CatalogAssignmentEntity> = emptyList(),
    galleryOnlyFolderIds: Set<String> = emptySet(),
    onCreateFolder: suspend (String) -> String = { "" },
    onRenameFolder: suspend (String, String) -> Unit = { _, _ -> },
    onDeleteFolder: suspend (String) -> Unit = {},
    onSetFolder: suspend (String, String?) -> Unit = { _, _ -> },
    onToggleFavorite: suspend (String) -> Unit = {},
    onOpenDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onShareDownload: (String) -> Unit,
    onHideDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onReanalyzeMissing: (String) -> Unit,
    onRenameDownload: (String, String) -> Unit,
    recognitionEnabled: Boolean = false,
    onRecognizeDownload: (String) -> Unit = {},
    onOpenPrivate: () -> Unit = {},
    onMoveToPrivate: (String) -> Unit = {},
    onMoveGroupToPrivate: (List<String>) -> Unit = {},
    onSimpleArchive: ((List<String>) -> Unit)? = null,
    onOpenSimpleArchive: (() -> Unit)? = null,
    onSetFavorite: suspend (String, Boolean) -> Unit = { _, _ -> },
    onDeleteGroupFile: suspend (String) -> Unit = {},
    onOpenGrid: ((String, List<String>) -> Unit)? = null,
    bulkState: BulkState = BulkState(),
    bulkDownloads: List<DownloadEntity> = emptyList(),
    onBulkDetails: () -> Unit = {},
    onBulkStopAnalysis: () -> Unit = {},
    onBulkPause: () -> Unit = {},
    onBulkResume: () -> Unit = {},
    onAddCollection: ((List<String>)->Unit)? = null,
    onPassport: ((String)->Unit)? = null,
    hiddenFolderIds: Set<String> = emptySet(),
    onFolderVisibility: (suspend (String, Boolean) -> Unit)? = null,
    pendingVisibilityFolderId: String? = null,
    nomediaFolderStatuses: Map<String,String> = emptyMap(),
    onCheckFolderAccess: (suspend (String)->Unit)? = null,
    onBrowseSafFiles: (suspend (String)->List<com.domenota.medialoader.data.catalog.visibility.NomediaSafEntry>)? = null,
    onVerifySafFile: (suspend (String,String)->Boolean)? = null,
    onOpenSafFile: (suspend (String,String)->android.net.Uri)? = null,
    onOpenFromFolder: ((String,List<String>,String?) -> Unit)? = null,
    onShareFromFolder: ((String,String?) -> Unit)? = null,
    onArchiveFolder: ((String) -> Unit)? = null,
    onArchivePublication: ((String, String, List<String>) -> Unit)? = null,
    fullyArchivedFolderIds: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val listScrollState = rememberLazyListState()
    val bulkDismissPrefs = remember(context) {
        context.getSharedPreferences("ml_bulk_summary_visibility", android.content.Context.MODE_PRIVATE)
    }
    var dismissedBulkJobId by rememberSaveable {
        mutableStateOf(bulkDismissPrefs.getString("dismissed_job_id", "").orEmpty())
    }
    fun dismissBulkSummary() {
        val id = bulkState.jobId
        if (id.isNotBlank()) {
            dismissedBulkJobId = id
            bulkDismissPrefs.edit().putString("dismissed_job_id", id).apply()
        }
    }
    // A finished job gets a short readable summary, then leaves the screen.
    // Its history is preserved even if the snapshot reports unmatched rows.
    LaunchedEffect(bulkState.jobId, bulkState.phase) {
        if (bulkState.phase == com.domenota.medialoader.data.bulk.BulkPhase.FINISHED &&
            bulkState.jobId.isNotBlank() && bulkState.jobId != dismissedBulkJobId) {
            kotlinx.coroutines.delay(7_000L)
            dismissBulkSummary()
        }
    }
    LaunchedEffect(listScrollState) {
        try {
            snapshotFlow { listScrollState.isScrollInProgress }.collectLatest { scrolling ->
                com.domenota.medialoader.data.playback.BackgroundMediaWork.setBusy("history-scroll", scrolling)
            }
        } finally {
            com.domenota.medialoader.data.playback.BackgroundMediaWork.setBusy("history-scroll", false)
        }
    }
    var expandedGroups by rememberSaveable { mutableStateOf(setOf<String>()) }
    var groupLimits by rememberSaveable { mutableStateOf(mapOf<String, Int>()) }
    val toggleGroup: (String) -> Unit = { id ->
        expandedGroups = if (id in expandedGroups) expandedGroups - id else expandedGroups + id
    }
    val showMore: (String) -> Unit = { id -> groupLimits = groupLimits + (id to ((groupLimits[id] ?: 24) + 24)) }
    LaunchedEffect(scrollToTopRequest) {
        if (scrollToTopRequest > 0) listScrollState.animateScrollToItem(0)
    }
    val prefs = remember(context) { context.getSharedPreferences("ui", 0) }
    var gridMode by rememberSaveable { mutableStateOf(prefs.getBoolean("downloads_grid", false)) }
    var instagramEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadSourceFilter.INSTAGRAM.preferenceKey, true)) }
    var youtubeEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadSourceFilter.YOUTUBE.preferenceKey, true)) }
    var vkEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadSourceFilter.VK.preferenceKey, true)) }
    var rutubeEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadSourceFilter.RUTUBE.preferenceKey, true)) }
    var otherEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadSourceFilter.OTHER.preferenceKey, true)) }
    var musicEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadTypeFilter.MUSIC.preferenceKey, true)) }
    var videoEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadTypeFilter.VIDEO.preferenceKey, true)) }
    var photoEnabled by rememberSaveable { mutableStateOf(prefs.getBoolean(DownloadTypeFilter.PHOTO.preferenceKey, true)) }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedHistoryIds by rememberSaveable { mutableStateOf(setOf<String>()) }
    var searchText by rememberSaveable { mutableStateOf("") }
    var selectedCatalog by rememberSaveable { mutableStateOf(CATALOG_ALL) }
    var folderSheetOpen by rememberSaveable { mutableStateOf(false) }
    var folderTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var folderGroupTargets by remember { mutableStateOf<List<String>>(emptyList()) }
    var deleteGroupTargets by remember { mutableStateOf<List<String>>(emptyList()) }
    var groupBusy by remember { mutableStateOf(false) }
    com.domenota.medialoader.ui.components.ReportDrawerScreen(
        !selectionMode && selectedHistoryIds.isEmpty() && !selectedCatalog.startsWith("folder:") &&
            !folderSheetOpen && folderTargetId==null && folderGroupTargets.isEmpty() &&
            deleteGroupTargets.isEmpty() && !groupBusy)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val assignmentById = remember(catalogAssignments) { catalogAssignments.associateBy { it.downloadId } }
    val folderNames = remember(catalogFolders) { catalogFolders.associate { it.id to it.name } }
    val navigableFolderIds = remember(catalogFolders, items, assignmentById, galleryOnlyFolderIds, fullyArchivedFolderIds) {
        visibleDownloadFolders(catalogFolders, items, assignmentById, galleryOnlyFolderIds,
            assigning = false, fullyArchivedFolderIds = fullyArchivedFolderIds).mapTo(mutableSetOf()) { it.id }
    }
    LaunchedEffect(selectedCatalog, navigableFolderIds) {
        if (selectedCatalog.startsWith("folder:") &&
            selectedCatalog.removePrefix("folder:") !in navigableFolderIds) {
            selectedCatalog = CATALOG_ALL
        }
    }

    fun groupAction(ids: List<String>, operation: suspend (String) -> Unit) {
        if (groupBusy) return
        groupBusy = true
        scope.launch {
            try {
                val result = runFileBatch(ids, true, operation)
                AppNotice.postBatch(context, "Результат операции", result, "Обработано")
            } finally { groupBusy = false }
        }
    }
    if (groupBusy) AlertDialog(onDismissRequest = {}, confirmButton = {},
        text = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(28.dp)); Text("Обрабатываем группу…")
        } })
    if (deleteGroupTargets.isNotEmpty()) AlertDialog(onDismissRequest = { deleteGroupTargets = emptyList() },
        title = { Text(if (selectionMode)
            com.domenota.medialoader.ui.components.deleteSelectionTitle(deleteGroupTargets.size)
            else "Удалить группу?") },
        text = { Text("Файлы будут перемещены в корзину. Их можно будет восстановить.") },
        confirmButton = { TextButton(onClick = {
            val ids = deleteGroupTargets
            deleteGroupTargets = emptyList()
            selectedHistoryIds = emptySet()
            selectionMode = false
            groupAction(ids) { id ->
                require(items.firstOrNull { it.id == id }?.state == DownloadUiState.COMPLETED) { "Дождись завершения загрузки" }
                onDeleteGroupFile(id)
            } }) {
            Text("В корзину", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { deleteGroupTargets = emptyList() }) { Text("Отмена") } })

    if (folderSheetOpen) DownloadFolderSheet(
        folders = catalogFolders,
        assignments = assignmentById,
        items = items,
        galleryOnlyFolderIds = galleryOnlyFolderIds,
        fullyArchivedFolderIds = fullyArchivedFolderIds,
        hiddenFolderIds = hiddenFolderIds,
        onFolderVisibility = onFolderVisibility,
        onArchiveFolder = onArchiveFolder,
        pendingVisibilityFolderId = pendingVisibilityFolderId,
        nomediaFolderStatuses = nomediaFolderStatuses,
        onCheckFolderAccess = onCheckFolderAccess,
        onBrowseSafFiles = onBrowseSafFiles,
        onVerifySafFile = onVerifySafFile,
        onOpenSafFile = onOpenSafFile,
        selectedKey = selectedCatalog,
        targetDownloadId = folderTargetId,
        onDismiss = { folderSheetOpen = false; folderTargetId = null; folderGroupTargets = emptyList() },
        onSelect = { selectedCatalog = it },
        onCreate = onCreateFolder,
        onRename = onRenameFolder,
        onDelete = onDeleteFolder,
        onAssign = { id, folder ->
            if (folderGroupTargets.isEmpty()) onSetFolder(id, folder)
            else {
                val result = runFileBatch(folderGroupTargets, true) { onSetFolder(it, folder) }
                AppNotice.postBatch(context, "Результат операции", result, "Обработано")
                check(result.failed == 0) { result.summary }
            }
        },
    )

    val hasOther = items.any { sourceOf(it.providerId) == DownloadSourceFilter.OTHER }
    val visibleSources = buildList {
        add(DownloadSourceFilter.INSTAGRAM)
        add(DownloadSourceFilter.YOUTUBE)
        add(DownloadSourceFilter.VK)
        add(DownloadSourceFilter.RUTUBE)
        if (hasOther) add(DownloadSourceFilter.OTHER)
    }

    fun isEnabled(source: DownloadSourceFilter): Boolean = when (source) {
        DownloadSourceFilter.INSTAGRAM -> instagramEnabled
        DownloadSourceFilter.YOUTUBE -> youtubeEnabled
        DownloadSourceFilter.VK -> vkEnabled
        DownloadSourceFilter.RUTUBE -> rutubeEnabled
        DownloadSourceFilter.OTHER -> otherEnabled
    }

    fun enableAll() {
        instagramEnabled = true
        youtubeEnabled = true
        vkEnabled = true
        rutubeEnabled = true
        if (hasOther) otherEnabled = true
        prefs.edit()
            .putBoolean(DownloadSourceFilter.INSTAGRAM.preferenceKey, true)
            .putBoolean(DownloadSourceFilter.YOUTUBE.preferenceKey, true)
            .putBoolean(DownloadSourceFilter.VK.preferenceKey, true)
            .putBoolean(DownloadSourceFilter.RUTUBE.preferenceKey, true)
            .putBoolean(DownloadSourceFilter.OTHER.preferenceKey, true)
            .apply()
    }

    fun selectSource(source: DownloadSourceFilter) {
        val all = visibleSources.toSet()
        val next = com.domenota.medialoader.ui.model.exclusiveFilterClick(
            all, visibleSources.filter(::isEnabled).toSet(), source,
        )
        instagramEnabled = DownloadSourceFilter.INSTAGRAM in next
        youtubeEnabled = DownloadSourceFilter.YOUTUBE in next
        vkEnabled = DownloadSourceFilter.VK in next
        rutubeEnabled = DownloadSourceFilter.RUTUBE in next
        otherEnabled = if (hasOther) DownloadSourceFilter.OTHER in next else true
        prefs.edit()
            .putBoolean(DownloadSourceFilter.INSTAGRAM.preferenceKey, instagramEnabled)
            .putBoolean(DownloadSourceFilter.YOUTUBE.preferenceKey, youtubeEnabled)
            .putBoolean(DownloadSourceFilter.VK.preferenceKey, vkEnabled)
            .putBoolean(DownloadSourceFilter.RUTUBE.preferenceKey, rutubeEnabled)
            .putBoolean(DownloadSourceFilter.OTHER.preferenceKey, otherEnabled)
            .apply()
    }

    fun isTypeEnabled(type: DownloadTypeFilter): Boolean = when (type) {
        DownloadTypeFilter.MUSIC -> musicEnabled
        DownloadTypeFilter.VIDEO -> videoEnabled
        DownloadTypeFilter.PHOTO -> photoEnabled
    }

    fun enableAllTypes() {
        musicEnabled = true
        videoEnabled = true
        photoEnabled = true
        prefs.edit()
            .putBoolean(DownloadTypeFilter.MUSIC.preferenceKey, true)
            .putBoolean(DownloadTypeFilter.VIDEO.preferenceKey, true)
            .putBoolean(DownloadTypeFilter.PHOTO.preferenceKey, true)
            .apply()
    }

    fun selectOnlyType(type: DownloadTypeFilter) {
        val next = com.domenota.medialoader.ui.model.exclusiveFilterClick(
            DownloadTypeFilter.entries.toSet(),
            DownloadTypeFilter.entries.filter(::isTypeEnabled).toSet(),
            type,
        )
        musicEnabled = DownloadTypeFilter.MUSIC in next
        videoEnabled = DownloadTypeFilter.VIDEO in next
        photoEnabled = DownloadTypeFilter.PHOTO in next
        prefs.edit()
            .putBoolean(DownloadTypeFilter.MUSIC.preferenceKey, musicEnabled)
            .putBoolean(DownloadTypeFilter.VIDEO.preferenceKey, videoEnabled)
            .putBoolean(DownloadTypeFilter.PHOTO.preferenceKey, photoEnabled)
            .apply()
    }

    val allEnabled = visibleSources.all(::isEnabled)
    val allTypesEnabled = DownloadTypeFilter.entries.all(::isTypeEnabled)
    val filteredItems = remember(items, instagramEnabled, youtubeEnabled, vkEnabled, rutubeEnabled,
        otherEnabled, musicEnabled, videoEnabled, photoEnabled, selectedCatalog, assignmentById, hiddenFolderIds) { items.filter { item ->
        // Do this before grouping: an active sibling must not reveal a hidden completed item.
        (assignmentById[item.id]?.folderId !in hiddenFolderIds ||
            DownloadCatalogSelection.includes(selectedCatalog, assignmentById[item.id], hiddenFolderIds)) &&
        isEnabled(sourceOf(item.providerId)) &&
            DownloadTypeFilter.entries.any { it.kind == item.kind && isTypeEnabled(it) }
    } }
    val groups = remember(filteredItems) { filteredItems.groupBy(VkDownloadGroup::key).values.toList() }
    val active = remember(groups) { groups.filter { group -> group.any { it.state == DownloadUiState.QUEUED || it.state == DownloadUiState.DOWNLOADING } } }
    val history = remember(groups, active, selectedCatalog, assignmentById, hiddenFolderIds) { (groups - active.toSet()).map { group ->
        group.filter { item ->
            DownloadCatalogSelection.includesHistoryItem(
                selectedCatalog, item.state, assignmentById[item.id], hiddenFolderIds)
        }
    }.filter { it.isNotEmpty() } }
    val searchedHistory = remember(history, searchText) { HistorySearch.filterGroups(history, searchText) }
    val selectableHistoryItems = remember(searchedHistory) {
        searchedHistory.flatten().filter { it.state == DownloadUiState.COMPLETED }
            .distinctBy { it.id }
    }
    val selectableIds = selectableHistoryItems.map { it.id }.toSet()
    LaunchedEffect(selectableIds) {
        selectedHistoryIds = selectedHistoryIds.intersect(selectableIds)
    }

    val thumbnailRows = remember(active, searchedHistory, expandedGroups, groupLimits, gridMode) {
        (active + if (gridMode) emptyList() else searchedHistory).flatMap { group ->
            val id = VkDownloadGroup.key(group.first())
            if (group.size == 1) listOf("file:${group.first().id}" to group.first())
            else listOf("group:$id" to group.first()) + if (id in expandedGroups) {
                group.take(groupLimits[id] ?: 24).map { "child:${it.id}" to it }
            } else emptyList()
        } + if (gridMode) downloadGridRows(searchedHistory.flatten()).flatMap { row ->
            row.map { "grid:${row.first().id}" to it }
        } else emptyList()
    }
    LaunchedEffect(thumbnailRows, listScrollState) {
        val indexByKey = thumbnailRows.mapIndexed { index, row -> row.first to index }.toMap()
        var previous = 0
        snapshotFlow { listScrollState.layoutInfo.visibleItemsInfo.map { it.key } }.collectLatest { keys ->
            val visible = keys.mapNotNull(indexByKey::get)
            val first = visible.minOrNull() ?: 0
            val last = visible.maxOrNull() ?: -1
            val candidates = ThumbnailPrefetchPolicy.indices(first, last, previous, thumbnailRows.size)
            previous = first
            candidates.distinct().forEach { index ->
                thumbnailRows.getOrNull(index)?.second?.let { row ->
                    row.savedUri?.let { prepareDownloadThumbnail(context, it, row.kind, row.previewUrl) }
                }
            }
        }
    }

    LazyColumn(
        state = listScrollState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
    ) {
      item(key = "header", contentType = "header") {
       Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Загрузки",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (onOpenSimpleArchive != null) IconButton(onClick = onOpenSimpleArchive, modifier = Modifier.size(40.dp)) {
                com.domenota.medialoader.ui.components.ArchiveActionIcon()
            }
            IconButton(onClick = onOpenPrivate, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Lock, contentDescription = "Личное")
            }
            IconButton(onClick = { folderTargetId = null; folderGroupTargets = emptyList(); folderSheetOpen = true },
                modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = "Папки загрузок",
                    tint = MaterialTheme.colorScheme.onSurface)
            }
            IconButton(
                onClick = {
                    searchVisible = !searchVisible
                    if (!searchVisible) searchText = ""
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    if (searchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                    contentDescription = if (searchVisible) "Закрыть поиск" else "Поиск по загрузкам",
                )
            }
        }
        if (searchVisible) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchText.isNotEmpty()) IconButton(onClick = { searchText = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Очистить поиск")
                    }
                },
            )
        }
        if (bulkState.jobId.isNotBlank() && bulkState.jobId != dismissedBulkJobId) {
            Spacer(Modifier.height(13.dp))
            BulkProgressCard(
                state = bulkState,
                downloads = bulkDownloads,
                onDetails = onBulkDetails,
                onStopAnalysis = onBulkStopAnalysis,
                onPause = onBulkPause,
                onResume = onBulkResume,
                onDismissFinished = ::dismissBulkSummary,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceChip("Все", null, allEnabled, onClick = ::enableAll)
            visibleSources.forEach { source ->
                SourceChip(source.label,
                    source.name.lowercase().takeIf { source != DownloadSourceFilter.OTHER },
                    !allEnabled && isEnabled(source), onClick = { selectSource(source) })
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceChip("Все файлы", null, allTypesEnabled, onClick = ::enableAllTypes)
            DownloadTypeFilter.entries.forEach { type ->
                val selected = !allTypesEnabled && isTypeEnabled(type)
                SourceChip(type.label, null, selected, onClick = { selectOnlyType(type) })
            }
        }
        Spacer(Modifier.height(20.dp))
        SectionTitle(title = "Активные")
        Spacer(Modifier.height(12.dp))
       }
      }
        if (active.isEmpty()) {
          item(key = "empty-active", contentType = "empty") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (items.isNotEmpty() && filteredItems.isEmpty()) {
                        "Нет задач по выбранным фильтрам"
                    } else {
                        "Сейчас ничего не скачивается"
                    },
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
          }
        } else {
            DownloadRows(active, onOpenDownload, onCancelDownload, onShareDownload, onHideDownload, onRetryDownload, onReanalyzeMissing, onRenameDownload, recognitionEnabled, onRecognizeDownload,
                expandedGroups = expandedGroups, groupLimits = groupLimits, onExpand = toggleGroup, onMore = showMore,
                onMoveToPrivate = onMoveToPrivate,
                onGroupFavorite = { group ->
                    val favorite = !group.all { assignmentById[it.id]?.isFavorite == true }
                    groupAction(group.map { it.id }) { onSetFavorite(it, favorite) }
                },
                onGroupFolder = { ids -> folderGroupTargets = ids; folderTargetId = ids.firstOrNull(); folderSheetOpen = true },
                onGroupMove = onMoveGroupToPrivate, onGroupDelete = { deleteGroupTargets = it }, groupActionsEnabled = !groupBusy,
                onAddCollection=onAddCollection,onPassport=onPassport,onSimpleArchive=onSimpleArchive,
                onArchivePublication=onArchivePublication)
        }

      item(key = "history-header", contentType = "header") {
       Column {
        Spacer(Modifier.height(28.dp))
        val catalogLabel = when (selectedCatalog) {
            CATALOG_ALL -> "История"
            CATALOG_FAVORITES -> "Избранное"
            CATALOG_UNFILED -> "Без папки"
            else -> folderNames[selectedCatalog.removePrefix("folder:")] ?: "История"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (selectionMode) {
                IconButton(onClick = { selectionMode = false; selectedHistoryIds = emptySet() }) {
                    Icon(Icons.Rounded.Close,"Отменить выбор")
                }
                Text("Выбрано: ${selectedHistoryIds.size}",Modifier.weight(1f),
                    style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(enabled=selectableIds.isNotEmpty(),onClick={
                    selectedHistoryIds=if(selectedHistoryIds==selectableIds)emptySet() else selectableIds
                }) {
                    Icon(Icons.Rounded.SelectAll,null,Modifier.size(18.dp))
                    Text(if(selectedHistoryIds==selectableIds&&selectableIds.isNotEmpty())"Снять всё" else "Выбрать всё")
                }
            } else {
                Text(catalogLabel,style=MaterialTheme.typography.titleMedium,
                    modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(
                    enabled = selectableHistoryItems.isNotEmpty(),
                    onClick = { selectionMode = true; selectedHistoryIds = emptySet() }
                ) { Text("Выбрать") }
                IconButton(onClick = {
                    gridMode = !gridMode
                    prefs.edit().putBoolean("downloads_grid", gridMode).apply()
                }) {
                    Icon(if (gridMode) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        contentDescription = if (gridMode) "Показать списком" else "Показать сеткой")
                }
                if (selectedCatalog != CATALOG_ALL) TextButton(onClick = {
                    selectedCatalog = CATALOG_ALL
                }) { Text("Все файлы") }
            }
        }
        if (selectionMode) {
            val confirmed=selectedHistoryIds.intersect(selectableIds)
            val ready=confirmed.isNotEmpty()&&!groupBusy
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                    BulkSelectionAction("Избранное","В избранное",Modifier.weight(1f),ready,{
                        groupAction(confirmed.toList()){id->onSetFavorite(id,true)}
                        selectionMode=false;selectedHistoryIds=emptySet()
                    }){Icon(Icons.Rounded.FavoriteBorder,null,Modifier.size(22.dp))}
                    BulkSelectionAction("В папку","Переместить выбранные в папку",Modifier.weight(1f),ready,{
                        folderGroupTargets=confirmed.toList()
                        folderTargetId=folderGroupTargets.firstOrNull();folderSheetOpen=true
                    }){Icon(Icons.Rounded.DriveFileMove,null,Modifier.size(22.dp))}
                    if(onAddCollection!=null)BulkSelectionAction("Коллекция","Добавить в коллекцию",Modifier.weight(1f),ready,
                        {onAddCollection(confirmed.toList())}){Icon(Icons.Rounded.CollectionsBookmark,null,Modifier.size(22.dp))}
                    else Spacer(Modifier.weight(1f))
                    if(onSimpleArchive!=null)BulkSelectionAction("В архив","В архив",Modifier.weight(1f),ready,
                        {onSimpleArchive(confirmed.toList())}){ArchiveActionIcon(null,tint=MaterialTheme.colorScheme.primary)}
                    else Spacer(Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                    BulkSelectionAction("Личное","Переместить в личное",Modifier.weight(1f),ready,{
                        onMoveGroupToPrivate(confirmed.toList());selectionMode=false;selectedHistoryIds=emptySet()
                    }){Icon(Icons.Rounded.Lock,null,Modifier.size(22.dp))}
                    BulkSelectionAction("Удалить","Удалить выбранное",Modifier.weight(1f),ready,
                        {deleteGroupTargets=confirmed.toList()},danger=true){Icon(Icons.Rounded.Delete,null,Modifier.size(22.dp))}
                    repeat(2){Spacer(Modifier.weight(1f))}
                }
            }
        }
        Spacer(Modifier.height(12.dp))
       }
      }
        if (searchedHistory.isEmpty()) {
          item(key = "empty-history", contentType = "empty") {
            EmptyStateCard(
                icon = if (searchText.isNotBlank()) Icons.Rounded.Search else Icons.Rounded.Download,
                title = when {
                    searchText.isNotBlank() -> "Ничего не найдено"
                    items.isNotEmpty() && filteredItems.isEmpty() -> "Нет файлов по выбранным фильтрам"
                    selectedCatalog != CATALOG_ALL -> "Здесь пока нет файлов"
                    else -> "История пока пустая"
                },
                text = when {
                    searchText.isNotBlank() -> "Измени запрос или фильтры"
                    items.isNotEmpty() && filteredItems.isEmpty() -> "Измени источник или тип файлов"
                    selectedCatalog != CATALOG_ALL -> "Добавьте файлы через меню загрузки"
                    else -> "Скачанные фото, видео и аудио будут собраны здесь"
                },
            )
          }
        } else {
            if (selectionMode) {
                val selectionRows = if (gridMode) selectableHistoryItems.chunked(4)
                    else selectableHistoryItems.map { listOf(it) }
                items(selectionRows, key = { "select:${it.first().id}" }, contentType = { if (gridMode) "selection-grid" else "selected-file" }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { file ->
                            HistorySelectionCard(file, file.id in selectedHistoryIds,
                                onToggle = { selectedHistoryIds = if (file.id in selectedHistoryIds) selectedHistoryIds - file.id else selectedHistoryIds + file.id },
                                onPreview = {
                                    if (onOpenFromFolder != null) onOpenFromFolder(file.id,selectableHistoryItems.map { it.id },selectedCatalog.takeIf { it.startsWith("folder:") }?.removePrefix("folder:"))
                                    else if (onOpenGrid != null) onOpenGrid(file.id,selectableHistoryItems.map { it.id })
                                    else onOpenDownload(file.id)
                                }, grid = gridMode, modifier = Modifier.weight(1f))
                        }
                        if (gridMode) repeat(4-row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            } else DownloadRows(searchedHistory, { id ->
                if (onOpenFromFolder != null) onOpenFromFolder(id,searchedHistory.flatten().map { it.id },selectedCatalog.takeIf { it.startsWith("folder:") }?.removePrefix("folder:"))
                else if (onOpenGrid != null) onOpenGrid(id, searchedHistory.flatten().map { it.id })
                else onOpenDownload(id)
            }, onCancelDownload, { id ->
                if(onShareFromFolder!=null) onShareFromFolder(id,selectedCatalog.takeIf { it.startsWith("folder:") }?.removePrefix("folder:"))
                else onShareDownload(id)
            }, onHideDownload, onRetryDownload, onReanalyzeMissing, onRenameDownload, recognitionEnabled, onRecognizeDownload,
                assignmentById, folderNames,
                onFavorite = { id -> scope.launch {
                    runCatching { onToggleFavorite(id) }.onFailure {
                        AppNotice.post(context, it.message ?: "Не удалось изменить избранное")
                    }
                } },
                onChooseFolder = { id -> folderTargetId = id; folderGroupTargets = emptyList(); folderSheetOpen = true },
                expandedGroups = expandedGroups, groupLimits = groupLimits, onExpand = toggleGroup, onMore = showMore,
                onMoveToPrivate = onMoveToPrivate, grid = gridMode,
                onSwipeFavorite = { ids ->
                    // Single-item toggles read the actual favorite in the database transaction.
                    // Group headers follow the menu: mixed -> all favorites, all -> none.
                    if (ids.size == 1) scope.launch {
                        runCatching { onToggleFavorite(ids.single()) }.onFailure {
                            AppNotice.post(context, "Не удалось изменить избранное")
                        }
                    } else {
                        val favorite = historySwipeFavoriteTarget(ids) { assignmentById[it]?.isFavorite == true }
                        groupAction(ids) { id -> onSetFavorite(id, favorite) }
                    }
                },
                onGroupFavorite = { group ->
                    val favorite = !group.all { assignmentById[it.id]?.isFavorite == true }
                    groupAction(group.map { it.id }) { onSetFavorite(it, favorite) }
                },
                onGroupFolder = { ids -> folderGroupTargets = ids; folderTargetId = ids.firstOrNull(); folderSheetOpen = true },
                onGroupMove = onMoveGroupToPrivate, onGroupDelete = { deleteGroupTargets = it }, groupActionsEnabled = !groupBusy,
                onAddCollection=onAddCollection,onPassport=onPassport,onSimpleArchive=onSimpleArchive,
                onArchivePublication=onArchivePublication)
        }
    }
}

private fun LazyListScope.DownloadRows(
    items: List<List<DownloadUiItem>>,
    onOpenDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onShareDownload: (String) -> Unit,
    onHideDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onReanalyzeMissing: (String) -> Unit,
    onRenameDownload: (String, String) -> Unit,
    recognitionEnabled: Boolean,
    onRecognizeDownload: (String) -> Unit,
    assignments: Map<String, CatalogAssignmentEntity> = emptyMap(),
    folderNames: Map<String, String> = emptyMap(),
    onFavorite: ((String) -> Unit)? = null,
    onChooseFolder: ((String) -> Unit)? = null,
    expandedGroups: Set<String>,
    groupLimits: Map<String, Int>,
    onExpand: (String) -> Unit,
    onMore: (String) -> Unit,
    onMoveToPrivate: (String) -> Unit,
    grid: Boolean = false,
    onSwipeFavorite: ((List<String>) -> Unit)? = null,
    onGroupFavorite: (List<DownloadUiItem>) -> Unit,
    onGroupFolder: (List<String>) -> Unit,
    onGroupMove: (List<String>) -> Unit,
    onGroupDelete: (List<String>) -> Unit,
    groupActionsEnabled: Boolean,
    onAddCollection: ((List<String>)->Unit)? = null,
    onPassport: ((String)->Unit)? = null,
    onSimpleArchive: ((List<String>)->Unit)? = null,
    onArchivePublication: ((String, String, List<String>) -> Unit)? = null,
) {
    if (grid) {
        val rows = downloadGridRows(items.flatten())
        items(rows, key = { "grid:${it.first().id}" }, contentType = { "grid" }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { entry ->
                    key(entry.id) { DownloadItemRow(entry, onOpenDownload, onCancelDownload, onShareDownload,
                        onHideDownload, onRetryDownload, onReanalyzeMissing, onRenameDownload,
                        recognitionEnabled, onRecognizeDownload, assignments, folderNames,
                        onFavorite, onChooseFolder, onMoveToPrivate, compact = true, modifier = Modifier.weight(1f),onAddCollection=onAddCollection,onPassport=onPassport,onSimpleArchive=onSimpleArchive) }
                }
                if (row.none { it.state == DownloadUiState.FAILED }) repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(4.dp))
        }
        return
    }
    items.forEach { group ->
        val groupKey = VkDownloadGroup.key(group.first())
        if (group.size > 1) {
          val expanded = groupKey in expandedGroups
          val visibleCount = groupLimits[groupKey] ?: 24
          item(key = "group:$groupKey", contentType = "group") {
            val groupIds = remember(group) { group.map { it.id } }
            HistorySwipeRow(
                enabled = groupActionsEnabled && onSwipeFavorite != null &&
                    group.all { it.state == DownloadUiState.COMPLETED &&
                        it.fileStatus != SavedFileStatus.MISSING &&
                        it.fileStatus != SavedFileStatus.INACCESSIBLE },
                favorite = groupIds.all { assignments[it]?.isFavorite == true },
                onFavorite = { onSwipeFavorite?.invoke(groupIds) },
                onPrivate = { onGroupMove(groupIds) },
            ) {
                DownloadGroupCard(group, expanded, { onExpand(groupKey) }, onOpenDownload,
                    allFavorite = group.all { assignments[it.id]?.isFavorite == true },
                    onFavorite = { onGroupFavorite(group) },
                    onChooseFolder = { onGroupFolder(groupIds) },
                    onMoveToPrivate = { onGroupMove(groupIds) },
                    onDelete = { onGroupDelete(groupIds) },
                    actionsEnabled = groupActionsEnabled,
                    onArchive = onArchivePublication?.takeIf { group.all { item ->
                        item.state == DownloadUiState.COMPLETED && item.fileStatus != SavedFileStatus.MISSING &&
                            item.fileStatus != SavedFileStatus.INACCESSIBLE
                    } }?.let { archive -> { archive(groupKey, if (VkDownloadGroup.isCommunity(group.first())) "VK" else "Публикация", groupIds) } })
            }
            Spacer(Modifier.height(8.dp))
          }
            if (expanded) {
                items(group.take(visibleCount), key = { "child:${it.id}" }, contentType = { "file" }) { item ->
                    HistorySwipeRow(
                        enabled = groupActionsEnabled && onSwipeFavorite != null && item.state == DownloadUiState.COMPLETED &&
                            item.fileStatus != SavedFileStatus.MISSING &&
                            item.fileStatus != SavedFileStatus.INACCESSIBLE,
                        favorite = assignments[item.id]?.isFavorite == true,
                        onFavorite = { onSwipeFavorite?.invoke(listOf(item.id)) },
                        onPrivate = { onMoveToPrivate(item.id) },
                    ) {
                        DownloadItemRow(item, onOpenDownload, onCancelDownload, onShareDownload,
                            onHideDownload, onRetryDownload, onReanalyzeMissing, onRenameDownload,
                            recognitionEnabled, onRecognizeDownload, assignments, folderNames,
                            onFavorite, onChooseFolder, onMoveToPrivate,onAddCollection=onAddCollection,onPassport=onPassport,onSimpleArchive=onSimpleArchive)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (visibleCount < group.size) item(key = "more:$groupKey", contentType = "more") {
                    TextButton(onClick = { onMore(groupKey) }) { Text("Показать ещё ${minOf(24, group.size - visibleCount)}") }
                }
            }
        } else {
          item(key = "file:${group.single().id}", contentType = "file") {
            val file = group.single()
            HistorySwipeRow(
                enabled = groupActionsEnabled && onSwipeFavorite != null && file.state == DownloadUiState.COMPLETED &&
                    file.fileStatus != SavedFileStatus.MISSING &&
                    file.fileStatus != SavedFileStatus.INACCESSIBLE,
                favorite = assignments[file.id]?.isFavorite == true,
                onFavorite = { onSwipeFavorite?.invoke(listOf(file.id)) },
                onPrivate = { onMoveToPrivate(file.id) },
            ) {
                DownloadItemRow(file, onOpenDownload, onCancelDownload, onShareDownload,
                    onHideDownload, onRetryDownload, onReanalyzeMissing, onRenameDownload,
                    recognitionEnabled, onRecognizeDownload, assignments, folderNames,
                    onFavorite, onChooseFolder, onMoveToPrivate,onAddCollection=onAddCollection,onPassport=onPassport,onSimpleArchive=onSimpleArchive)
            }
            Spacer(Modifier.height(10.dp))
          }
        }
    }
}

@Composable
private fun DownloadItemRow(
    item: DownloadUiItem,
    onOpenDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onShareDownload: (String) -> Unit,
    onHideDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onReanalyzeMissing: (String) -> Unit,
    onRenameDownload: (String, String) -> Unit,
    recognitionEnabled: Boolean,
    onRecognizeDownload: (String) -> Unit,
    assignments: Map<String, CatalogAssignmentEntity>,
    folderNames: Map<String, String>,
    onFavorite: ((String) -> Unit)?,
    onChooseFolder: ((String) -> Unit)?,
    onMoveToPrivate: (String) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    onAddCollection: ((List<String>)->Unit)? = null,
    onPassport: ((String)->Unit)? = null,
    onSimpleArchive: ((List<String>)->Unit)? = null,
) {
    DownloadRow(
        item = item,
        compact = compact,
        modifier = modifier,
        onOpen = { onOpenDownload(item.id) },
        onCancel = { onCancelDownload(item.id) },
        onShare = { onShareDownload(item.id) },
        onHide = { onHideDownload(item.id) },
        onRetry = { onRetryDownload(item.id) },
        onReanalyzeMissing = { onReanalyzeMissing(item.id) },
        onRename = { onRenameDownload(item.id, it) },
        recognitionEnabled = recognitionEnabled,
        onRecognize = { onRecognizeDownload(item.id) },
        favorite = assignments[item.id]?.isFavorite == true,
        folderLabel = assignments[item.id]?.folderId?.let(folderNames::get),
        onToggleFavorite = onFavorite?.let { action -> { action(item.id) } },
        onChooseFolder = onChooseFolder?.let { action -> { action(item.id) } },
        onMoveToPrivate = { onMoveToPrivate(item.id) },
        onAddCollection=onAddCollection?.let{action->{action(listOf(item.id))}},
        onSimpleArchive=onSimpleArchive?.let{action->{action(listOf(item.id))}},
        onPassport=onPassport?.let{action->{action(item.id)}},
    )
}

@Composable
private fun SourceChip(label: String, source: String?, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    Row(Modifier.background(color, shape)
        .border(1.dp, if (active) Color.Transparent else MaterialTheme.colorScheme.outline, shape)
        .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (source != null) SourceIcon(source, 22.dp)
        Text(label, color = if (active) MaterialTheme.colorScheme.onPrimary else
            MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun HistorySelectionCard(file: DownloadUiItem, checked: Boolean, onToggle: () -> Unit,
    onPreview: () -> Unit, grid: Boolean, modifier: Modifier = Modifier) {
    val shownName = displayFileName(file.title, file.kind)
    val accent=if(com.domenota.medialoader.ui.theme.isDarkPalette)com.domenota.medialoader.ui.theme.AppGold else com.domenota.medialoader.ui.theme.LightAppAccent
    val marker: @Composable () -> Unit = {
        Box(Modifier.size(40.dp).semantics { contentDescription = "Выбрать $shownName" }
            .toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() }),
            contentAlignment=if(grid)Alignment.TopStart else Alignment.Center) {
            Box(Modifier.then(if(grid)Modifier.padding(4.dp) else Modifier).size(22.dp)
                .background(if(checked)accent else Color.Black.copy(alpha=.48f),CircleShape)
                .border(1.5.dp,if(checked)accent else Color.White,CircleShape),contentAlignment=Alignment.Center) {
                if(checked)Icon(Icons.Rounded.Check,null,Modifier.size(16.dp),
                    tint=if(com.domenota.medialoader.ui.theme.isDarkPalette)Color.Black else Color.White)
            }
        }
    }
    if (grid) Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp))
        .semantics { contentDescription = shownName }.clickable(onClick=onPreview)) {
        DownloadThumbnail(file.savedUri,file.previewUrl,file.kind,Modifier.fillMaxSize())
        if(checked)Box(Modifier.matchParentSize().border(2.dp,accent,RoundedCornerShape(10.dp)))
        Box(Modifier.align(Alignment.TopStart)) { marker() }
    } else Row(modifier.background(MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(15.dp))
        .padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        marker()
        Row(Modifier.weight(1f).semantics { contentDescription=shownName }.clickable(onClick=onPreview),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            DownloadThumbnail(file.savedUri,file.previewUrl,file.kind,Modifier.size(52.dp))
            Column(Modifier.weight(1f)) {
                Text(shownName,maxLines=2,style=MaterialTheme.typography.bodyMedium,overflow=TextOverflow.Ellipsis)
                Text(file.subtitle,maxLines=1,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Failed rows occupy the full width so the complete message is readable in grid and list. */
internal fun downloadGridRows(items: List<DownloadUiItem>): List<List<DownloadUiItem>> = buildList {
    val pending = mutableListOf<DownloadUiItem>()
    fun flush() { if (pending.isNotEmpty()) { add(pending.toList()); pending.clear() } }
    items.forEach { item ->
        if (item.state == DownloadUiState.FAILED) { flush(); add(listOf(item)) }
        else { pending.add(item); if (pending.size == 4) flush() }
    }
    flush()
}
