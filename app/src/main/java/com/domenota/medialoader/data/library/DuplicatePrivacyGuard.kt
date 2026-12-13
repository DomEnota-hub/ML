package com.domenota.medialoader.data.library

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.asStateFlow

/** All public duplicate persistence shares this monitor with the private-move boundary. */
internal object DuplicatePrivacyGuard {
    val lock = Any()
    private val mutableChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val changes = mutableChanges.asStateFlow()
    private var epoch: DuplicatePrivacyEpoch? = null
    // Immutable read-only snapshot: Compose and media observers must never block on
    // shard IO held under the shared privacy monitor. Mutations publish fail-closed
    // identity state before any disk writes or heavy invalidation.
    private data class Snapshot(
        val generation: Long, val blockedIds: Set<String>, val aliases: Set<String>,
    ) {
        fun accepts(requestEpoch: Long, id: String, identities: Set<String>): Boolean =
            requestEpoch == generation && id !in blockedIds && identities.none { it in aliases }
    }
    @Volatile private var published: Snapshot? = null
    private fun publish(value: DuplicatePrivacyEpoch) {
        published = Snapshot(value.generation, value.blockedIdsSnapshot(), value.blockedAliasesSnapshot())
    }
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir,"duplicate-privacy-epoch"))
    private fun state(context: Context): DuplicatePrivacyEpoch {
        return epoch ?: DuplicatePrivacyEpoch(if (file(context).baseFile.exists()) runCatching { file(context).openRead().bufferedReader().use { it.readText().toLong() } }
            .getOrDefault(Long.MIN_VALUE) else 0).also { epoch = it; publish(it); mutableChanges.value = it.generation }
    }
    fun currentBlockedKeys(): Set<String> {
        val value = published ?: return synchronized(lock) { epoch?.blockedKeys().orEmpty() }
        return value.blockedIds + value.aliases
    }
    fun generation(context: Context): Long =
        (published ?: synchronized(lock) { state(context); requireNotNull(published) }).generation
    fun accepts(context: Context, generation: Long, id: String, identities: Set<String> = emptySet()): Boolean =
        (published ?: synchronized(lock) { state(context); requireNotNull(published) }).accepts(generation,id,identities)
    suspend fun revoke(context: Context, id: String, identities: Set<String> = emptySet()) = withContext(Dispatchers.IO + NonCancellable) {
        val started = android.os.SystemClock.elapsedRealtime()
        val diagnostic=com.domenota.medialoader.data.privatevault.privateDiagnosticSession
        val operation=diagnostic.newOperation("privacy")
        diagnostic.technical(operation,"WAIT_MONITOR","id=$id aliases=${identities.joinToString()}")
        fun stage(name:String)=diagnostic.technical(operation,name,"id=$id elapsedMs=${android.os.SystemClock.elapsedRealtime()-started}")
        var proofMs = 0L
        var epochMs = 0L
        var cacheMs = 0L
        var ocrMs = 0L
        var lyricsMs = 0L
        var reportMs = 0L
        synchronized(lock) {
            val acquired = android.os.SystemClock.elapsedRealtime()
            stage("PROOF_BEGIN")
            val state = state(context)
            // Full invalidation remains the default. Only a verified, idle,
            // unrelated move can keep completed and partial search reports.
            // This proof runs under the shared persistence lock, so no report
            // writer can change the material being classified.
            val keepUnrelatedReports = DuplicatePrivacyRetention.provenUnrelated(context,id,identities)
            stage("PROOF_END")
            val proofDone = android.os.SystemClock.elapsedRealtime()
            proofMs = proofDone - acquired
            if (keepUnrelatedReports) state.revokeUnrelated(id,identities)
            else state.revoke(id,identities)
            // Publish the block before any file I/O or expensive cache removal.
            publish(state)
            com.domenota.medialoader.core.logging.AppLog.i(
                "DuplicatePrivacy",
                if (keepUnrelatedReports) "PRIVATE_MOVE · unrelated reports retained"
                else "PRIVATE_MOVE · strict report invalidation",
            )
            if (!keepUnrelatedReports) {
                mutableChanges.value = state.generation
                val target = file(context); val stream = target.startWrite()
                try { stream.write(state.generation.toString().toByteArray()); target.finishWrite(stream) }
                catch (error: Throwable) { target.failWrite(stream); throw error }
            }
            stage("EPOCH_END")
            val epochDone = android.os.SystemClock.elapsedRealtime()
            epochMs = epochDone - proofDone
            // Computed caches may contain arbitrary media references even when
            // the saved results do not. Always clear them; never retain PCM.
            MusicComparisonFrames.clearForPrivacy(context)
            MusicPairResultCache.clearForPrivacy(context)
            MusicDuplicateScanner.clearForPrivacy(context)
            VisualDuplicateScanner.clearForPrivacy(context)
            stage("CACHE_END")
            val cachesDone = android.os.SystemClock.elapsedRealtime()
            cacheMs = cachesDone - epochDone
            GalleryOcrIndex.clearForPrivacy(context,id,identities)
            stage("OCR_END")
            val ocrDone = android.os.SystemClock.elapsedRealtime()
            ocrMs = ocrDone - cachesDone
            com.domenota.medialoader.data.recognition.TrackRecognitionCache.clearForPrivacy(context)
            com.domenota.medialoader.data.playback.LocalTrackLyrics.clearForPrivacy(context,id,identities)
            stage("LYRICS_RECOGNITION_END")
            val lyricsDone = android.os.SystemClock.elapsedRealtime()
            lyricsMs = lyricsDone - ocrDone
            if (!keepUnrelatedReports) {
                MusicDuplicateSessionStore.clearForPrivacy(context)
                DuplicateBackgroundScan.invalidateForPrivacy()
                VisualDuplicateSessionStore.clearForPrivacy(context)
                VisualDuplicateBackgroundScan.invalidateForPrivacy()
            }
            reportMs = android.os.SystemClock.elapsedRealtime() - lyricsDone
        }
        stage("REPORT_END")
        val projectionsStarted = android.os.SystemClock.elapsedRealtime()
        PersistentProjectionCache.clearAll(context)
        com.domenota.medialoader.data.playback.ListeningHistoryStore.get(context).clearDerivedProjections()
        context.stopService(Intent(context,MusicDuplicateScanService::class.java))
        context.stopService(Intent(context,VisualDuplicateScanService::class.java))
        val finished = android.os.SystemClock.elapsedRealtime()
        stage("PROJECTIONS_END")
        diagnostic.technical(operation,"TIMINGS","proofMs=$proofMs epochMs=$epochMs cacheMs=$cacheMs ocrMs=$ocrMs lyricsMs=$lyricsMs reportMs=$reportMs projectionMs=${finished-projectionsStarted} totalMs=${finished-started}")
        com.domenota.medialoader.core.logging.AppLog.i("DuplicatePrivacy",
            "PRIVATE_MOVE · timings proofMs=$proofMs epochMs=$epochMs cacheMs=$cacheMs ocrMs=$ocrMs lyricsMs=$lyricsMs reportMs=$reportMs projectionMs=${finished-projectionsStarted} totalMs=${finished-started}")
    }
    fun restored(context: Context, id: String) = synchronized(lock) {
        val current = state(context)
        current.restored(id)
        publish(current)
    }
}
