package com.domenota.medialoader.data

import com.domenota.medialoader.core.model.RussianQuantity

import com.domenota.medialoader.data.search.MusicOrigins
import com.domenota.medialoader.data.search.MusicOriginProvider
import kotlinx.coroutines.ensureActive

import com.domenota.medialoader.core.provider.PreviewPlayback
import com.domenota.medialoader.core.provider.PreviewTrack
import com.domenota.medialoader.core.provider.PreviewStreams
import com.domenota.medialoader.core.provider.PreviewStreamExtractor

import com.domenota.medialoader.data.privatevault.PrivateAccessManager
import com.domenota.medialoader.data.privatevault.PrivateFileStore
import com.domenota.medialoader.data.privatevault.PrivateMediaOperations
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.database.HistoryDatabase
import com.domenota.medialoader.core.model.MediaItem
import com.domenota.medialoader.core.recognition.MusicRecognitionResult
import com.domenota.medialoader.core.recognition.MusicLookupPolicy
import com.domenota.medialoader.core.recognition.PreviewMusicOutcome
import com.domenota.medialoader.core.recognition.PreviewMusicStatus
import com.domenota.medialoader.core.provider.InstagramLinkParser
import com.domenota.medialoader.data.recognition.RecognitionAudio
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.recognition.MusicRecognitionMode
import com.domenota.medialoader.core.provider.DefaultMediaResolver
import com.domenota.medialoader.core.provider.InstagramProvider
import com.domenota.medialoader.core.provider.MediaResolver
import com.domenota.medialoader.core.provider.ProviderException
import com.domenota.medialoader.core.provider.RutubeProvider
import com.domenota.medialoader.core.provider.VkProvider
import com.domenota.medialoader.core.provider.YouTubeProvider
import com.domenota.medialoader.data.download.AudioDownloadEngine
import com.domenota.medialoader.data.bulk.BulkCoordinator
import com.domenota.medialoader.data.bulk.BulkIdentity
import com.domenota.medialoader.data.download.AudioExtractor
import com.domenota.medialoader.data.download.DownloadQueue
import com.domenota.medialoader.data.download.DownloadNotifier
import com.domenota.medialoader.data.download.RoutingDownloadEngine
import com.domenota.medialoader.data.download.RutubeDownloadEngine
import com.domenota.medialoader.data.download.HttpDownloadEngine
import com.domenota.medialoader.data.download.HitMozDownloadEngine
import com.domenota.medialoader.data.download.HitMozDownloadUrls
import com.domenota.medialoader.data.download.MuzmoDownloadUrls
import com.domenota.medialoader.data.download.MuzmoDownloadEngine
import com.domenota.medialoader.data.search.HitMozSearchClient
import com.domenota.medialoader.data.search.FullSongSource
import com.domenota.medialoader.data.search.MusicSourcePolicy
import com.domenota.medialoader.data.search.MusicArtworkLookup
import java.util.UUID
import com.domenota.medialoader.data.download.mediaHeaders
import com.domenota.medialoader.data.download.ActiveDownloadService
import com.domenota.medialoader.data.download.VkDownloadEngine
import com.domenota.medialoader.data.download.YouTubeDownloadEngine
import com.domenota.medialoader.data.catalog.DownloadCatalogRepository
import com.domenota.medialoader.data.recognition.InstagramMusicRecognizer
import com.domenota.medialoader.data.recognition.Mp3MetadataWriter
import com.domenota.medialoader.data.recognition.AudioFormatProbe
import com.domenota.medialoader.data.recognition.AudioFileFormat
import com.domenota.medialoader.data.recognition.AudioMetadataCopyWriter
import com.domenota.medialoader.data.recognition.MusicPostProcessor
import com.domenota.medialoader.data.recognition.MusicRecognitionSettings
import com.domenota.medialoader.data.recognition.MicrophoneCapture
import com.domenota.medialoader.data.recognition.ShazamRecognitionProvider
import com.domenota.medialoader.data.recognition.RecognitionAudioPreprocessor
import com.domenota.medialoader.data.recognition.TrackRecognitionRetry
import com.domenota.medialoader.data.recognition.TrackRetryState
import com.domenota.medialoader.data.recognition.rejectedRecognition
import com.domenota.medialoader.data.recognition.TrackRecognitionVersion
import com.domenota.medialoader.data.recognition.TrackRecognitionMatch
import com.domenota.medialoader.data.recognition.TrackRecognitionOutcome
import com.domenota.medialoader.data.recognition.TrackRecognitionProgress
import com.domenota.medialoader.data.recognition.TrackRecognitionCache
import com.domenota.medialoader.data.recognition.RecognitionWindowPlanner
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.data.library.MusicDuplicateScanner
import com.domenota.medialoader.data.playback.ListeningHistoryPolicy
import com.domenota.medialoader.data.playback.ListeningHistoryStore
import com.domenota.medialoader.data.rutube.RutubeYtDlpRuntime
import com.domenota.medialoader.data.vk.VkYtDlpRuntime
import com.domenota.medialoader.data.youtube.YoutubeDlAndroid
import com.domenota.medialoader.core.storage.StorageNaming
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.storage.SavedFilePresence
import com.domenota.medialoader.data.storage.SavedFileStatus
import com.domenota.medialoader.data.storage.StorageManager
import com.domenota.medialoader.data.storage.LegacyMediaMigration
import com.domenota.medialoader.data.storage.StorageMigrationProgress
import com.domenota.medialoader.data.storage.StorageSettings
import com.domenota.medialoader.ui.components.loadAudioWaveform
import com.domenota.medialoader.data.playback.BackgroundMediaWork
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.domenota.medialoader.data.preview.RemoteImageLoader
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The single top-level coordinator. It owns no logic of its own: it wires MediaResolver,
 * DownloadQueue (with its DownloadEngine), StorageManager, HistoryRepository and SessionStore.
 * One instance per process, so the queue keeps running when the screen is recreated.
 */
class MediaRepository private constructor(context: Context) {
    private val appContext = context.applicationContext
    init { MusicOrigins.initialize(appContext) }

    val privateAccess = PrivateAccessManager.get(appContext)
    private val privateFiles = PrivateFileStore(appContext)
    val sessions = SessionStore(appContext)
    private val storage = StorageManager(appContext, StorageSettings(appContext))
    private val youtubeDl = YoutubeDlAndroid(appContext)
    private val vkDl = VkYtDlpRuntime(appContext)
    private val rutubeDl = RutubeYtDlpRuntime(appContext)
    private val youtubePreviewStreams = PreviewStreamExtractor(youtubeDl)
    private val vkPreviewStreams = PreviewStreamExtractor(vkDl)
    private val rutubePreviewStreams = PreviewStreamExtractor(rutubeDl)
    private val historyDb =
        Room.databaseBuilder(appContext, HistoryDatabase::class.java, "media-loader.db")
            .addMigrations(object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN sourceUrl TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
                }
            }, object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN previewUrl TEXT")
                }
            }, object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN groupId TEXT")
                }
            }, object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN formatSelector TEXT")
                }
            }, object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN sourceAudioArtist TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN sourceAudioTitle TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN sourceAudioArtworkUrl TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognizedArtist TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognizedTitle TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognizedAlbum TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognitionTrackId TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognitionSource TEXT")
                    db.execSQL("ALTER TABLE downloads ADD COLUMN recognitionArtworkUrl TEXT")
                }
            }, object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN sourcePageUrl TEXT")
                    // Older YouTube/VK/RUTUBE rows already stored their canonical page URL in sourceUrl.
                    // Instagram sourceUrl is a CDN media URL, so it must not be guessed/backfilled.
                    db.execSQL(
                        "UPDATE downloads SET sourcePageUrl = sourceUrl " +
                            "WHERE providerId IN ('youtube', 'vk', 'rutube') AND sourceUrl IS NOT NULL",
                    )
                }
            }, object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN bulkMediaKey TEXT")
                }
            }, object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN derivedFromId TEXT")
                }
            }, object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE downloads ADD COLUMN durationMs INTEGER")
                }
            }, object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `catalog_folders` (" +
                        "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameKey` TEXT NOT NULL, " +
                        "`createdAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_catalog_folders_nameKey` " +
                        "ON `catalog_folders` (`nameKey`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `catalog_assignments` (" +
                        "`downloadId` TEXT NOT NULL, `folderId` TEXT, `isFavorite` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`downloadId`), " +
                        "FOREIGN KEY(`folderId`) REFERENCES `catalog_folders`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE SET NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_catalog_assignments_folderId` " +
                        "ON `catalog_assignments` (`folderId`)")
                }
            }, com.domenota.medialoader.core.database.PRIVATE_HISTORY_MIGRATION,
                com.domenota.medialoader.core.database.MEDIA_ORGANIZATION_MIGRATION,
                com.domenota.medialoader.core.database.COLLECTION_ORDER_MIGRATION,
                com.domenota.medialoader.core.database.COLLECTION_METADATA_MIGRATION).build()
    private val history = HistoryRepository(historyDb.downloadDao(), historyDb.catalogDao(),historyDb)
    internal val organization = com.domenota.medialoader.data.library.MediaOrganizationRepository(historyDb)
    private val catalog = DownloadCatalogRepository(historyDb)
    init {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.markFolderVisibilityPending(
            com.domenota.medialoader.data.catalog.visibility.FolderVisibilityManager.hasPendingJournal(appContext))
    }
    internal val nomediaFolders by lazy {
        com.domenota.medialoader.data.catalog.visibility.NomediaFolderRepository(appContext)
    }
    // Stage 3 backend only; Stage 4 integrates the approved Archive UI and
    // its fail-closed media-index privacy projection. No automatic file moves.
    internal val selectiveArchive by lazy {
        com.domenota.medialoader.data.catalog.visibility.SelectiveArchiveRepository(appContext,historyDb)
    }
    internal val folderVisibility by lazy { com.domenota.medialoader.data.catalog.visibility.FolderVisibilityManager(appContext,historyDb) }
    internal val folderVisibilityWork by lazy {
        com.domenota.medialoader.data.catalog.visibility.FolderVisibilityWorkCoordinator(appContext,this)
    }
    @androidx.annotation.RequiresApi(30)
    internal suspend fun setFolderVisibility(folderId: String, hidden: Boolean,
        approve: suspend (android.app.PendingIntent) -> Boolean,
        previewToken: String? = null) = musicPostProcessGate.withPermit {
        folderVisibility.setHidden(folderId,hidden,approve,previewToken)
    }
    @androidx.annotation.RequiresApi(30)
    internal suspend fun resumeFolderVisibility(approve: suspend (android.app.PendingIntent) -> Boolean) = musicPostProcessGate.withPermit {
        folderVisibility.resume(approve)
    }

    @androidx.annotation.RequiresApi(30)
    internal suspend fun changeFolderMembership(ref: com.domenota.medialoader.data.library.LibraryMediaRef,
        target: String?, approve: suspend (android.app.PendingIntent) -> Boolean): Boolean = musicPostProcessGate.withPermit {
        folderVisibility.changeMember(ref,target,approve)
    }

    private val gapiKeys = com.domenota.medialoader.data.gapi.GapiKeyStore(appContext)
    private val gapiRequests = com.domenota.medialoader.data.gapi.GapiRequestCoordinator()
    private val gapiYouTube = com.domenota.medialoader.data.gapi.GapiYouTubeReserve(gapiKeys, gapiRequests, ::networkAvailable)
    private fun networkAvailable(): Boolean {
        val manager = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager
        return manager == null || manager.activeNetwork?.let { network ->
            manager.getNetworkCapabilities(network)?.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } == true
    }
    private val nativeInstagram = InstagramProvider(cookies={sessions.cookies()},
        onSessionMediaResolved=sessions::markWorkingMediaSession)
    private val resolver: MediaResolver = DefaultMediaResolver(
        listOf(
            com.domenota.medialoader.data.gapi.GapiInstagramProvider(
                legacy = nativeInstagram,
                keys = gapiKeys,
                coordinator = gapiRequests,
                networkAvailable = ::networkAvailable,
            ),
            YouTubeProvider(youtubePreviewStreams),
            com.domenota.medialoader.data.gapi.GapiVkProvider(
                legacy = VkProvider(vkPreviewStreams), keys = gapiKeys,
                coordinator = gapiRequests, networkAvailable = ::networkAvailable,
            ),
            RutubeProvider(rutubePreviewStreams),
        ),
    )
    private val notifier = DownloadNotifier(appContext)
    private val recognitionSettings = MusicRecognitionSettings(appContext)
    private val instagramMusicRecognizer = InstagramMusicRecognizer()
    private val liveMusicRecognizer = ShazamRecognitionProvider()
    private val previewAudioExtractor = AudioExtractor(appContext, storage, sessions::cookies)
    private val vkPreviewAudioExtractor = AudioExtractor(appContext, storage,
        mediaUrlAllowed = com.domenota.medialoader.core.provider.VkDirectMedia::isSafeUrl,
        referer = com.domenota.medialoader.core.provider.VkDirectMedia.REFERER)
    private val recognitionAudioPreprocessor = RecognitionAudioPreprocessor(appContext)
    private val sourceCoverGate = Semaphore(2)
    private val sourceProfiles = com.domenota.medialoader.data.download.SourceDownloadProfiles(appContext)
    private val recognitionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val waveformGate = Semaphore(1)
    private val musicPostProcessGate = Semaphore(1)
    private val privateMoveBatch = com.domenota.medialoader.data.privatevault.PrivateMoveBatch()
    internal val privateMoveBatchActive = privateMoveBatch.active
    internal suspend fun withPrivateMoveBatch(action: suspend () -> Unit) = privateMoveBatch.run(action)
    internal suspend fun committedPrivateIds(): Set<String> = history.observePrivate().first().mapTo(hashSetOf()) { it.id }
    private val recognitionRetries = ConcurrentHashMap<String, Int>()
    private val _recognitionActive = MutableStateFlow(0)
    val recognitionActive: StateFlow<Int> = _recognitionActive.asStateFlow()
    private val musicPostProcessor = MusicPostProcessor(
        storage = storage,
        history = history,
        settings = recognitionSettings,
        recognizer = instagramMusicRecognizer,
        preprocessor = recognitionAudioPreprocessor,
        metadataWriter = Mp3MetadataWriter(appContext),
    )
    private val downloadNetwork = com.domenota.medialoader.data.download.DownloadNetworkPreferences(appContext)
    private val queue = DownloadQueue(
        history = history,
        engine = RoutingDownloadEngine(
            media = HttpDownloadEngine(appContext, storage, sessions::cookies),
            audio = AudioDownloadEngine(AudioExtractor(appContext, storage, sessions::cookies)),
            youtube = YouTubeDownloadEngine(appContext, storage, youtubeDl, gapiYouTube),
            vk = VkDownloadEngine(appContext, storage, vkDl),
            rutube = RutubeDownloadEngine(appContext, storage, rutubeDl),
            hitmoz = HitMozDownloadEngine(appContext, storage),
            muzmo = MuzmoDownloadEngine(appContext, storage),
        ),
        existingNames = storage::existingNames,
        destinationFor = { item -> sourceProfiles.folderPath(item.providerId, storage.usesSelectedFolder) },
        networkWait = downloadNetwork::waitFor,
        networkUpdates = downloadNetwork.changes(),
        restoreWaitingAllowed = resolver::canDownload,
        onDeferredRestored = { ActiveDownloadService.start(appContext) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        onBatchChanged = { id, items -> notifier.update(id, items) },
        onCompleted = { task, result ->
            if (task.item.type == MediaType.AUDIO) {
                recognitionScope.launch {
                    // Completion metadata is required by MusicLibraryTrackRow. Do not
                    // couple it to optional recognition mode or UI scroll/recomposition.
                    runCatching { persistDuration(task.id, result.savedUri) }
                    waveformGate.withPermit {
                        BackgroundMediaWork.awaitIdle()
                        loadAudioWaveform(appContext, Uri.parse(result.savedUri))
                    }
                }
            }
            if (task.item.providerId == "muzmo") {
                recognitionScope.launch { resolveMuzmoArtwork(task.id) }
            }
            if (task.item.type == MediaType.VIDEO) {
                recognitionScope.launch {
                    persistDuration(task.id, result.savedUri)
                }
            }
            if (task.item.type == MediaType.AUDIO &&
                recognitionSettings.mode == MusicRecognitionMode.AUTO
            ) {
                beginRecognition()
                recognitionScope.launch {
                    try {
                        musicPostProcessGate.withPermit {
                            if (history.byId(task.id)?.isPrivate != true) musicPostProcessor.processDownloaded(task.id, task.item)
                        }
                    } finally {
                        endRecognition()
                    }
                }
            }
        },
    )

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
            BackgroundMediaWork.awaitIdle()
            // Older builds saved CDN IDs. Rename only owned completed photos whose real file can
            // be renamed and verified, then update the matching history row.
            val rows = history.all()
            val used = rows.map { it.originalName }.toMutableSet()
            rows.filter { !it.isPrivate && it.state == DownloadState.COMPLETED && it.mediaType == MediaType.PHOTO &&
                StorageNaming.meaningfulStem(it.originalName.substringBeforeLast('.')) == null }
                .groupBy { it.groupId ?: it.id }
                .values.forEach { group ->
                    group.sortedWith(compareBy({ it.createdAtEpochMillis }, { it.originalName }))
                        .forEachIndexed { index, entry ->
                            val uri = entry.savedUri ?: return@forEachIndexed
                            val preferred = StorageNaming.mediaFileName(null,
                                if (group.size > 1) index + 1 else null, "jpg")
                            val newName = StorageNaming.availableName(preferred, used)
                            musicPostProcessGate.withPermit {
                                val latest = history.byId(entry.id)
                                if (latest != null && !latest.isPrivate && latest.savedUri == uri &&
                                    storage.renameOwnedDownload(uri, newName)) {
                                    history.save(latest.copy(originalName = newName))
                                    used.add(newName)
                                }
                            }
                        }
                }

            // Backfill both older downloaded audio and video whose history lacks duration.
            // MediaStore already provides durations for phone-library entries, but ML's
            // own completed downloads can have NULL. Probe strictly on IO, not in Compose.
            rows.filter(MusicDurationBackfillPolicy::eligible).chunked(32).forEach { batch ->
                val candidates = mutableListOf<Triple<String, String, Long>>()
                batch.forEach { entry ->
                    BackgroundMediaWork.awaitIdle()
                    val source = entry.savedUri ?: return@forEach
                    val duration = mediaDurationMs(source)
                    if (duration != null) candidates += Triple(entry.id, source, duration)
                }
                if (candidates.isNotEmpty()) {
                    runCatching { history.fillMissingDurationsWhenCurrent(candidates) }
                }
            }

            // Prepare every retained audio track once. The player can then paint its waveform
            // immediately, including the first time a previously downloaded track is opened.
            rows.filter {
                !it.isPrivate && it.state == DownloadState.COMPLETED &&
                    it.mediaType == MediaType.AUDIO &&
                    !it.savedUri.isNullOrBlank()
            }.forEach { entry ->
                waveformGate.withPermit {
                    BackgroundMediaWork.awaitIdle()
                    loadAudioWaveform(appContext, Uri.parse(requireNotNull(entry.savedUri)))
                }
            }
            } catch (_: Exception) {
                // An inaccessible old file must not prevent normal downloads from starting.
            }
        }
    }

    suspend fun wasInstagramDownloaded(url:String):Boolean {
        val key=com.domenota.medialoader.core.provider.PublicationIdentity.key(url)?:return false
        return history.all().any { row ->
            !row.isPrivate && !row.hidden && row.state==DownloadState.COMPLETED &&
                listOfNotNull(row.sourcePageUrl,row.sourceUrl).any{
                    com.domenota.medialoader.core.provider.PublicationIdentity.key(it)==key
                }
        }
    }
    val downloads: Flow<List<DownloadEntity>> = history.observeAll()
    // Buffer identities survive successful public deletion for the lifetime of this process.
    // Restrict them to rows still private so a later public restore is playable normally.
    private val movedPublicAliases = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val movingPublicAliases = ConcurrentHashMap<String, Set<String>>()
    val privateMediaIds: Flow<Set<String>> = combine(history.observePrivate(), movedPublicAliases) { rows, captured ->
        buildSet {
            rows.forEach { row ->
                add(row.id)
                addAll(captured[row.id].orEmpty())
                // Pending source cleanup is durable in Room and must also protect a restarted session.
                row.privateSourceUri?.let { addAll(PublicMediaIdentity.capture(appContext, it)) }
            }
        }
    }
    val privateDownloads: Flow<List<DownloadEntity>> = combine(history.observePrivate(), privateAccess.state) { rows, access ->
        if (access.unlocked) rows else emptyList()
    }
    private val privateOperations by lazy { PrivateMediaOperations(
        privateAccess::requireUnlocked, history::byId, { row ->
            history.save(row)
            if (row.isPrivate) movingPublicAliases[row.id]?.let { aliases ->
                movedPublicAliases.update { existing -> existing + (row.id to (existing[row.id].orEmpty() + aliases)) }
            }
        }, history::deletePrivate,
        privateFiles::importUri, privateFiles::remove, privateFiles::removePublicSource,
        { row ->
            val published = storage.publishPrivateWithDate(privateFiles.file(requireNotNull(row.savedUri)),
                row.originalName, mimeType(row), row.createdAtEpochMillis)
            published.fileName to published.uri.toString()
        },
        requireConfigured = { check(privateAccess.state.value.mode != com.domenota.medialoader.data.privatevault.PrivateAccessMode.UNCONFIGURED) { "Сначала настройте личное" } },
        revokePublicDuplicates = { id -> com.domenota.medialoader.data.library.DuplicatePrivacyGuard.revoke(appContext,id,movingPublicAliases[id].orEmpty()) },
        restorePublicDuplicates = { id -> com.domenota.medialoader.data.library.DuplicatePrivacyGuard.restored(appContext,id) },
        publishedSize = { uri ->
            val fd = appContext.contentResolver.openFileDescriptor(Uri.parse(uri), "r")
                ?: error("Возвращённый файл не открывается для проверки размера")
            fd.use { it.statSize.takeIf { bytes -> bytes >= 0 } }
        },
        importCopyWithProgress = privateFiles::importUri,
        clearPrivateSource = history::clearPrivateSourceWhenCurrent,
    ) }
    suspend fun moveToPrivate(id: String) = withPrivateMoveBatch { moveToPrivate(id) {} }

    internal suspend fun moveToPrivate(id: String, onPhase: (com.domenota.medialoader.data.privatevault.PrivateMovePhase) -> Unit) = musicPostProcessGate.withPermit {
        onPhase(com.domenota.medialoader.data.privatevault.PrivateMovePhase.IDENTITY)
        folderVisibility.requireVisibleMember(id)
        val original = history.byId(id)
        val source = when {
            original == null -> null
            original.isPrivate -> original.privateSourceUri
            else -> original.savedUri
        }
        val aliases = source?.let { PublicMediaIdentity.capture(appContext, it) }.orEmpty()
        movingPublicAliases[id] = aliases
        try {
            privateOperations.move(id, onPhase)
        } finally {
            // A copy may have committed before cancellation or public-source cleanup failure.
            // Publish only after checking the actual committed row; failed copies stay public.
            withContext(NonCancellable) {
                if (history.byId(id)?.isPrivate == true && aliases.isNotEmpty()) {
                    movedPublicAliases.update { existing -> existing + (id to (existing[id].orEmpty() + aliases)) }
                }
                movingPublicAliases.remove(id)
            }
        }
    }
    suspend fun finishPrivateMove(id: String) = musicPostProcessGate.withPermit {
        val row = history.byId(id)
        if (row?.isPrivate == true) row.privateSourceUri?.let { source ->
            val aliases = PublicMediaIdentity.capture(appContext, source)
            movedPublicAliases.update { existing -> existing + (id to (existing[id].orEmpty() + aliases)) }
        }
        privateOperations.finishMove(id)
    }
    suspend fun restorePrivate(id: String) = musicPostProcessGate.withPermit { privateOperations.restore(id) }
    suspend fun deletePrivate(id: String) = musicPostProcessGate.withPermit { privateOperations.delete(id) }
    fun requireMediaAccess(row: DownloadEntity) {
        if (row.isPrivate || row.savedUri?.let(privateFiles::owns) == true) privateAccess.requireUnlocked()
    }
    private fun mimeType(row: DownloadEntity): String = when (row.mediaType) {
        MediaType.PHOTO -> if (row.originalName.endsWith(".png", true)) "image/png" else "image/jpeg"
        MediaType.VIDEO -> "video/mp4"
        MediaType.AUDIO -> if (row.originalName.endsWith(".m4a", true)) "audio/mp4" else "audio/mpeg"
    }
    val catalogFolders = catalog.folders
    val catalogAssignments = catalog.assignments
    suspend fun createCatalogFolder(name: String) = catalog.createFolder(name)
    suspend fun renameCatalogFolder(id: String, name: String) = catalog.renameFolder(id, name)
    suspend fun deleteCatalogFolder(id: String) = catalog.deleteFolder(id)
    internal suspend fun albumMemberIds(id: String) = catalog.albumMemberIds(id)
    internal suspend fun deleteEmptyAlbum(id: String) = catalog.deleteEmptyAlbum(id)
    internal suspend fun detachTrashedAlbumMember(id: String, folderId: String) = catalog.detachTrashedAlbumMember(id, folderId)
    suspend fun setDownloadFolder(id: String, folderId: String?) { history.byId(id)?.let(::requireMediaAccess); catalog.setFolder(id, folderId) }
    suspend fun setDownloadFavorite(id: String, favorite: Boolean) { history.byId(id)?.let(::requireMediaAccess); catalog.setFavorite(id, favorite) }
    suspend fun toggleDownloadFavorite(id: String) { history.byId(id)?.let(::requireMediaAccess); catalog.toggleFavorite(id) }
    val bulk by lazy { BulkCoordinator(appContext, this, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
    private val taskFeedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    init {
        com.domenota.medialoader.data.tasks.TaskCenter.initialize(appContext)
        com.domenota.medialoader.data.tasks.observeDuplicateTasks(appContext, taskFeedScope)
        taskFeedScope.launch {
            combine(downloads, com.domenota.medialoader.data.tasks.TaskHistoryStore.settings, bulk.state) { rows, settings, job -> Triple(rows,settings,job) }.collect { (rows, settings, job) ->
                val feed = com.domenota.medialoader.data.tasks.DownloadTaskFeed
                val cutoff = if(settings.retention==0) 0L else System.currentTimeMillis() - settings.retention * 86_400_000L
                val bulkFeed=com.domenota.medialoader.data.tasks.BulkTaskFeed
                val taskRegistry=com.domenota.medialoader.data.tasks.TaskCenter.registry
                val bulkRow=bulkFeed.snapshot(job,rows)
                taskRegistry.publish(com.domenota.medialoader.data.tasks.TaskOwner.BULK,listOfNotNull(bulkRow)) { id, action ->
                    val live=bulk.state.value
                    if(id==com.domenota.medialoader.data.tasks.taskId(com.domenota.medialoader.data.tasks.TaskOwner.BULK,live.jobId)) {
                        when(action) {
                            com.domenota.medialoader.data.tasks.TaskCommand.PAUSE -> bulk.pause()
                            com.domenota.medialoader.data.tasks.TaskCommand.RESUME -> bulk.resume()
                            com.domenota.medialoader.data.tasks.TaskCommand.CANCEL -> if(live.phase==com.domenota.medialoader.data.bulk.BulkPhase.ANALYZING)bulk.stopAnalysis() else bulk.stop()
                            com.domenota.medialoader.data.tasks.TaskCommand.RETRY -> bulk.retryFailed()
                            else -> Unit
                        }
                    }
                }
                val relevant = rows.filter { it.createdAtEpochMillis >= cutoff ||
                    it.state == DownloadState.RUNNING || it.state == DownloadState.QUEUED }
                com.domenota.medialoader.data.tasks.TaskCenter.registry.publish(
                    com.domenota.medialoader.data.tasks.TaskOwner.DOWNLOADS, feed.groups(relevant.filterNot { com.domenota.medialoader.data.tasks.BulkTaskFeed.belongs(it,job) })
                ) { id, action ->
                    taskFeedScope.launch {
                        val targets = feed.commandTargets(history.all(), id, action)
                        targets.forEach { target ->
                            try {
                                when (action) {
                                    com.domenota.medialoader.data.tasks.TaskCommand.CANCEL -> cancel(target)
                                    com.domenota.medialoader.data.tasks.TaskCommand.RETRY -> retry(target)
                                    else -> Unit
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                              catch (_: Exception) { }
                        }
                    }
                }
            }
        }
    }
    val hiddenCount: Flow<Int> = history.observeHiddenCount()
    val hiddenItems: Flow<List<DownloadEntity>> = history.observeHidden()
    fun trashedUri(id: String): String? = storage.trashedUri(id)

    /** Folder for new photos/videos, for example "Pictures/MediaLoader". */
    val storageDisplayPath: String get() = storage.displayPath
    fun setDownloadFolder(name: String) {
        val folder = name.trim().trim('/')
        require(folder.matches(Regex("[\\p{L}\\p{N}_ -]{1,50}")))
        storage.relativeDirectory = "Pictures/$folder/"
    }
    fun selectDownloadFolder(uri: Uri) = storage.selectDirectory(uri)

    /** Explicit migration only, no silent move on app upgrade. */
    suspend fun migrateLegacyDownloads(onProgress: (StorageMigrationProgress) -> Unit):
        StorageMigrationProgress = LegacyMediaMigration(
            appContext, historyDb.downloadDao(), storage
        ).migrate(onProgress)
    /** Safe one-JPEG EXIF lab copy. Original photo and Room history are read-only. */
    internal suspend fun runExifChronologyTrial():
        com.domenota.medialoader.data.storage.MediaExifChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaExifChronologyTrial(
            appContext, historyDb.downloadDao()).runTrial()

    internal suspend fun removeExifChronologyTrial():
        com.domenota.medialoader.data.storage.MediaExifChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaExifChronologyTrial(
            appContext, historyDb.downloadDao()).removeTrial()

    /** One MP4 stream-copy timestamp lab; never touches an existing download. */
    internal suspend fun runVideoChronologyTrial():
        com.domenota.medialoader.data.storage.MediaVideoChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaVideoChronologyTrial(
            appContext, historyDb.downloadDao()).runTrial()

    internal suspend fun removeVideoChronologyTrial():
        com.domenota.medialoader.data.storage.MediaVideoChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaVideoChronologyTrial(
            appContext, historyDb.downloadDao()).removeTrial()

    /** Two disposable one-copy tests. Never writes to existing downloaded media. */
    internal suspend fun runSameUriTrial(video: Boolean):
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial(
            appContext, historyDb.downloadDao()).runTrial(
                if (video) com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.MP4
                else com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.JPEG)

    /** Timestamp repair on an already existing, isolated 1.7.164 test URI. */
    internal suspend fun repairSameUriTrialMtime(video: Boolean):
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial(
            appContext, historyDb.downloadDao()).repairExistingTrialMtime(
                if (video) com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.MP4
                else com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.JPEG)

    internal suspend fun restoreSameUriTrial(video: Boolean):
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial(
            appContext, historyDb.downloadDao()).restoreTrial(
                if (video) com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.MP4
                else com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.JPEG)

    internal suspend fun removeSameUriTrial(video: Boolean):
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Result =
        com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial(
            appContext, historyDb.downloadDao()).removeTrial(
                if (video) com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.MP4
                else com.domenota.medialoader.data.storage.MediaInPlaceChronologyTrial.Kind.JPEG)

    /** Three physical test copies only; no Room or original-media mutation. */
    internal suspend fun trialGalleryRepublish(onProgress: (Int, Int) -> Unit):
        com.domenota.medialoader.data.storage.MediaOrderRepublishTrial.Outcome =
        com.domenota.medialoader.data.storage.MediaOrderRepublishTrial(
            appContext, historyDb.downloadDao()).runTrial(onProgress)

    internal suspend fun removeGalleryRepublishTestCopies():
        com.domenota.medialoader.data.storage.MediaOrderRepublishTrial.Outcome =
        com.domenota.medialoader.data.storage.MediaOrderRepublishTrial(
            appContext, historyDb.downloadDao()).removeTrialCopies()

    /** Stage 1: read-only, all-row migration inventory for explicit JSON export. */
    internal suspend fun auditMigrationReadOnly():
        com.domenota.medialoader.data.storage.MediaMigrationReadOnlyInventory.Result =
        com.domenota.medialoader.data.storage.MediaMigrationReadOnlyInventory(
            appContext, historyDb.downloadDao(), historyDb.catalogDao()).inspect()

    internal suspend fun inspectOldDownloads() =
        com.domenota.medialoader.data.storage.OldDownloadsRecovery(appContext, historyDb).inspect()

    internal suspend fun confirmOldDownloadsTrial() = musicPostProcessGate.withPermit {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        com.domenota.medialoader.data.storage.OldDownloadsRecovery(appContext, historyDb).confirmTrial()
    }

    internal suspend fun runOldDownloadsRecovery(items: List<com.domenota.medialoader.data.storage.OldDownloadCandidate>,
        trial: Boolean, confirmedMissing: Boolean, onProgress: (String) -> Unit): String = musicPostProcessGate.withPermit {
        val signals = com.domenota.medialoader.data.storage.HistoricalRecoverySignals
        check(!signals.hasPendingHistoricalJournal(appContext)) { "Незавершённое восстановление исторических дат" }
        signals.begin()
        try {
            com.domenota.medialoader.data.storage.OldDownloadsRecovery(appContext, historyDb).start(items, trial, confirmedMissing, onProgress)
        } finally { signals.end() }
    }

    internal suspend fun resumeOldDownloadsRecovery(onProgress: (String) -> Unit): String = musicPostProcessGate.withPermit {
        val signals = com.domenota.medialoader.data.storage.HistoricalRecoverySignals
        check(!signals.hasPendingHistoricalJournal(appContext)) { "Незавершённое восстановление исторических дат" }
        signals.begin()
        try {
            com.domenota.medialoader.data.storage.OldDownloadsRecovery(appContext, historyDb).resume(onProgress)
        } finally { signals.end() }
    }

    internal suspend fun inspectHistoricalReplacement() =
        com.domenota.medialoader.data.storage.HistoricalMediaRecovery(appContext, historyDb).inspect()

    internal suspend fun cancelHistoricalReplacement(): String = musicPostProcessGate.withPermit {
        check(!com.domenota.medialoader.data.storage.OldDownloadsRecovery.pending(appContext)) { "Незавершённый перенос старых загрузок" }
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        com.domenota.medialoader.data.storage.HistoricalMediaRecovery(appContext, historyDb).cancelBeforePublicMutation()
    }

    internal suspend fun runHistoricalReplacement(ids: List<String>, trial: Boolean,
        onProgress: (String) -> Unit): String = musicPostProcessGate.withPermit {
        check(!com.domenota.medialoader.data.storage.OldDownloadsRecovery.pending(appContext)) { "Незавершённый перенос старых загрузок" }
        val signals = com.domenota.medialoader.data.storage.HistoricalRecoverySignals
        signals.begin()
        try {
            com.domenota.medialoader.data.storage.ensureHistoricalPlaybackIdle(appContext)
            com.domenota.medialoader.data.storage.HistoricalMediaRecovery(appContext, historyDb).run(ids, trial, onProgress)
        } finally { signals.end() }
    }

    internal suspend fun resumeHistoricalReplacement(onProgress: (String) -> Unit): String = musicPostProcessGate.withPermit {
        check(!com.domenota.medialoader.data.storage.OldDownloadsRecovery.pending(appContext)) { "Незавершённый перенос старых загрузок" }
        val signals = com.domenota.medialoader.data.storage.HistoricalRecoverySignals
        signals.begin()
        try {
            com.domenota.medialoader.data.storage.ensureHistoricalPlaybackIdle(appContext)
            com.domenota.medialoader.data.storage.HistoricalMediaRecovery(appContext, historyDb).resume(onProgress)
        } finally { signals.end() }
    }

    /** Read-only audit of the date Android's Xiaomi Gallery may prefer. */
    internal suspend fun auditGalleryDates():
        com.domenota.medialoader.data.storage.GalleryMediaDateAudit.Summary =
        com.domenota.medialoader.data.storage.GalleryMediaDateAudit(
            appContext, historyDb.downloadDao()).inspect()

    /** Preview and one-file filesystem timestamp trial; no bulk mutations. */
    internal suspend fun previewRecoverableDates(): Int =
        com.domenota.medialoader.data.storage.MediaDateRecovery(
            appContext, historyDb.downloadDao()).preview().size

    internal suspend fun tryRestoreOneFileDate():
        com.domenota.medialoader.data.storage.MediaDateRecovery.Outcome =
        com.domenota.medialoader.data.storage.MediaDateRecovery(
            appContext, historyDb.downloadDao()).trialOne()

    internal suspend fun restoreRemainingMediaDates(onProgress: (Int, Int) -> Unit):
        com.domenota.medialoader.data.storage.MediaDateRecovery.Outcome =
        com.domenota.medialoader.data.storage.MediaDateRecovery(
            appContext, historyDb.downloadDao()).restoreRemaining(onProgress)

    internal suspend fun undoRestoredMediaDates():
        com.domenota.medialoader.data.storage.MediaDateRecovery.Outcome =
        com.domenota.medialoader.data.storage.MediaDateRecovery(
            appContext, historyDb.downloadDao()).undoDateChanges()

    val usesSelectedFolder: Boolean get() = storage.usesSelectedFolder

    val musicRecognitionMode: MusicRecognitionMode get() = recognitionSettings.mode
    fun setMusicRecognitionMode(mode: MusicRecognitionMode) { recognitionSettings.mode = mode }
    val renameRecognizedTracks: Boolean get() = recognitionSettings.renameRecognized
    fun setRenameRecognizedTracks(enabled: Boolean) { recognitionSettings.renameRecognized = enabled }
    suspend fun recognizeAudio(id: String) =
        if (recognitionSettings.mode == MusicRecognitionMode.OFF) null
        else {
            beginRecognition()
            try {
                val previouslyMatched = !history.byId(id)?.recognizedTitle.isNullOrBlank()
                val attempt = if (previouslyMatched) {
                    val nextAttempt = (recognitionRetries[id] ?: 0) + 1
                    recognitionRetries[id] = nextAttempt
                    1 + (nextAttempt - 1) % 4
                } else 0
                musicPostProcessGate.withPermit {
                    val row = history.byId(id)
                    if (row != null) requireMediaAccess(row)
                    check(row?.isPrivate != true) { "Распознавание приватного файла пока недоступно" }
                    musicPostProcessor.processExisting(id, attempt)
                }
            } finally {
                endRecognition()
            }
        }

    /** Explicit local recognition is read-only; never call automatic post-processing here. */
    private suspend fun requirePublicLocalTrack(source:DownloadEntity,epoch:Long):String{
        folderVisibility.requireVisibleMember(source.id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val uri=requireNotNull(source.savedUri){"Файл недоступен"}
        check(source.mediaType==MediaType.AUDIO&&source.state==DownloadState.COMPLETED&&!source.hidden&&!source.isPrivate&&
            Uri.parse(uri).scheme in setOf("file","content")&&!privateFiles.owns(uri)){"Трек недоступен"}
        val current=history.byId(source.id)
        check(if(current==null)source.providerId=="device" else
            current.savedUri==uri&&!current.hidden&&!current.isPrivate&&current.state==DownloadState.COMPLETED){"Трек изменился"}
        val identities=PublicMediaIdentity.capture(appContext,uri)
        val blocked=privateMediaIds.first()
        check(source.id !in blocked&&identities.none(blocked::contains)&&
            DuplicatePrivacyGuard.accepts(appContext,epoch,source.id,identities)){"Трек больше недоступен"}
        return uri
    }

    internal suspend fun recognizeLocalTrack(source:DownloadEntity,positionMs:Long?,maxAttempts:Int=3,
        onProgress:suspend (TrackRecognitionProgress)->Unit={}):TrackRecognitionOutcome{
        beginRecognition()
        try{
            return musicPostProcessGate.withPermit{
                val epoch=DuplicatePrivacyGuard.generation(appContext)
                val uri=requirePublicLocalTrack(source,epoch)
                val version=TrackRecognitionVersion(source.id,uri,TrackRecognitionCache.sha256(appContext,uri),epoch)
                val initial=withContext(Dispatchers.IO){TrackRecognitionCache.loadRetry(appContext,version)}
                    ?:TrackRetryState(RecognitionWindowPlanner.playbackStarts(recognitionAudioPreprocessor.savedDurationMs(uri),positionMs))
                if(initial.candidate==null)com.domenota.medialoader.data.recognition.ShazamClient.cooldownRemainingMs()
                    .takeIf{it>0}?.let{throw com.domenota.medialoader.data.recognition.ShazamRateLimitException(it,requestSent=false)}
                val found=withContext(Dispatchers.Default){
                    TrackRecognitionRetry.search(initial,if(initial.rejected.isNotEmpty())maxOf(maxAttempts,5) else maxAttempts,
                        {at->recognitionAudioPreprocessor.decodeTrackWindow(uri,at)},liveMusicRecognizer,
                        {state->withContext(Dispatchers.IO){check(TrackRecognitionCache.saveRetry(appContext,version,state)){"Не удалось сохранить историю распознавания"}}},
                        {progress->withContext(Dispatchers.Main.immediate){onProgress(progress)}})
                }
                requirePublicLocalTrack(source,epoch)
                check(TrackRecognitionCache.sha256(appContext,uri)==version.sha256){"Файл изменился во время распознавания"}
                val match=found.candidate?.let{TrackRecognitionMatch(version,it.result,it.verification)}
                TrackRecognitionOutcome(match,found.checked.size,found.starts.size,found.conflict,found.rejected.isNotEmpty())
            }
        }finally{endRecognition()}
    }

    internal suspend fun rejectLocalTrack(match: TrackRecognitionMatch) = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
        val version=match.version
        synchronized(DuplicatePrivacyGuard.lock){
            val state=TrackRecognitionCache.loadRetry(appContext,version) ?: error("История распознавания недоступна")
            check(state.candidate?.result==match.result){"Результат уже изменился"}
            check(TrackRecognitionCache.saveRetry(appContext,version,state.reject(match.result))){"Не удалось сохранить отклонение"}
        }
    }

    internal suspend fun inspectLocalTrackFormat(source:DownloadEntity,match:TrackRecognitionMatch):AudioFileFormat {
        check(source.id==match.version.id&&source.savedUri==match.version.uri){"Выбран другой трек"}
        val uri=requirePublicLocalTrack(source,match.version.privacyEpoch)
        return AudioFormatProbe.inspect(appContext,Uri.parse(uri)).also{requirePublicLocalTrack(source,match.version.privacyEpoch)}
    }

    /** Non-MP3 and non-canonical originals are never overwritten. A verified copy
     * receives its own history identity; the original queue and collection links remain intact. */
    internal suspend fun saveRecognizedAudioCopy(source:DownloadEntity,match:TrackRecognitionMatch,convertToMp3:Boolean):DownloadEntity =
        musicPostProcessGate.withPermit {
            val version=match.version
            check(source.id==version.id&&source.savedUri==version.uri){"Выбран другой трек"}
            val uri=requirePublicLocalTrack(source,version.privacyEpoch)
            val decision=withContext(Dispatchers.IO){TrackRecognitionCache.loadRetry(appContext,version)}
            check(decision!=null&&decision.candidate?.result==match.result&&decision.rejected.none{rejectedRecognition(it,match.result)}){"Совпадение больше не актуально"}
            val original=storage.copyDownloadToTemp(uri,".audio")
            var output:java.io.File?=null
            try{
                check(TrackRecognitionCache.sha256(original)==version.sha256){"Файл изменился после распознавания"}
                val album=withContext(Dispatchers.IO){
                    val reader=MediaMetadataRetriever()
                    try{reader.setDataSource(original.absolutePath);reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)}finally{reader.release()}
                }
                val result=match.result.copy(title=match.result.title.trim(),artist=match.result.artist.trim(),
                    album=match.result.album?.trim()?.takeIf{it.isNotEmpty()}?:album?:source.recognizedAlbum)
                check(result.title.isNotBlank()&&result.artist.isNotBlank()){"Нет надёжного совпадения"}
                val tagged=AudioMetadataCopyWriter(appContext).write(original,result,convertToMp3).also{output=it.file}
                requirePublicLocalTrack(source,version.privacyEpoch)
                check(TrackRecognitionCache.sha256(appContext,uri)==version.sha256){"Исходный файл изменился"}
                val stem=StorageNaming.sanitizeStem(StorageNaming.editableStem(source.originalName),70)?:"Аудио"
                val suffix=if(convertToMp3)"_mp3" else "_tags"
                publishDerived(source,tagged.file,"$stem$suffix.${tagged.format.extension}",MediaType.AUDIO,tagged.format.mime,
                    result.title,result.artist,result.album,operation=if(convertToMp3)"Копия MP3" else "Копия с тегами",
                    verifiedSha256=TrackRecognitionCache.sha256(tagged.file),expectedPrivacyEpoch=version.privacyEpoch,
                    recognition=result.copy(artworkUrl=result.artworkUrl.takeIf{tagged.newArtworkApplied}),expectedSourceSha256=version.sha256)
            }finally{original.delete();output?.delete()}
        }

    /** Only the confirmed original is replaced. Staging never writes user media. */
    internal suspend fun applyLocalTrackRecognition(source:DownloadEntity,match:TrackRecognitionMatch):DownloadEntity{
        val version=match.version
        check(source.id==version.id&&source.savedUri==version.uri){"Выбран другой трек"}
        check(com.domenota.medialoader.data.editor.AudioReplacePolicy.eligible(source)){"Безопасная запись тегов доступна для MP3 общей медиатеки"}
        var input:java.io.File?=null
        var output:java.io.File?=null
        try{
            val staged=musicPostProcessGate.withPermit{
                val uri=requirePublicLocalTrack(source,version.privacyEpoch)
                val decision=withContext(Dispatchers.IO){TrackRecognitionCache.loadRetry(appContext,version)}
                check(decision!=null && decision.candidate?.result==match.result && decision.rejected.none{rejectedRecognition(it,match.result)}){"Совпадение больше не актуально"}
                val original=storage.copyDownloadToTemp(uri).also{input=it}
                check(TrackRecognitionCache.sha256(original)==version.sha256){"Файл изменился после распознавания"}
                val album=withContext(Dispatchers.IO){
                    val retriever=MediaMetadataRetriever()
                    try{
                        retriever.setDataSource(original.absolutePath)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    }finally{retriever.release()}
                }
                val result=match.result.copy(title=match.result.title.trim(),artist=match.result.artist.trim(),
                    album=match.result.album?.trim()?.takeIf{it.isNotEmpty()}?:album?:source.recognizedAlbum)
                check(result.title.isNotBlank()&&result.artist.isNotBlank()){"Нет надёжного совпадения"}
                val tagged=Mp3MetadataWriter(appContext).writePreserving(original,result).also{output=it.file}
                withContext(Dispatchers.IO){
                    val before=MusicDuplicateScanner.payload(appContext,Uri.fromFile(original))
                    val after=MusicDuplicateScanner.payload(appContext,Uri.fromFile(tagged.file))
                    check(before!=null&&before==after){"Не удалось подтвердить неизменность звуковых данных MP3"}
                }
                result.copy(artworkUrl=result.artworkUrl.takeIf{tagged.newArtworkApplied}) to tagged.file
            }
            val (result,file)=staged
            val newSha=TrackRecognitionCache.sha256(file)
            val changed=replaceEditedAudioFile(source,file,result.title,result.artist,result.album.orEmpty(),
                expectedSourceSha256=version.sha256,expectedPrivacyEpoch=version.privacyEpoch,recognition=result)
            withContext(Dispatchers.IO){
                TrackRecognitionCache.loadRetry(appContext,version)?.let { TrackRecognitionCache.saveRetry(appContext,version.copy(sha256=newSha),it) }
            }
            return changed
        }finally{input?.delete();output?.delete()}
    }

    /** Recognize music in a saved video without creating an extracted audio download. */
    /** Resolves playback only; does not enqueue, publish a file or add a history row. */
    suspend fun previewPlayback(item: MediaItem): PreviewPlayback {
        val extractor = when (item.providerId) {
            YouTubeProvider.ID -> youtubePreviewStreams
            VkProvider.ID -> if (com.domenota.medialoader.core.provider.VkDirectMedia.isSafeUrl(item.downloadUrl)) null
                else vkPreviewStreams
            RutubeProvider.ID -> rutubePreviewStreams
            else -> null
        }
        if (extractor != null) {
            val info = extractor.forPreview(item.downloadUrl)
            val height = item.qualityLabel?.substringBefore('p')?.toIntOrNull()
            return PreviewStreams.select(info, item.type, height)
        }
        require(PreviewStreams.httpUrl(item.downloadUrl)) {
            "Источник не предоставил адрес предпросмотра"
        }
        if (item.providerId == VkProvider.ID &&
            com.domenota.medialoader.core.provider.VkDirectMedia.isSafeUrl(item.downloadUrl)) {
            return PreviewPlayback(PreviewTrack(item.downloadUrl, mapOf(
                "Referer" to com.domenota.medialoader.core.provider.VkDirectMedia.REFERER,
                "User-Agent" to com.domenota.medialoader.core.provider.VkDirectMedia.USER_AGENT,
            )))
        }
        val referer = when (item.providerId) {
            InstagramProvider.ID -> "https://www.instagram.com/"
            "hitmoz" -> com.domenota.medialoader.data.search.MusicOriginPolicy.httpsUri(item.downloadUrl)?.host
                ?.takeIf { MusicOrigins.isTrusted(MusicOriginProvider.HITMOZ, it) }?.let { "https://$it/" }
            "muzmo" -> com.domenota.medialoader.data.search.MusicOriginPolicy.httpsUri(item.downloadUrl)?.host
                ?.takeIf { MusicOrigins.isTrusted(MusicOriginProvider.MUZMO, it) }?.let {
                    if (it == MusicOriginProvider.MUZMO.defaultHost) "https://muzmo.cc/" else "https://$it/"
                }
            else -> item.sourcePageUrl
        }
        return PreviewPlayback(
            PreviewTrack(item.downloadUrl,
                referer?.let { mapOf("Referer" to it) }.orEmpty()))
    }

    suspend fun recognizeSavedVideo(
        savedUri: String,
        onStage: suspend (com.domenota.medialoader.data.recognition.SavedVideoRecognitionStage) -> Unit = {},
    ): MusicRecognitionResult? {
        if (privateFiles.owns(savedUri)) privateAccess.requireUnlocked()
        beginRecognition()
        return try {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            AppLog.i("VideoRecognition", "Saved video recognition started")
            try {
                val result = withContext(Dispatchers.Default) {
                    com.domenota.medialoader.data.recognition.SavedVideoMusicRecognition.recognize(
                        savedUri, { uri ->
                            val pcm = recognitionAudioPreprocessor.decodeVideo(uri)
                            AppLog.i("VideoRecognition", "Audio decoded · samples=${pcm.size} · elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}")
                            pcm
                        }, liveMusicRecognizer,
                        onStage = { stage ->
                            withContext(Dispatchers.Main.immediate) { onStage(stage) }
                        })
                }
                AppLog.i("VideoRecognition", "Finished · matched=${result != null} · elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}")
                result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.domenota.medialoader.data.recognition.SavedVideoRecognitionFailure) {
                AppLog.e("VideoRecognition", "Failed · stage=${e.stage} · elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}", e.cause ?: e)
                throw e
            }
        } finally {
            endRecognition()
        }
    }

    suspend fun applyRecognizedAudio(id: String, result: com.domenota.medialoader.core.recognition.MusicRecognitionResult): Boolean {
        beginRecognition()
        return try {
            musicPostProcessGate.withPermit {
                val row = history.byId(id)
                if (row != null) requireMediaAccess(row)
                check(row?.isPrivate != true) { "Изменение тегов приватного файла пока недоступно" }
                musicPostProcessor.applyProposed(id, result) != null
            }
        } finally {
            endRecognition()
        }
    }

    /**
     * Find a full song for an already analyzed publication from any supported provider.
     * Never publish the recognition sample or create a download-history entry.
     * Instagram uses its safe media URL; yt-dlp platforms require their own runtime.
     */
    internal suspend fun recognizePreviewMusic(items: List<MediaItem>): PreviewMusicOutcome {
        val provider=items.firstOrNull()?.providerId
        fun outcome(status:PreviewMusicStatus,result:MusicRecognitionResult?=null):PreviewMusicOutcome {
            AppLog.i("Recognition","Preview music result · provider=${provider?.takeIf(MusicLookupPolicy::supports) ?: "unknown"} · status=${status.name} · source=${result?.source?.name ?: "none"}")
            return PreviewMusicOutcome(status,result)
        }
        var candidate=MusicLookupPolicy.preferredCandidate(items)
        // The initial resolved audio can already carry verified source metadata.
        candidate?.let { instagramMusicRecognizer.sourceMetadata(it)?.let { match -> return outcome(PreviewMusicStatus.MATCHED,match) } }
        if(provider==InstagramProvider.ID){
            // Only the exact publication supplied by the active preview is eligible.
            val pages=items.mapNotNull{it.sourcePageUrl}.distinct()
            val page=pages.singleOrNull()
            val link=page?.let(InstagramLinkParser::parse)
            if(page!=null && link!=null && items.all{it.providerId==provider && it.sourceGroupId==link.id}){
                val music=try{nativeInstagram.lookupPublicationMusic(page)}
                    catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                    catch(error:Exception){
                        AppLog.w("Recognition","Publication music metadata unavailable · type=${error.javaClass.simpleName}")
                        null
                    }
                music?.metadata()?.let { return outcome(PreviewMusicStatus.MATCHED,it) }
                music?.audioCandidate(link.id,page)?.let { candidate=it }
            }
        }
        val selected=candidate ?: return outcome(PreviewMusicStatus.AUDIO_UNAVAILABLE)
        beginRecognition()
        var sample: java.io.File? = null
        var workDir: java.io.File? = null
        var failure=PreviewMusicStatus.EXTRACTION_FAILED
        try {
            sample = if (provider == InstagramProvider.ID) {
                previewAudioExtractor.recognitionSample(selected.downloadUrl)
            } else if (provider == VkProvider.ID &&
                com.domenota.medialoader.core.provider.VkDirectMedia.isSafeUrl(selected.downloadUrl)) {
                vkPreviewAudioExtractor.recognitionSample(selected.downloadUrl)
            } else {
                val downloader = when (provider) {
                    YouTubeProvider.ID -> youtubeDl
                    VkProvider.ID -> vkDl
                    RutubeProvider.ID -> rutubeDl
                    else -> return outcome(PreviewMusicStatus.AUDIO_UNAVAILABLE)
                }
                workDir = java.io.File(appContext.cacheDir, "recognition-$provider-${UUID.randomUUID()}").apply { mkdirs() }
                downloader.download(selected.downloadUrl,selector=null,audioOnly=true,targetDir=requireNotNull(workDir),onProgress={})
            }
            val file = requireNotNull(sample)
            if (file.length() == 0L || file.length() > MAX_RECOGNITION_SAMPLE_BYTES)
                return outcome(PreviewMusicStatus.EXTRACTION_FAILED)
            val pcm = recognitionAudioPreprocessor.decode(file)
            if (!RecognitionAudio.eligible(pcm)) return outcome(PreviewMusicStatus.EXTRACTION_FAILED)
            failure=PreviewMusicStatus.PROVIDER_FAILED
            val result=instagramMusicRecognizer.recognize(selected.copy(type=MediaType.AUDIO)) { pcm }
            return if(result!=null)outcome(PreviewMusicStatus.MATCHED,result) else outcome(PreviewMusicStatus.NO_MATCH)
        }catch(cancelled:kotlinx.coroutines.CancellationException){
            AppLog.i("Recognition","Preview music cancelled");throw cancelled
        }catch(error:Exception){
            AppLog.w("Recognition","Preview music failed · stage=${failure.name} · type=${error.javaClass.simpleName}")
            return outcome(failure)
        }finally{
            sample?.delete();workDir?.deleteRecursively();endRecognition()
        }
    }

    /** Records only in the foreground and sends Shazam a signature, not a saved audio file. */
    suspend fun recognizeLiveMusic(onProgress: suspend (Int) -> Unit,
        shouldFinish: () -> Boolean = { false }, onLevel: suspend (Float) -> Unit = {}): MusicRecognitionResult? =
        liveMusicRecognizer.recognize(MicrophoneCapture().capture(onProgress, shouldFinish, onLevel))

    private fun beginRecognition() {
        _recognitionActive.update { it + 1 }
        ActiveDownloadService.start(appContext)
    }

    private fun endRecognition() {
        _recognitionActive.update { (it - 1).coerceAtLeast(0) }
    }

    fun isLoggedIn(): Boolean = sessions.isLoggedIn()
    suspend fun updateYtDlp(): String = youtubeDl.update()
    val hasYouTubeCookies: Boolean get() = youtubeDl.hasCookies
    fun importYouTubeCookies(uri: Uri) = youtubeDl.importCookies(uri)
    fun clearYouTubeCookies() = youtubeDl.clearCookies()
    val hasVkCookies: Boolean get() = vkDl.hasCookies
    fun clearVkCookies() = vkDl.clearCookies()
    val hasRutubeSession: Boolean get() = rutubeDl.hasSession
    fun clearRutubeSession() = rutubeDl.clearSession()

    fun importSessionId(value: String) = sessions.saveManualSessionId(value)

    fun logout() = sessions.clear()

    /** Uses the same provider extractor without changing saved sessions on a diagnostic failure. */
    suspend fun diagnosticResolve(url: String): List<MediaItem> = resolver.resolve(url)

    /** Paid YouTube analysis is available only through the explicit interactive operation. */
    suspend fun resolve(url: String, allowPaidYouTubeAnalysis: Boolean = false): List<MediaItem> = try {
        val reserveAtStart = allowPaidYouTubeAnalysis && gapiYouTube.enabled
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val sourceHost = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
        AppLog.verbose("Resolve", "Begin · host=$sourceHost")
        coroutineScope {
            val resolved = try { resolver.resolve(url) } catch (error: ProviderException) {
                if (!reserveAtStart || !gapiYouTube.enabled || error.providerId != YouTubeProvider.ID ||
                    error.reason != ProviderException.Reason.TEMPORARY_FAILURE || !error.allowGapiReserve) throw error
                gapiYouTube.analyze(url)
            }
            resolved.map { item -> async {
                if (item.providerId == YouTubeProvider.ID || item.providerId == VkProvider.ID ||
                    item.providerId == RutubeProvider.ID) item
                else if (item.type == MediaType.AUDIO) item.copy(
                    originalName = StorageNaming.normalizedMediaName(item.originalName, item.position))
                else {
                    val headers = mediaHeaders(item.downloadUrl)
                    val stem = headers?.fileStem
                    val extension = if (item.type == MediaType.VIDEO) "mp4" else "jpg"
                    item.copy(
                        sizeBytes = item.sizeBytes ?: headers?.sizeBytes,
                        originalName = if (stem != null && item.originalName.startsWith(StorageNaming.FALLBACK_STEM))
                            StorageNaming.mediaFileName(stem, item.position, extension)
                            else item.originalName,
                    ).let { it.copy(originalName = StorageNaming.normalizedMediaName(it.originalName, it.position)) }
                }
            } }.awaitAll().map { item ->
                item.copy(sourcePageUrl = item.sourcePageUrl ?: if (item.providerId == VkProvider.ID) item.downloadUrl else url)
            }
        }.let(sourceProfiles::defaults).also { results ->
            AppLog.verbose(
                "Resolve",
                "Completed · items=${results.size} · sources=${results.map { it.providerId }.distinct().joinToString(",")} · elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}",
            )
        }
    } catch (error: ProviderException) {
        AppLog.verbose("Resolve", "Provider error · provider=${error.providerId} · reason=${error.reason}")
        // A session that still gets ACCESS_REQUIRED is expired: drop it so the UI offers sign-in again.
        if (error.providerId == InstagramProvider.ID && error.reason == ProviderException.Reason.ACCESS_REQUIRED && sessions.isLoggedIn()) {
            sessions.clear()
        }
        if (error.providerId == VkProvider.ID && error.reason == ProviderException.Reason.ACCESS_REQUIRED && vkDl.hasCookies) {
            vkDl.clearCookies()
        }
        if (error.providerId == RutubeProvider.ID && error.reason == ProviderException.Reason.ACCESS_REQUIRED && rutubeDl.hasSession) {
            rutubeDl.clearSession()
        }
        throw error
    }

    /** User-confirmed MP3 download, outside the Instagram extraction/transcoding pipeline. */
    suspend fun enqueueHitMozMp3(
        url: String,
        artist: String,
        title: String,
        artworkUrl: String? = null,
        sourcePageUrl: String? = null,
    ): DownloadEntity {
        require(HitMozDownloadUrls.isMp3(url)) { "Это не ссылка на MP3-файл" }
        val name = StorageNaming.sanitizeStem(
            listOf(artist.trim(), title.trim()).filter { it.isNotBlank() }.joinToString(" - "),
            maxLength = 100,
        ) ?: "Музыка"
        val item = MediaItem(
            id = UUID.randomUUID().toString(),
            providerId = "hitmoz",
            type = MediaType.AUDIO,
            originalName = "$name.mp3",
            downloadUrl = url,
            sourcePageUrl = sourcePageUrl?.takeIf { HitMozDownloadUrls.isTrustedPage(it) &&
                com.domenota.medialoader.data.search.MusicOriginPolicy.sameHost(it, url) }
                ?: HitMozSearchClient.searchUrl("$artist $title"),
            previewUrl = artworkUrl,
            audioArtist = artist.takeIf { it.isNotBlank() },
            audioTitle = title.takeIf { it.isNotBlank() },
            audioArtworkUrl = artworkUrl,
            customName = true,
        )
        return queue.enqueue(listOf(item)).single()
    }

    /** User-selected Muzmo original MP3. Never accepts an unverified domain or fabricated URL. */
    suspend fun enqueueMuzmoMp3(
        url: String,
        artist: String,
        title: String,
        sourcePageUrl: String,
        artworkUrl: String? = null,
    ): DownloadEntity {
        require(MuzmoDownloadUrls.isMp3(url)) { "Это не ссылка Muzmo на MP3-файл" }
        require(MuzmoDownloadUrls.isInfoPage(sourcePageUrl) &&
            com.domenota.medialoader.data.search.MusicOriginPolicy.sameHost(sourcePageUrl, url)) { "Недопустимая страница композиции Muzmo" }
        val name = StorageNaming.sanitizeStem(
            listOf(artist.trim(), title.trim()).filter { it.isNotBlank() }.joinToString(" - "),
            maxLength = 100,
        ) ?: "Музыка"
        return queue.enqueue(listOf(MediaItem(
            id = UUID.randomUUID().toString(),
            providerId = "muzmo",
            type = MediaType.AUDIO,
            originalName = "$name.mp3",
            downloadUrl = url,
            sourcePageUrl = sourcePageUrl,
            previewUrl = artworkUrl,
            audioArtist = artist.takeIf { it.isNotBlank() },
            audioTitle = title.takeIf { it.isNotBlank() },
            audioArtworkUrl = artworkUrl,
            customName = true,
        ))).single()
    }

    /** Optional exact-match cover for new and older Muzmo downloads; never delays the MP3. */
    suspend fun resolveMuzmoArtwork(id: String) {
        val row = history.byId(id) ?: return
        if (row.providerId != "muzmo" || row.state != DownloadState.COMPLETED || row.previewUrl != null) return
        val artist = row.sourceAudioArtist?.takeIf(String::isNotBlank) ?: return
        val title = row.sourceAudioTitle?.takeIf(String::isNotBlank) ?: return
        val artwork = withContext(Dispatchers.IO) { MusicArtworkLookup.lookup(artist, title) } ?: return
        if (history.setMuzmoArtworkIfMissing(id, artwork) > 0) {
            AppLog.verbose("MusicArtwork", "Muzmo cover saved · id=$id")
        }
    }

    private val _missingRecoveryActive = kotlinx.coroutines.flow.MutableStateFlow(0)
    val missingRecoveryActive = _missingRecoveryActive.asStateFlow()
    private val missingRecoveryJournal=com.domenota.medialoader.data.storage.MissingRecoveryJournal(appContext)

    private suspend fun reconcileMissingRecovery(){
        missingRecoveryJournal.reconcile(
            referenceCount={uri->historyDb.downloadDao().countSavedUriReferences(uri)},
            delete={uri->storage.deleteDownloadPermanently(uri)})
    }

    private suspend fun requireRecoveryRow(id:String):DownloadEntity{
        val row=history.byId(id)?:throw com.domenota.medialoader.data.download.MissingRecoveryFailure("Исходная запись отсутствует.")
        if(!com.domenota.medialoader.data.download.MissingFileRecoveryPolicy.eligible(row)||
            row.savedUri?.let(privateFiles::owns)==true)
            throw com.domenota.medialoader.data.download.MissingRecoveryFailure("Запись недоступна для публичного восстановления.")
        return row
    }

    private fun recoveryAvailable(row:DownloadEntity):Boolean=when(savedFileStatus(row.savedUri)){
        SavedFileStatus.PRESENT->true
        SavedFileStatus.MISSING->false
        else->throw com.domenota.medialoader.data.download.MissingRecoveryFailure("Нет доступа к исходному файлу. Запись сохранена.")
    }

    suspend fun recoveryAlreadyAvailable(id:String):Boolean=withContext(Dispatchers.IO){
        musicPostProcessGate.withPermit {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            reconcileMissingRecovery()
            recoveryAvailable(requireRecoveryRow(id))
        }
    }

    suspend fun missingRecoveryCandidate(id:String,items:List<MediaItem>):MediaItem?=withContext(Dispatchers.IO){
        val row=requireRecoveryRow(id)
        if(recoveryAvailable(row))return@withContext null
        val policy=com.domenota.medialoader.data.download.MissingFileRecoveryPolicy
        val match=policy.match(row,items)
        AppLog.i("MissingRecovery","Candidate verification · provider=${row.providerId} · type=${row.mediaType} · candidates=${items.size} · stableKey=${row.bulkMediaKey!=null} · matched=${match!=null} · candidateTypes=${items.groupingBy{it.type}.eachCount()} · grouped=${row.groupId!=null}")
        match?:throw com.domenota.medialoader.data.download.MissingRecoveryFailure(policy.mismatchMessage(row,items))
    }

    /** The ordinary engine downloads to its temporary file. Only recovery opts in
     * to stage validation and a durable publication journal before public bytes
     * are written. The existing history row is changed by one verified commit. */
    suspend fun restoreMissingFile(id:String,candidates:List<MediaItem>,
        onProgress:suspend (com.domenota.medialoader.data.download.RecoveryTransferProgress)->Unit={}):Boolean=withContext(Dispatchers.IO){
        musicPostProcessGate.withPermit {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            reconcileMissingRecovery()
            val row=requireRecoveryRow(id)
            if(recoveryAvailable(row))return@withPermit false
            val item=com.domenota.medialoader.data.download.MissingFileRecoveryPolicy.match(row,candidates)
                ?:throw com.domenota.medialoader.data.download.MissingRecoveryFailure(
                    com.domenota.medialoader.data.download.MissingFileRecoveryPolicy.mismatchMessage(row,candidates))
            require(resolver.canDownload(item)){"Недопустимый адрес файла"}
            _missingRecoveryActive.update{it+1}
            try {
                withContext(missingRecoveryJournal.publication(row)){
                    queue.restoreMissing(row,item,onProgress=onProgress,beforeRetry={
                        check(missingRecoveryJournal.read()==null){"Предыдущая публикация не завершена"}
                        check(requireRecoveryRow(id)==row&&!recoveryAvailable(row)){"Исходная запись или файл изменились"}
                    },refresh={
                        // Use the persisted publication URL only. No retry against
                        // a guessed page or a different carousel member.
                        val page=row.sourcePageUrl?:return@restoreMissing null
                        val fresh=resolve(page)
                        com.domenota.medialoader.data.download.MissingFileRecoveryPolicy.match(row,fresh)
                            ?.takeIf{resolver.canDownload(it)}
                    }){result->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        require(result.savedUri!=row.savedUri){"Получен прежний адрес отсутствующего файла"}
                        val bytes=missingRecoveryJournal.verify(result.savedUri)
                        require(result.sizeBytes==null||bytes==result.sizeBytes){"Восстановленный файл неполон"}
                        if(recoveryAvailable(row))throw com.domenota.medialoader.data.download.MissingRecoveryFailure("Исходный файл снова доступен. Запись сохранена.")
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        withContext(NonCancellable){
                            check(history.restoreMissingFile(row,result.savedUri,result.fileName?:row.originalName,bytes)){
                                "Запись изменилась. Восстановление не применено"
                            }
                            // If killed between this commit and clear(), the next
                            // reconcile observes the history reference and never deletes it.
                            missingRecoveryJournal.clear()
                        }
                    }
                }
                true
            }finally{
                withContext(NonCancellable){
                    try{reconcileMissingRecovery()}
                    catch(error:Exception){
                        // Keep an unverifiable journal for fail-closed retry.
                        AppLog.w("MissingRecovery","Recovery output cleanup remains pending")
                    }
                    _missingRecoveryActive.update{(it-1).coerceAtLeast(0)}
                }
            }
        }
    }

    suspend fun enqueue(items: List<MediaItem>): List<DownloadEntity> {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        require(items.all(resolver::canDownload)) { "Недопустимый адрес файла" }
        // Store the stable media identity for ordinary downloads too. This makes duplicate
        // detection independent from expiring Instagram CDN URLs.
        prefetchVideoCovers(items)
        return musicPostProcessGate.withPermit {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            queue.enqueue(items, bulkMediaKeys = items.map(BulkIdentity::key))
        }
    }

    /** Automatic path shares the ordinary queue lock/validation, but never deliberately duplicates a transfer. */
    suspend fun enqueueAutomaticYouTube(item: MediaItem): Boolean {
        require(com.domenota.medialoader.core.model.YouTubeAutoSelection.singleVideo(item.downloadUrl, listOf(item)) == item)
        require(resolver.canDownload(item)) { "Недопустимый адрес файла" }
        return musicPostProcessGate.withPermit {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            val key = BulkIdentity.key(item)
            val same = history.all().filter { row ->
                !row.isPrivate && !row.hidden && row.providerId == item.providerId && row.mediaType == item.type &&
                    (row.bulkMediaKey == key ||
                        (row.formatSelector == item.formatSelector &&
                            listOfNotNull(row.sourcePageUrl, row.sourceUrl).any {
                                com.domenota.medialoader.core.provider.YouTubeLinkParser.parse(it)?.canonicalUrl() == item.downloadUrl
                            }))
            }
            if (same.any { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING } ||
                same.any { it.state == DownloadState.COMPLETED && it.savedUri != null &&
                    withContext(Dispatchers.IO) { savedFileStatus(it.savedUri) == SavedFileStatus.PRESENT } })
                return@withPermit false
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            prefetchVideoCovers(listOf(item))
            // Once accepted, preserve the durable history + queue write even if the analyzing UI closes.
            withContext(NonCancellable) {
                queue.enqueue(listOf(item), bulkMediaKeys = listOf(key))
            }
            true
        }
    }

    /** Stable IDs make restoring a confirmed bulk job safe after a process interruption. */
    suspend fun enqueueBulk(items: List<MediaItem>, stableIds: List<String>, groupIds: List<String>): List<DownloadEntity> {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        require(items.all(resolver::canDownload)) { "Недопустимый адрес файла" }
        require(groupIds.size == items.size)
        prefetchVideoCovers(items)
        return musicPostProcessGate.withPermit {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            queue.enqueue(items, stableIds, items.map(BulkIdentity::key), groupIds)
        }
    }

    /** Start before transfer so even headless downloads retain their source cover in the local image cache. */
    private fun prefetchVideoCovers(items: List<MediaItem>) {
        items.filter { it.type == MediaType.VIDEO && !it.previewUrl.isNullOrBlank() }
            .distinctBy { it.previewUrl }.forEach { item ->
                recognitionScope.launch {
                    sourceCoverGate.withPermit {
                        runCatching { RemoteImageLoader.fetch(appContext, item.previewUrl!!, item.providerId, 512) }
                    }
                }
            }
    }

    /** Batch editing is always public. Revalidate live identity and revocation both
     * before decoding and under the same gate as a private move before publishing. */
    internal suspend fun requirePublicBatchPhoto(source:DownloadEntity,epoch:Long):String {
        val uri=requireNotNull(source.savedUri){"Исходный файл недоступен"}
        check(source.mediaType==MediaType.PHOTO&&source.state==DownloadState.COMPLETED&&
            !source.hidden&&!source.isPrivate&&Uri.parse(uri).scheme in setOf("file","content")&&
            !privateFiles.owns(uri)){"Фото недоступно"}
        val current=history.byId(source.id)
        check(if(current==null)source.providerId=="device" else
            current.savedUri==uri&&!current.hidden&&!current.isPrivate&&
                current.state==DownloadState.COMPLETED&&current.mediaType==MediaType.PHOTO){"Фото изменилось"}
        val identities=PublicMediaIdentity.capture(appContext,uri)
        val blocked=privateMediaIds.first()
        check(source.id !in blocked&&identities.none(blocked::contains)&&
            DuplicatePrivacyGuard.accepts(appContext,epoch,source.id,identities)){"Фото больше недоступно"}
        return uri
    }
    internal suspend fun publishBatchEditedPhoto(source:DownloadEntity,file:java.io.File,
        name:String,mime:String,epoch:Long):DownloadEntity = musicPostProcessGate.withPermit {
        requirePublicBatchPhoto(source,epoch)
        publishDerived(source,file,name,MediaType.PHOTO,mime,operation="Пакетная обработка фото")
    }

    suspend fun publishEditedFile(
        source: DownloadEntity,
        file: java.io.File,
        preferredName: String,
        mediaType: MediaType,
        mimeType: String,
        operation: String? = null,
    ): DownloadEntity {
        return musicPostProcessGate.withPermit {
            publishDerived(source, file, preferredName, mediaType, mimeType,operation=operation)
        }
    }

    private suspend fun publishDerived(
        source: DownloadEntity, file: java.io.File, preferredName: String,
        mediaType: MediaType, mimeType: String,
        title: String? = null, artist: String? = null, album: String? = null,
        operation: String? = null,
        verifiedSha256:String?=null,expectedPrivacyEpoch:Long?=null,
        recognition:MusicRecognitionResult?=null,expectedSourceSha256:String?=null,
    ): DownloadEntity {
        if(expectedPrivacyEpoch!=null)requirePublicLocalTrack(source,expectedPrivacyEpoch)
        folderVisibility.requireVisibleMember(source.id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val latest = history.byId(source.id)
        check(latest==null || latest.savedUri==source.savedUri) { "Исходный файл изменился" }
        val isPrivate = source.isPrivate || latest?.isPrivate == true || source.savedUri?.let(privateFiles::owns) == true
        if (isPrivate) privateAccess.requireUnlocked()
        val id = UUID.randomUUID().toString()
        return withContext(NonCancellable) {
            val (name, uri) = if (isPrivate) {
                val ext = preferredName.substringAfterLast('.', "bin").takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) } ?: "bin"
                preferredName to privateFiles.importFile("$id.$ext", file)
            } else {
                val published = storage.publish(file, preferredName, mimeType)
                published.fileName to published.uri.toString()
            }
            try {
                if(verifiedSha256!=null)check(TrackRecognitionCache.sha256(appContext,uri)==verifiedSha256){"Записанная копия не совпадает с проверенной"}
                if(expectedPrivacyEpoch!=null)requirePublicLocalTrack(source,expectedPrivacyEpoch)
                if(expectedSourceSha256!=null)check(TrackRecognitionCache.sha256(appContext,requireNotNull(source.savedUri))==expectedSourceSha256){"Исходный файл изменился"}
                val row = DownloadEntity(
                    id = id, providerId = source.providerId, originalName = name,
                    mediaType = mediaType, state = DownloadState.COMPLETED, savedUri = uri,
                    sizeBytes = file.length(), createdAtEpochMillis = System.currentTimeMillis(),
                    sourcePageUrl = source.sourcePageUrl, previewUrl = latest?.previewUrl ?: source.previewUrl,
                    groupId = source.groupId, derivedFromId = source.id,
                    durationMs = if (mediaType != MediaType.PHOTO) mediaDurationMs(uri) else null,
                    recognizedTitle = title, recognizedArtist = artist, recognizedAlbum = album,
                    recognitionTrackId=recognition?.trackId,recognitionSource=recognition?.source?.name,
                    recognitionArtworkUrl=recognition?.artworkUrl,
                    isPrivate = isPrivate,
                )
                if(expectedPrivacyEpoch!=null)requirePublicLocalTrack(source,expectedPrivacyEpoch)
                history.saveDerived(row,operation)
                row
            }catch (error: Throwable) {
                runCatching { if (isPrivate) privateFiles.remove(uri) else privateFiles.removePublicSource(uri) }
                throw error
            }
        }
    }

    /** Save a frame from a resolved video without creating a permanent video download. */
    suspend fun savePreviewFrame(item: MediaItem): DownloadEntity = withContext(Dispatchers.IO) {
        require(item.providerId == InstagramProvider.ID && item.type == MediaType.VIDEO)
        val video = java.io.File.createTempFile("preview-video-", ".mp4", appContext.cacheDir)
        var frame: java.io.File? = null
        try {
            val connection = java.net.URL(item.downloadUrl).openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            connection.setRequestProperty("Referer", "https://www.instagram.com/")
            try {
                if (connection.responseCode !in 200..299) throw java.io.IOException("Видео недоступно")
                if (connection.contentLengthLong > 150L * 1024 * 1024)
                    throw java.io.IOException("Видео слишком большое для извлечения кадра")
                connection.inputStream.use { input -> video.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 150L * 1024 * 1024)
                            throw java.io.IOException("Видео слишком большое для извлечения кадра")
                        output.write(buffer, 0, count)
                    }
                } }
            } finally { connection.disconnect() }
            frame = com.domenota.medialoader.data.editor.VideoFrameExporter(appContext)
                .export(android.net.Uri.fromFile(video), 250L,
                    com.domenota.medialoader.data.editor.VideoEditSpec())
            val published = storage.publish(requireNotNull(frame),
                "${StorageNaming.editableStem(item.originalName).ifBlank { "Instagram" }.take(70)}_frame.jpg",
                "image/jpeg")
            DownloadEntity(
                id = UUID.randomUUID().toString(), providerId = item.providerId,
                originalName = published.fileName, mediaType = MediaType.PHOTO,
                state = DownloadState.COMPLETED, savedUri = published.uri.toString(),
                sizeBytes = requireNotNull(frame).length(),
                createdAtEpochMillis = System.currentTimeMillis(),
                sourcePageUrl = item.sourcePageUrl, previewUrl = item.previewUrl,
            ).also { history.saveDerived(it,"Сохранение кадра из предпросмотра видео") }
        } finally {
            frame?.delete()
            video.delete()
        }
    }

    suspend fun publishEditedAudioFile(
        source: DownloadEntity,
        file: java.io.File,
        preferredName: String,
        title: String,
        artist: String,
        album: String,
    ): DownloadEntity {
        return musicPostProcessGate.withPermit {
            publishDerived(source, file, preferredName, MediaType.AUDIO, "audio/mpeg", title, artist, album,operation="Редактирование аудио")
        }
    }

    /**
     * In-place edit of an explicitly approved public MP3. Preserve the stable
     * MediaStore URI and Room download ID so favorites, playlists and grouping
     * keep pointing to the same track. A durable private backup is kept until
     * both the bytes and the DB update have been verified.
     *
     * Caller must have obtained any Android MediaStore write grant first.
     * Never fall back to delete-and-reinsert: that would lose references.
     */
    suspend fun replaceEditedAudioFile(
        source: DownloadEntity,
        file: java.io.File,
        title: String,
        artist: String,
        album: String,
        expectedSourceSha256:String?=null,
        expectedPrivacyEpoch:Long?=null,
        recognition:MusicRecognitionResult?=null,
    ): DownloadEntity = musicPostProcessGate.withPermit {
        folderVisibility.requireVisibleMember(source.id)
        requireMediaAccess(source)
        if(expectedPrivacyEpoch!=null)requirePublicLocalTrack(source,expectedPrivacyEpoch)
        require(com.domenota.medialoader.data.editor.AudioReplacePolicy.eligible(source)) {
            "Заменить можно только исходный MP3 в общей медиатеке. Сохраните копию."
        }
        require(file.isFile && file.length() > 0L) { "Новый MP3 пуст." }
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val target = com.domenota.medialoader.data.editor.AudioReplacePolicy.resolve(source, history.all())
            ?: throw java.io.IOException("Исходный трек не подтверждён или связан с несколькими записями.")
        val latest = target.row
        val uri = Uri.parse(requireNotNull(latest.savedUri))
        val privateKeys = privateMediaIds.first()
        check(PublicMediaIdentity.capture(appContext, uri.toString()).none(privateKeys::contains)) {
            "Файл связан с приватной медиатекой"
        }
        val oldListeningKeys=if(recognition!=null&&target.historyRow==null)
            ListeningHistoryPolicy.keys(latest,PublicMediaIdentity.capture(appContext,uri.toString())) else emptySet()
        val sourceMetadata = withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            val columns = arrayOf("_display_name", "mime_type", "_size", "title", "artist", "album")
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                check(cursor.moveToFirst()) { "Исходный MP3 недоступен" }
                check(cursor.getString(0).endsWith(".mp3", true) && cursor.getString(1) == "audio/mpeg" &&
                    cursor.getLong(2) > 0) { "Исходный MP3 не подтверждён" }
                listOf(cursor.getString(3), cursor.getString(4), cursor.getString(5))
            } ?: throw java.io.IOException("Метаданные исходного MP3 недоступны")
        }
        fun tagsFromFile(): Pair<List<String>, Long?> = MediaMetadataRetriever().let { retriever ->
            try {
                retriever.setDataSource(file.absolutePath)
                listOf(MediaMetadataRetriever.METADATA_KEY_TITLE, MediaMetadataRetriever.METADATA_KEY_ARTIST,
                    MediaMetadataRetriever.METADATA_KEY_ALBUM).map { retriever.extractMetadata(it).orEmpty() } to
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally { retriever.release() }
        }
        val (writtenTags, newDuration) = withContext(Dispatchers.IO) { tagsFromFile() }
        val expectedTags = listOf(title.trim(), artist.trim(), album.trim())
        check(writtenTags == expectedTags) { "Проверка ID3 нового MP3 не прошла" }
        check(newDuration != null && newDuration > 0) { "Длительность нового MP3 не подтверждена" }
        val recoveryDir = java.io.File(appContext.filesDir, "audio-replacement-recovery")
        if (!recoveryDir.exists() && !recoveryDir.mkdirs())
            throw java.io.IOException("Нет места для защитной копии.")
        val key = latest.id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(90)
        val backup = java.io.File(recoveryDir, "$key.original.mp3")
        val journal = java.io.File(recoveryDir, "$key.pending")
        if (backup.exists() || journal.exists())
            throw java.io.IOException(
                "Обнаружена незавершённая предыдущая замена. " +
                "Нельзя перезаписывать трек до восстановления резервной копии.")
        withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            fun sha256(stream: java.io.InputStream): String {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                stream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) }
            }
            fun writeSource(staged: java.io.File, onOpened: () -> Unit = {}) {
                val descriptor = resolver.openFileDescriptor(uri, "rwt")
                    ?: throw java.io.IOException("Android не предоставил доступ к записи.")
                onOpened()
                android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                    staged.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
                    output.fd.sync()
                }
            }
            try {
                resolver.openInputStream(uri)?.use { input ->
                    backup.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                } ?: throw java.io.IOException("Исходный MP3 недоступен для копирования.")
                if (backup.length() <= 0L)
                    throw java.io.IOException("Резервная копия исходного MP3 пуста.")
                val originalSha = sha256(backup.inputStream())
                check(expectedSourceSha256==null||expectedSourceSha256==originalSha){"Файл изменился после распознавания"}
                val outputSha = sha256(file.inputStream())
                journal.writeText("id=${latest.id}\nuri=$uri\nsha256=$originalSha\n")
                // Critical byte replacement and history update must finish
                // together even if the user navigates away during export.
                withContext(NonCancellable) {
                    var writingStarted = false
                    var playbackSafe = true
                    var playback: com.domenota.medialoader.data.playback.AudioPlaybackService.Companion.ReplacementPlayback? = null
                    var committed: DownloadEntity? = null
                    try {
                        playback = com.domenota.medialoader.data.playback.AudioPlaybackService.suspendForReplacement(uri.toString())
                        check(resolver.openInputStream(uri)?.let(::sha256) == originalSha) { "Исходный MP3 изменился" }
                        writeSource(file) { writingStarted = true; playbackSafe = false }
                        val writtenSha = resolver.openInputStream(uri)?.let(::sha256)
                            ?: throw java.io.IOException("Нет доступа для проверки MP3.")
                        if (writtenSha != outputSha)
                            throw java.io.IOException("Проверка MP3 после записи не прошла.")
                        val changed = latest.copy(sizeBytes = file.length(), durationMs = newDuration,
                            recognizedTitle = expectedTags[0], recognizedArtist = expectedTags[1], recognizedAlbum = expectedTags[2],
                            sourceAudioTitle = expectedTags[0], sourceAudioArtist = expectedTags[1],
                            recognitionTrackId=recognition?.trackId?:latest.recognitionTrackId,
                            recognitionSource=recognition?.source?.name?:latest.recognitionSource,
                            recognitionArtworkUrl=recognition?.artworkUrl?:latest.recognitionArtworkUrl)
                        val meta = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Audio.Media.TITLE, title)
                            put(android.provider.MediaStore.Audio.Media.ARTIST, artist)
                            put(android.provider.MediaStore.Audio.Media.ALBUM, album)
                        }
                        // Device-only rows have no Room metadata. Re-read their actual ID3
                        // on subsequent scans if MediaStore does not immediately update.
                        com.domenota.medialoader.data.library.AudioEditedTags.mark(appContext, uri.toString())
                        val providerUpdated = runCatching {
                            resolver.update(uri, meta, null, null)
                            resolver.query(uri, arrayOf("title", "artist", "album"), null, null, null)?.use { c ->
                                c.moveToFirst() && listOf(0, 1, 2).all { i ->
                                    expectedTags[i].isBlank() || c.getString(i) == expectedTags[i]
                                }
                            } == true
                        }.getOrDefault(false)
                        if (!providerUpdated) AppLog.w("AudioReplace", "MediaStore metadata not confirmed; verified ID3 and history retained")
                        target.historyRow?.let { old ->
                            historyDb.withTransaction {
                                check(historyDb.downloadDao().byId(old.id) == old) { "История трека изменилась" }
                                check(historyDb.downloadDao().updateEditedAudioWhenCurrent(old.id,
                                    requireNotNull(old.savedUri), file.length(), newDuration, expectedTags[0], expectedTags[1], expectedTags[2]) == 1)
                                if(recognition!=null)check(historyDb.downloadDao().updateRecognitionProvenanceWhenCurrent(old.id,
                                    requireNotNull(old.savedUri),recognition.trackId,recognition.source.name,recognition.artworkUrl)==1)
                                historyDb.organizationDao().insertOperation(com.domenota.medialoader.core.database.MediaOperationEntity(
                                    UUID.randomUUID().toString(),old.id,if(recognition!=null)"Распознавание трека" else "Редактирование исходного аудио",System.currentTimeMillis()))
                            }
                        }
                        if(oldListeningKeys.isNotEmpty()){
                            val newKeys=ListeningHistoryPolicy.keys(changed,PublicMediaIdentity.capture(appContext,uri.toString()))
                            ListeningHistoryStore.get(appContext).relinkVerifiedEdit(oldListeningKeys,newKeys)
                        }
                        committed = changed
                        playbackSafe = true
                        // Cache and playback refresh must not roll back a committed file/DB transaction.
                        runCatching { com.domenota.medialoader.ui.components.invalidateAudioWaveform(appContext, uri) }
                        runCatching { storage.invalidateAudioThumbnail(uri.toString()) }
                        runCatching { resolver.notifyChange(uri, null) }
                        backup.delete()
                        journal.delete()
                        changed
                    } catch (error: Throwable) {
                        if (writingStarted) {
                            try {
                                writeSource(backup)
                                val restoredSha = resolver.openInputStream(uri)?.let(::sha256)
                                if (restoredSha != originalSha)
                                    throw java.io.IOException("Контрольная сумма восстановления не совпала.")
                                runCatching {
                                    val oldMetadata = android.content.ContentValues().apply {
                                        put("title", sourceMetadata[0]); put("artist", sourceMetadata[1]); put("album", sourceMetadata[2])
                                    }
                                    resolver.update(uri, oldMetadata, null, null)
                                    resolver.notifyChange(uri, null)
                                }
                                playbackSafe = true
                                backup.delete()
                                journal.delete()
                            } catch (restoreError: Throwable) {
                                val failure = java.io.IOException(
                                    "Запись не удалась и восстановление требует внимания. " +
                                    "Защитная копия сохранена в приложении; не удаляйте ML.",
                                    error,
                                )
                                failure.addSuppressed(restoreError)
                                throw failure
                            }
                        } else {
                            backup.delete()
                            journal.delete()
                        }
                        throw error
                    } finally {
                        if (playbackSafe) runCatching { com.domenota.medialoader.data.playback.AudioPlaybackService.finishReplacement(
                            uri.toString(), committed, playback) }.onFailure {
                            AppLog.w("AudioReplace", "Playback refresh deferred: ${it.javaClass.simpleName}")
                        }
                    }
                }
            } catch (error: Throwable) {
                if (!journal.exists()) backup.delete()
                throw error
            }
        }
    }

    suspend fun downloadById(id: String): DownloadEntity? = history.byId(id)

    /** Index a file already published by the separate VK community queue in normal history. */
    suspend fun recordVkCommunityImage(
        jobId: String, photoKey: String, postKey: String,
        fileName: String, savedUri: String, sizeBytes: Long,
    ) {
        history.recordPublishedDownload(DownloadEntity(
            id = "vk-community-$jobId-$photoKey",
            providerId = "vk",
            originalName = fileName,
            mediaType = MediaType.PHOTO,
            state = DownloadState.COMPLETED,
            savedUri = savedUri,
            sizeBytes = sizeBytes,
            createdAtEpochMillis = System.currentTimeMillis(),
            sourcePageUrl = "https://vk.com/wall${postKey.replace(':', '_')}",
            groupId = "vk-community-$jobId",
        ),System.currentTimeMillis())
    }
    suspend fun cancelQueuedDownload(id: String) {
        history.byId(id)?.let(::requireMediaAccess)
        queue.cancelQueued(id)
    }

    /** A source switch only clears waiting searches/downloads from the old source. */
    suspend fun onMusicSourceChanged(previous: FullSongSource, current: FullSongSource): Int {
        val providerId = MusicSourcePolicy.queuedProviderToCancel(previous, current) ?: return 0
        return queue.cancelQueuedForProvider(
            providerId,
            "Источник поиска изменён до начала загрузки.",
        )
    }

    suspend fun findDownloaded(item: MediaItem): DownloadEntity? {
        val stableKey = BulkIdentity.key(item)
        val candidates = history.all().filter { row ->
            row.state == DownloadState.COMPLETED && !row.hidden && !row.isPrivate &&
                row.providerId == item.providerId &&
                row.mediaType == item.type &&
                row.savedUri != null &&
                if (item.providerId == InstagramProvider.ID) {
                    row.bulkMediaKey == stableKey ||
                        (row.bulkMediaKey == null && row.sourceUrl == item.downloadUrl)
                } else {
                    row.bulkMediaKey == stableKey ||
                        (row.bulkMediaKey == null &&
                            row.sourcePageUrl == item.sourcePageUrl &&
                            row.formatSelector == item.formatSelector)
                }
        }
        for (row in candidates) {
            val present = withContext(Dispatchers.IO) {
                savedFileStatus(row.savedUri) == SavedFileStatus.PRESENT
            }
            if (present) return row
        }
        return null
    }

    suspend fun alreadyDownloaded(item: MediaItem): Boolean = findDownloaded(item) != null

    suspend fun cancel(id: String) { history.byId(id)?.let(::requireMediaAccess); queue.cancel(id) }

    /** Read-only availability check. Call from an IO dispatcher for many history rows. */
    fun savedFileStatus(savedUri: String?): SavedFileStatus =
        SavedFilePresence.check(appContext, savedUri)

    suspend fun rename(id: String, input: String) = musicPostProcessGate.withPermit {
        folderVisibility.requireVisibleMember(id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        AppLog.verbose("History", "Rename requested · id=$id")
        val item = history.byId(id) ?: return@withPermit
        requireMediaAccess(item)
        if (item.isPrivate) {
            history.save(item.copy(originalName = StorageNaming.customName(input, item.originalName)))
            return@withPermit
        }
        require(item.state == DownloadState.COMPLETED && !item.hidden)
        val uri = item.savedUri ?: throw IllegalStateException("Файл отсутствует")
        when (withContext(Dispatchers.IO) { savedFileStatus(uri) }) {
            SavedFileStatus.MISSING -> throw IllegalStateException("Файл отсутствует на устройстве")
            SavedFileStatus.INACCESSIBLE, SavedFileStatus.UNCHECKED ->
                throw IllegalStateException("Нет доступа к файлу")
            SavedFileStatus.PRESENT -> Unit
        }
        val desired = StorageNaming.customName(input, item.originalName)
        if (desired == item.originalName) return@withPermit
        val taken = storage.existingNames() + history.reservedNames()
        require(desired !in taken) { "Имя занято" }
        val newUri = storage.renameDownload(uri, desired)
            ?: throw IllegalStateException("Переименование не удалось")
        history.save(item.copy(originalName = desired, savedUri = newUri))
        AppLog.i("History", "Rename completed · id=$id")
    }
    suspend fun hide(id: String, completedOnly: Boolean = false) = musicPostProcessGate.withPermit {
        folderVisibility.requireVisibleMember(id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        AppLog.verbose("Trash", "Move requested · id=$id")
        val item = history.byId(id) ?: return@withPermit
        if (item.hidden) return@withPermit // Idempotent retry after interruption of a batch.
        requireMediaAccess(item)
        require(!item.isPrivate) { "Удалите файл через приватный раздел" }
        require(!completedOnly || item.state == DownloadState.COMPLETED) { "Действие доступно только для завершённых файлов" }
        if (item.state == DownloadState.QUEUED || item.state == DownloadState.RUNNING) return@withPermit
        if (item.state == DownloadState.COMPLETED) {
            when (withContext(Dispatchers.IO) { savedFileStatus(item.savedUri) }) {
                SavedFileStatus.MISSING -> {
                    // No bytes to move. Remove only this stale history record.
                    // Do not put an unrestorable phantom into the trash.
                    history.deleteMissingHistoryRow(id)
                    AppLog.i("History", "Deleted missing-file history record · id=$id · provider=${item.providerId}")
                    return@withPermit
                }
                SavedFileStatus.INACCESSIBLE, SavedFileStatus.UNCHECKED ->
                    throw IllegalStateException("Нет доступа к файлу; запись сохранена")
                SavedFileStatus.PRESENT -> storage.moveToTrash(id, item.savedUri!!)
            }
        }
        history.save(item.copy(hidden = true, savedUri = null))
        AppLog.i("Trash", "Move completed · id=$id")
    }

    /** Duplicate cleanup must not silently convert missing media into a successful trash operation. */
    internal suspend fun trashVerifiedDuplicate(id: String, expectedUri: String) = trashVerifiedLibraryMedia(id, expectedUri, setOf(MediaType.AUDIO))
    internal suspend fun trashVerifiedAlbumMedia(id: String, expectedUri: String) = trashVerifiedLibraryMedia(id, expectedUri, setOf(MediaType.PHOTO, MediaType.VIDEO))
    private suspend fun trashVerifiedLibraryMedia(id: String, expectedUri: String, types: Set<MediaType>) = musicPostProcessGate.withPermit {
        folderVisibility.requireVisibleMember(id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val item = history.byId(id) ?: error("Запись отсутствует")
        requireMediaAccess(item)
        check(!item.hidden && !item.isPrivate && item.state == DownloadState.COMPLETED &&
            item.mediaType in types && item.savedUri == expectedUri) { "Запись изменилась" }
        check(withContext(Dispatchers.IO) { savedFileStatus(expectedUri) } == SavedFileStatus.PRESENT) { "Файл недоступен" }
        if(item.mediaType==MediaType.AUDIO)check(!withContext(Dispatchers.Main.immediate){
            com.domenota.medialoader.data.playback.AudioPlaybackService.isCurrentPublicUri(expectedUri)
        }){"Текущий трек защищён"}
        withContext(NonCancellable){
            storage.moveToTrash(id, expectedUri)
            check(storage.hasTrashed(id)) { "Копия в корзине не подтверждена" }
            history.save(item.copy(hidden = true, savedUri = null))
        }
        AppLog.i("Trash", "Verified move completed")
    }

    /** Gallery-only deletion: never stage bytes or metadata in either trash. */
    suspend fun deleteLibraryFilePermanently(id: String) = musicPostProcessGate.withPermit {
        folderVisibility.requireVisibleMember(id)
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val item = history.byId(id) ?: return@withPermit
        requireMediaAccess(item)
        require(!item.isPrivate && !item.hidden && item.state == DownloadState.COMPLETED) {
            "Действие доступно только для завершённых файлов галереи"
        }
        permanentlyDeleteSavedMedia(
            status = withContext(Dispatchers.IO) { savedFileStatus(item.savedUri) },
            deleteFile = { storage.deleteDownloadPermanently(requireNotNull(item.savedUri)) },
            deleteRecord = { history.deleteMissingHistoryRow(id) },
        )
        AppLog.i("Gallery", "Permanently deleted · id=$id")
    }

    suspend fun restoreHidden(ids: Set<String>) {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        AppLog.i("Trash", "Restore requested · count=${ids.size}")
        history.all().filter { !it.isPrivate && it.hidden && it.id in ids }.forEach { item ->
            if (item.state == DownloadState.COMPLETED) {
                if (storage.hasTrashed(item.id)) {
                    val mime = when (item.mediaType) {
                        MediaType.PHOTO -> "image/jpeg"
                        MediaType.VIDEO -> "video/mp4"
                        MediaType.AUDIO -> if (item.originalName.endsWith(".m4a", true)) "audio/mp4" else "audio/mpeg"
                    }
                    val (name, uri) = storage.restoreFromTrash(item.id, item.originalName, mime)
                    history.save(item.copy(originalName = name, savedUri = uri, hidden = false))
                    AppLog.i("Trash", "Restored · id=${item.id}")
                    if (!storage.discardTrashed(item.id)) {
                        AppLog.w("Trash", "Restored file, but old private copy cleanup failed · id=${item.id}")
                    }
                }
            } else history.save(item.copy(hidden = false))
        }
    }

    /**
     * A trash item must remain recoverable when its private file cannot be deleted.
     * Delete the database row only AFTER successfully removing the private bytes.
     * Failed rows stay visible, so retries and diagnosis remain possible.
     */
    suspend fun removeHidden(ids: Set<String>): Int {
        var removed = 0
        var failed = 0
        val candidates = history.all().filter { !it.isPrivate && it.hidden && it.id in ids }
        AppLog.i("Trash", "Permanent deletion started · items=${candidates.size}")
        candidates.forEach { row ->
            try {
                val hasBytes = storage.hasTrashed(row.id)
                if (hasBytes && !storage.discardTrashed(row.id)) {
                    failed++
                    AppLog.w("Trash", "Physical delete failed; entry preserved · id=${row.id}")
                    return@forEach
                }
                if (!hasBytes && row.state == DownloadState.COMPLETED) {
                    failed++
                    AppLog.w("Trash", "Completed entry has no private file; entry preserved · id=${row.id}")
                    return@forEach
                }
                history.deleteHidden(row.id)
                removed++
                AppLog.i("Trash", "Permanently removed · id=${row.id}")
            } catch (error: Exception) {
                failed++
                AppLog.w("Trash", "Deletion failed; metadata retained · id=${row.id}", error)
            }
        }
        AppLog.i("Trash", "Permanent deletion ended · removed=$removed · failed=$failed")
        if (failed > 0) throw java.io.IOException("Не удалось удалить ${RussianQuantity.FILE.count(failed)}. Остальные записи сохранены.")
        return removed
    }

    suspend fun clearHidden() {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        removeHidden(history.all().filter { !it.isPrivate && it.hidden }.mapTo(mutableSetOf()) { it.id })
    }

    /** History cleanup must never remove trash records or physically stored files. */
    suspend fun clearHistory() {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val affected = history.all().count {
            !it.isPrivate && !it.hidden && (it.state == DownloadState.COMPLETED ||
                it.state == DownloadState.FAILED || it.state == DownloadState.CANCELLED)
        }
        AppLog.i("History", "History-only cleanup started · entries=$affected")
        history.clearHistory()
        AppLog.ok("History", "History-only cleanup completed · entries=$affected; trashUntouched=true")
    }
    suspend fun retry(id: String) {
        com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
        val previous = history.byId(id) ?: return
        requireMediaAccess(previous)
        require(!previous.isPrivate)
        if (previous.sourceUrl == null) return
        if (com.domenota.medialoader.data.download.DownloadNetworkWait.from(previous.state, previous.errorMessage) ==
            com.domenota.medialoader.data.download.DownloadNetworkWait.WIFI) {
            ActiveDownloadService.start(appContext)
            queue.downloadNow(id)
            return
        }
        if (previous.state != com.domenota.medialoader.core.model.DownloadState.FAILED &&
            previous.state != com.domenota.medialoader.core.model.DownloadState.CANCELLED) return
        ActiveDownloadService.start(appContext)
        queue.retry(previous)
    }

    private suspend fun persistDuration(id: String, savedUri: String?) {
        if (savedUri.isNullOrBlank()) return
        withContext(Dispatchers.IO) {
            val current = history.byId(id) ?: return@withContext
            if (!MusicDurationBackfillPolicy.eligible(current) || current.savedUri != savedUri) return@withContext
            val duration = mediaDurationMs(savedUri) ?: return@withContext
            history.fillMissingDurationWhenCurrent(id, savedUri, duration)
        }
    }

    private fun mediaDurationMs(savedUri: String?): Long? {
        if (savedUri.isNullOrBlank()) return null
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(appContext, Uri.parse(savedUri))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    companion object {
        private const val MAX_RECOGNITION_SAMPLE_BYTES = 200L * 1024 * 1024

        @Volatile private var instance: MediaRepository? = null

        fun get(context: Context): MediaRepository = instance ?: synchronized(this) {
            instance ?: MediaRepository(context).also { instance = it }
        }
    }
}
