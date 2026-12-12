package com.domenota.medialoader.data.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import com.domenota.medialoader.data.MediaRepository
import com.domenota.medialoader.data.privatevault.PrivateAccessManager

/** Owns audio playback so music can continue after the viewer leaves the foreground. */
@androidx.annotation.OptIn(UnstableApi::class)
class AudioPlaybackService : MediaSessionService() {
    companion object {
        private var liveSession: MediaSession? = null
        private var liveTimer: MusicStopTimer? = null
        private var folderVisibilityPrivateIds: Set<String>? = null
        private val timerFallback = kotlinx.coroutines.flow.MutableStateFlow(MusicStopStatus())
        internal fun timerState(): kotlinx.coroutines.flow.StateFlow<MusicStopStatus> = liveTimer?.state ?: timerFallback
        internal fun startStopTimer(request: MusicStopRequest): Boolean = liveTimer?.start(request) == true
        internal fun cancelStopTimer() { liveTimer?.cancel() }
        private fun stopGeneration() = liveTimer?.stopGeneration ?: 0L

        /** Comparison uses a separate local player, leaving the service queue and position untouched. */
        internal data class ComparisonPlayback(val player: Player, val ids: List<String>, val index: Int, val position: Long, val wasPlaying: Boolean, val timerGeneration: Long)
        internal fun pauseForComparison(): ComparisonPlayback? {
            val p = liveSession?.player ?: return null
            if (p.currentMediaItem == null) return null
            check(p.currentMediaItem?.mediaMetadata?.extras?.getBoolean("private_media") != true) { "Сначала завершите приватное воспроизведение" }
            return ComparisonPlayback(p, (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }, p.currentMediaItemIndex, p.currentPosition, p.playWhenReady, stopGeneration()).also { p.pause() }
        }
        internal fun finishComparison(saved: ComparisonPlayback?) {
            val p = liveSession?.player ?: return
            if (saved != null && saved.player === p && saved.wasPlaying && saved.timerGeneration == stopGeneration() && !p.playWhenReady &&
                p.currentMediaItemIndex == saved.index && (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId } == saved.ids &&
                kotlin.math.abs(p.currentPosition - saved.position) < 1000L) p.play()
        }
        /** The actual service item, not a potentially stale Activity projection. */
        internal fun isCurrentPublicUri(uri:String):Boolean=liveSession?.player?.currentMediaItem?.let{
            AudioPlaybackMetadata.matchesPublicUri(it,uri)
        }==true
        /** Execute on the service player, not a controller's optimistic timeline. */
        internal fun reorderSource(sourceId:String,desired:List<Pair<String,String>>,permit:AudioQueueReadPermit?):Boolean =
            liveSession?.player?.let{AudioQueuePlayback.reorderSource(it,sourceId,desired,permit)}?:true

        /** Shuffle priority must be applied to the real ExoPlayer, not the
         * controller's physical playlist order or its optimistic timeline. */
        internal fun enqueueShuffledNext(item: androidx.media3.common.MediaItem, permit: AudioQueueReadPermit?): Boolean? {
            val player = liveSession?.player as? MusicPreviousPlayer ?: return false
            return player.enqueueShuffledNext(item, permit)
        }

        /** Membership-only operation: never touches a file or a playlist record. */
        internal fun removeArchivedFromQueue(uris: List<String>) = removeTrashedFromQueue(uris)

        internal fun removeTrashedFromQueue(uris: List<String>) {
            val p = liveSession?.player ?: return
            for (index in p.mediaItemCount - 1 downTo 0) {
                val item = p.getMediaItemAt(index)
                if (uris.any { AudioPlaybackMetadata.matchesPublicUri(item,it) }) p.removeMediaItem(index)
            }
        }

        internal suspend fun excludeFolderVisibilityMembers(context: android.content.Context, affected: Set<String>): Unit =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                val player = liveSession?.player ?: return@withContext
                val items = FolderVisibilityPlaybackSafety.snapshot(player)
                val proof = FolderVisibilityPlaybackSafety.prove(context, items)
                val currentPlayer = liveSession?.player
                check(currentPlayer == null || currentPlayer === player) { "Плеер изменился во время проверки переноса" }
                if (currentPlayer === player)
                    FolderVisibilityPlaybackSafety.removeAffected(player, affected, items, proof,
                        FolderVisibilityPlaybackSafety.currentPrivacyWithRead(context, com.domenota.medialoader.core.model.MediaType.AUDIO, folderVisibilityPrivateIds))
            }

        internal data class ReplacementPlayback(val player: Player, val mediaId: String,
            val position: Long, val playWhenReady: Boolean, val timerGeneration: Long)

        internal suspend fun suspendForReplacement(uri: String): ReplacementPlayback? =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                val player = liveSession?.player ?: return@withContext null
                val current = player.currentMediaItem ?: return@withContext null
                if (!AudioPlaybackMetadata.matchesPublicUri(current, uri)) return@withContext null
                ReplacementPlayback(player, current.mediaId, player.currentPosition.coerceAtLeast(0),
                    player.playWhenReady, stopGeneration()).also { player.pause(); player.stop() }
            }

        internal suspend fun finishReplacement(uri: String, revised: com.domenota.medialoader.core.database.DownloadEntity?,
            suspended: ReplacementPlayback?) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                val player = liveSession?.player ?: return@withContext
                if (revised != null) {
                    // Capture only MediaItem references on the player looper. URI matching,
                    // metadata copying and allocation belong to the worker. Never apply an
                    // index from a superseded timeline.
                    while (liveSession?.player === player) {
                        val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
                        val changes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            com.domenota.medialoader.core.logging.DetailedPerformance.measure(com.domenota.medialoader.core.logging.PerfWork.AUDIO_METADATA_REFRESH) {
                                items.mapIndexedNotNull { index,item ->
                                    if (AudioPlaybackMetadata.matchesPublicUri(item, uri)) {
                                        val next=AudioPlaybackMetadata.revisedItem(item,revised)
                                        if(next!==item) index to next else null
                                    } else null
                                }
                            }
                        }
                        if(liveSession?.player !== player) return@withContext
                        if(player.mediaItemCount!=items.size || items.indices.any{!AudioQueuePlayback.sameQueueItem(player.getMediaItemAt(it),items[it])}) continue
                        for((index,next) in changes) {
                            // Listener callbacks may synchronously alter the timeline.
                            if(index<player.mediaItemCount && AudioQueuePlayback.sameQueueItem(player.getMediaItemAt(index),items[index])) player.replaceMediaItem(index,next)
                        }
                        break
                    }
                }
                if (suspended != null && player === suspended.player &&
                    player.currentMediaItem?.mediaId == suspended.mediaId &&
                    player.currentMediaItem?.let { AudioPlaybackMetadata.matchesPublicUri(it, uri) } == true) {
                    val limit = revised?.durationMs?.takeIf { it>0L } ?: Long.MAX_VALUE
                    player.seekTo(suspended.position.coerceAtMost(limit))
                    player.prepare()
                    player.playWhenReady = suspended.playWhenReady && suspended.timerGeneration == stopGeneration()
                }
            }

        internal suspend fun requireNoLegacyQueueUri(oldUri: String, newUri: String) =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                val player = liveSession?.player ?: return@withContext
                for (index in 0 until player.mediaItemCount) {
                    val item = player.getMediaItemAt(index)
                    val actual = item.mediaMetadata.extras?.getString(AudioPlaybackMetadata.PUBLIC_URI)
                        ?: item.localConfiguration?.uri?.toString()
                    check(actual != oldUri || actual == newUri) { "В очереди воспроизведения осталась старая ссылка" }
                }
            }

        /** Runs against the service player itself; a controller may expose optimistic state. */
        internal suspend fun clearHistoricalPlayback(): Unit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            check(com.domenota.medialoader.data.storage.HistoricalRecoverySignals.isRunning.value)
            liveSession?.player?.let { player ->
                player.pause()
                player.stop()
                player.clearMediaItems()
                check(player.mediaItemCount == 0 && !player.isPlaying && player.playbackState == Player.STATE_IDLE) {
                    "Не удалось остановить воспроизведение перед восстановлением файлов"
                }
            }
            Unit
        }
    }

    private var mediaSession: MediaSession? = null
    private var listeningRecorder: ListeningRecorder? = null
    private var resumeRecorder: ResumeQueueRecorder? = null
    private var crossfade: MusicCrossfade? = null
    private var loudness: MusicLoudness? = null
    private val privateScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val equalizer = EqualizerAudioProcessor()
        val equalizerSettings = EqualizerSettingsRepository.get(this)
        val player = ExoPlayer.Builder(this, EqualizerRenderersFactory(this, equalizer))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setMaxSeekToPreviousPositionMs(PreviousTrackPolicy.RESTART_THRESHOLD_MS)
            .build()

        val playbackModes = getSharedPreferences("audio_playback_modes", MODE_PRIVATE)
        player.shuffleModeEnabled = playbackModes.getBoolean("shuffle", false)
        player.repeatMode = playbackModes.getInt("repeat", Player.REPEAT_MODE_OFF).let {
            if (it in setOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_ALL)) it else Player.REPEAT_MODE_OFF
        }
        player.addListener(object : Player.Listener {
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                playbackModes.edit().putBoolean("shuffle", shuffleModeEnabled).apply()
            }
            override fun onRepeatModeChanged(repeatMode: Int) {
                playbackModes.edit().putInt("repeat", repeatMode).apply()
            }
        })

        fun refreshEqualizer() {
            val track = EqualizerTrack.fromMediaItem(player.currentMediaItem)
            // Always select against the latest repository snapshot on the service main
            // thread. Transition callbacks cannot carry a previous track's settings.
            equalizer.updateSettings(equalizerSettings.state.value.effective(track))
            EqualizerPlaybackTrack.update(track)
        }
        privateScope.launch { equalizerSettings.state.collect { refreshEqualizer() } }

        mediaSession = MediaSession.Builder(this, MusicPreviousPlayer(player))
            .setSessionActivity(CurrentPlayerRequest.pendingIntent(this)).build()
        folderVisibilityPrivateIds = null
        liveSession = mediaSession
        liveTimer = MusicStopTimer(player,privateScope).also { it.attach() }
        val access = PrivateAccessManager.get(this)
        var privateIds: Set<String> = emptySet()
        var privateReady = false
        var guarding = false
        var guardedTimeline:androidx.media3.common.Timeline?=null
        var guardedUnlocked:Boolean?=null
        var guardedIds:Set<String>?=null
        fun guardPrivate(force:Boolean=false) {
            if (guarding) return
            val unlocked=access.state.value.unlocked
            // An unchanged immutable Media3 timeline and unchanged access guard
            // need only the current-item check, not another full alias scan.
            if(!force && guardedTimeline===player.currentTimeline && guardedUnlocked==unlocked && guardedIds==privateIds &&
                !PrivatePlaybackPolicy.blocked(player.currentMediaItem,unlocked,privateIds)) return
            guarding = true
            try {
                PrivatePlaybackPolicy.protect(player,unlocked,privateIds)
                guardedTimeline=player.currentTimeline;guardedUnlocked=unlocked;guardedIds=privateIds
            } finally { guarding = false }
        }
        val allowPublic: (androidx.media3.common.MediaItem)->Boolean = { item ->
            privateReady && !PrivatePlaybackPolicy.isPrivate(item) && item.mediaId !in privateIds &&
                (privateIds.isEmpty() || item.mediaMetadata.extras?.getStringArrayList(PublicMediaIdentity.EXTRA_KEYS).orEmpty().none(privateIds::contains)) &&
                item.mediaMetadata.extras?.getString(AudioPlaybackMetadata.PUBLIC_URI)?.let { uri ->
                    privateIds.isEmpty() || PublicMediaIdentity.uriKeys(uri).none(privateIds::contains)
                } == true
        }
        val listening=ListeningRecorder(this,player,privateScope,ListeningHistoryStore.get(this),allowPublic)
        listeningRecorder = listening
        listening.attach()
        val resume=ResumeQueueRecorder(player,privateScope,ResumeQueueStore.get(this),PublicListeningIdentity(this, { PublicListeningIdentity.Access(privateReady, privateIds) }, allowPublic))
        resumeRecorder=resume;resume.attach()
        privateScope.launch {
            combine(access.state, MediaRepository.get(this@AudioPlaybackService).privateMediaIds) { state, ids -> state to ids }
                .collect { (_, ids) -> privateIds = ids; folderVisibilityPrivateIds = ids; privateReady = true; crossfade?.recheckAccess(); guardPrivate(force=true); loudness?.invalidateAccess(); listening.refresh(); resume.refresh() }
        }
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                com.domenota.medialoader.core.logging.AppLog.w("Audio", "Playback failed · code=${error.errorCodeName} · cause=${error.cause?.javaClass?.simpleName.orEmpty()}")
            }
            override fun onTimelineChanged(timeline:androidx.media3.common.Timeline,reason:Int) { guardPrivate(force=true) }
            override fun onMediaMetadataChanged(mediaMetadata:androidx.media3.common.MediaMetadata) { guardPrivate() }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                guardPrivate()
                refreshEqualizer()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                BackgroundMediaWork.setBusy("audio-playback", isPlaying)
            }
        })
        loudness = MusicLoudness(this, player, equalizer, privateScope, MusicLoudnessPreferences.get(this),
            allowPublic).also { it.attach() }
        crossfade = MusicCrossfade(this, player, privateScope, CrossfadePreferences.get(this), equalizerSettings,
            allowPublic, { item -> loudness?.gainFor(item) ?: 1.0 }) { item, remaining -> liveTimer?.allowsOverlap(item, remaining) == true }.also { it.attach() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        crossfade?.release(); crossfade = null
        loudness?.release(); loudness = null
        liveTimer?.release(); liveTimer = null
        resumeRecorder?.release(); resumeRecorder=null
        listeningRecorder?.release(); listeningRecorder = null
        privateScope.cancel()
        EqualizerPlaybackTrack.update(null)
        BackgroundMediaWork.setBusy("audio-playback", false)
        if (liveSession === mediaSession) liveSession = null
        mediaSession?.let { session ->
            session.player.release()
            session.release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
