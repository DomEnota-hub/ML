package com.domenota.medialoader.data.library

import android.content.Context
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Membership references only. Unavailable tracks stay in the list until explicitly removed. */
data class PlaylistTrackLabel(val title: String, val artist: String? = null)

data class MediaPlaylist(val id: String, val name: String, val trackIds: List<String>,
    val trackReferences: Map<String, Set<String>> = emptyMap(),
    val trackLabels: Map<String, PlaylistTrackLabel> = emptyMap(),
    val dismissedUnavailableIds: Set<String> = emptySet()) {
    /** Dismissal follows membership, not a transient scan or notification timestamp. */
    fun undismissedUnavailable(ids: List<String>): List<String> =
        ids.filterNot { it in dismissedUnavailableIds }
    /** Historical display metadata is not an access permit or a playable locator.
     * Never disclose names for blocked entries or while the guard is unavailable. */
    fun unavailableLabel(trackId: String, blocked: Set<String>?,
        publicHistoryLabel: PlaylistTrackLabel? = null): PlaylistTrackLabel? {
        val known = trackReferences[trackId].orEmpty() + trackId
        if (blocked == null || known.any(blocked::contains) || trackId !in trackIds) return null
        trackLabels[trackId]?.let { return it }
        publicHistoryLabel?.let { return it }
        // Older playlists have no title snapshot. Only an unambiguous basename
        // from a public storage alias can serve as a last-known filename.
        val filenames = known.asSequence().filter { it.startsWith("file:/storage/") || it.startsWith("file:/sdcard/") }
            .filterNot { it.contains("/Android/data/", true) || it.contains("/Android/obb/", true) }
            .map { it.substringAfterLast('/').trim() }.filter { it.isNotBlank() }.distinct().toList()
        return filenames.singleOrNull()?.let { PlaylistTrackLabel(it.take(300)) }
    }
}

class PlaylistRepository(context: Context) {
    private val context = context.applicationContext
    private val state = MutableStateFlow<List<MediaPlaylist>>(emptyList())
    val playlists: StateFlow<List<MediaPlaylist>> = state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loaded = scope.async { storageMutex.withLock { state.value = read() } }
    private val preferences get() = context.getSharedPreferences("media_playlists", Context.MODE_PRIVATE)

    suspend fun awaitLoaded() { loaded.await() }

    private var validatedHistoricalSnapshot: String? = null

    internal suspend fun snapshotHistoricalMedia(): String = withContext(Dispatchers.IO) {
        loaded.await()
        storageMutex.withLock {
            val stored = preferences.getString("playlists", null)
            // Missing document is valid; an explicitly empty/corrupt document is not.
            if (stored != validatedHistoricalSnapshot || stored?.isEmpty() == true) {
                if(stored != null) decode(stored)
                validatedHistoricalSnapshot = stored?.takeIf { it.length <= 1_048_576 }
            }
            stored.orEmpty()
        }
    }

    internal suspend fun rebindHistoricalMedia(oldUri: String, newUri: String, downloadId: String,
        newName: String, newBytes: Long, oldAliases: Set<String>, newAliases: Set<String>,
        expectedSnapshot: String? = null): String = withContext(Dispatchers.IO) {
        require(newName.isNotBlank() && newBytes > 0L && oldUri != newUri)
        loaded.await()
        storageMutex.withLock {
            val raw = preferences.getString("playlists", null).orEmpty()
            check(expectedSnapshot == null || raw == expectedSnapshot) { "Плейлисты изменились во время восстановления" }
            val current = read()
            val previousKeys = oldAliases + oldUri + downloadId
            val allKeys = previousKeys + newAliases + newUri
            val updated = current.map { playlist ->
                val references = playlist.trackReferences.toMutableMap()
                playlist.trackIds.forEach { id ->
                    val known = references[id].orEmpty() + id
                    if (known.any(previousKeys::contains)) references[id] = known + allKeys
                }
                playlist.copy(trackReferences = references)
            }
            val result = if (updated == current) raw else encode(updated)
            if (result != raw && !preferences.edit().putString("playlists", result).commit())
                throw IOException("Не удалось сохранить ссылки плейлистов")
            state.value = updated
            result
        }
    }

    internal suspend fun restoreHistoricalMedia(expectedCurrent: String, previous: String) = withContext(Dispatchers.IO) {
        loaded.await()
        storageMutex.withLock {
            check(preferences.getString("playlists", null).orEmpty() == expectedCurrent) { "Плейлисты изменились после восстановления" }
            val editor = preferences.edit()
            if (previous.isEmpty()) editor.remove("playlists") else editor.putString("playlists", previous)
            if (!editor.commit()) throw IOException("Не удалось вернуть ссылки плейлистов")
            state.value = read()
        }
    }

    internal suspend fun reloadHistoricalMedia() = withContext(Dispatchers.IO) {
        loaded.await()
        storageMutex.withLock { state.value = read() }
    }

    suspend fun create(name: String): String {
        val validName = validatedName(name)
        val id = UUID.randomUUID().toString()
        mutate { it + MediaPlaylist(id, validName, emptyList()) }
        return id
    }

    /** Save a dynamic selection atomically; no empty playlist on partial failure. */
    suspend fun createFromTracks(name: String, ids: List<String>, aliases: Map<String,String>): String {
        val validName = validatedName(name)
        require(ids.isNotEmpty() && ids.all { it.isNotBlank() }) { "Нет треков для сохранения" }
        val id = UUID.randomUUID().toString()
        mutate { it + resolveReferences(MediaPlaylist(id,validName,emptyList()),aliases,ids) }
        return id
    }

    suspend fun rename(id: String, name: String) {
        val validName = validatedName(name)
        update(id) { it.copy(name = validName) }
    }

    suspend fun delete(id: String) { mutate { lists -> lists.filterNot { it.id == id } } }

    suspend fun addTracks(id: String, trackIds: List<String>) {
        require(trackIds.all { it.isNotBlank() }) { "Track IDs cannot be blank" }
        update(id) { it.copy(trackIds = (it.trackIds + trackIds).distinct()) }
    }

    suspend fun removeTrack(id: String, trackId: String) {
        require(trackId.isNotBlank()) { "Track ID cannot be blank" }
        update(id) { it.copy(trackIds = it.trackIds.filterNot { candidate -> candidate == trackId },
            trackReferences = it.trackReferences - trackId, trackLabels = it.trackLabels - trackId,
            dismissedUnavailableIds = it.dismissedUnavailableIds - trackId) }
    }

    /** Explicit acknowledgement only. Never called by catalogue refresh or startup. */
    suspend fun dismissUnavailableTracks(id: String, trackIds: Set<String>) {
        if (trackIds.isEmpty()) return
        update(id) { playlist ->
            val members = playlist.trackIds.toHashSet()
            // A canonical ID may change between tapping close and acquiring the
            // storage mutex. Match only a unique retained membership reference.
            val resolved = trackIds.mapNotNull { id ->
                if (id in members) id else playlist.trackReferences.entries
                    .filter { it.key in members && id in it.value }.singleOrNull()?.key
            }
            playlist.copy(dismissedUnavailableIds = playlist.dismissedUnavailableIds + resolved)
        }
    }

    /** Cache display metadata only for existing members observed in the admitted public playlist.
     * This never changes membership, aliases, or physical files. */
    suspend fun rememberTrackLabels(id: String, labels: Map<String, PlaylistTrackLabel>) {
        if (labels.isEmpty()) return
        mutate { lists -> lists.map { playlist ->
            if (playlist.id != id) playlist else {
                val members = playlist.trackIds.toHashSet()
                val known = labels.filterKeys { it in members }.mapNotNull { (key, label) ->
                    val title = label.title.trim().take(300)
                    if (title.isBlank()) null else key to PlaylistTrackLabel(title,
                        label.artist?.trim()?.take(300)?.takeIf { it.isNotBlank() })
                }.toMap()
                playlist.copy(trackLabels = playlist.trackLabels + known)
            }
        } }
    }

    suspend fun addTracksResolved(id: String, trackIds: List<String>, aliases: Map<String, String>) {
        require(trackIds.all { it.isNotBlank() }) { "Track IDs cannot be blank" }
        update(id) { playlist -> resolveReferences(playlist, aliases, trackIds) }
    }

    suspend fun reconcileAliases(aliases: Map<String, String>) {
        if (aliases.isEmpty()) return
        val references = aliases.entries.groupBy({ it.value }, { it.key })
        mutate { lists -> lists.map { playlist -> resolveReferences(playlist, aliases, referenceIndex = references) } }
    }

    /** Canonical IDs are UI keys, not replacements for the original file references. Keep
     * alternatives in the same atomic playlist document so history-only cleanup is harmless. */
    private fun resolveReferences(playlist: MediaPlaylist, aliases: Map<String, String>, added: List<String> = emptyList(),
        referenceIndex: Map<String, List<String>> = aliases.entries.groupBy({ it.value }, { it.key })): MediaPlaylist {
        val tracks = linkedSetOf<String>()
        val references = mutableMapOf<String, Set<String>>()
        val labels = mutableMapOf<String, PlaylistTrackLabel>()
        val dismissed = mutableSetOf<String>()
        (playlist.trackIds + added).forEach { id ->
            val previous = playlist.trackReferences[id].orEmpty() + id
            val resolved = aliases[id] ?: previous.firstNotNullOfOrNull { aliases[it] } ?: id
            tracks += resolved
            if (id in playlist.dismissedUnavailableIds) dismissed += resolved
            val known = previous + referenceIndex[resolved].orEmpty() + resolved + references[resolved].orEmpty()
            if (known.size > 1) references[resolved] = known
            (playlist.trackLabels[resolved] ?: labels[resolved] ?: playlist.trackLabels[id])?.let {
                labels[resolved] = it
            }
        }
        return playlist.copy(trackIds = tracks.toList(), trackReferences = references,
            trackLabels = labels, dismissedUnavailableIds = dismissed)
    }

    suspend fun moveTrack(id: String, trackId: String, delta: Int) {
        require(trackId.isNotBlank()) { "Track ID cannot be blank" }
        update(id) { playlist ->
            val tracks = playlist.trackIds.toMutableList()
            val index = tracks.indexOf(trackId)
            if (index < 0) playlist else {
                val target = (index.toLong() + delta.toLong()).coerceIn(0L, tracks.lastIndex.toLong()).toInt()
                tracks.add(target, tracks.removeAt(index))
                playlist.copy(trackIds = tracks)
            }
        }
    }

    private suspend fun update(id: String, operation: (MediaPlaylist) -> MediaPlaylist) {
        require(id.isNotBlank()) { "Playlist ID cannot be blank" }
        mutate { lists ->
            require(lists.any { it.id == id }) { "Playlist no longer exists" }
            lists.map { if (it.id == id) operation(it) else it }
        }
    }

    private suspend fun mutate(operation: (List<MediaPlaylist>) -> List<MediaPlaylist>) = withContext(Dispatchers.IO) {
        loaded.await()
        storageMutex.withLock {
            com.domenota.medialoader.data.storage.HistoricalRecoverySignals.requireIdle()
            val current = read()
            val updated = operation(current)
            if (updated == current) { state.value = updated; return@withLock }
            if (!preferences.edit().putString("playlists", encode(updated)).commit()) throw IOException("Could not save playlists")
            state.value = updated
        }
    }

    private fun encode(playlists: List<MediaPlaylist>): String {
        val json = JSONArray()
        playlists.forEach { playlist ->
            val references = JSONObject()
            playlist.trackReferences.forEach { (id, aliases) -> references.put(id, JSONArray(aliases.toList())) }
            val entry = JSONObject().put("id", playlist.id).put("name", playlist.name)
                .put("trackIds", JSONArray(playlist.trackIds)).put("trackReferences", references)
            if (playlist.trackLabels.isNotEmpty()) {
                val labels = JSONObject()
                playlist.trackLabels.forEach { (id, label) ->
                    val value = JSONObject().put("title", label.title)
                    label.artist?.let { value.put("artist", it) }
                    labels.put(id, value)
                }
                entry.put("trackLabels", labels)
            }
            if (playlist.dismissedUnavailableIds.isNotEmpty())
                entry.put("dismissedUnavailableIds", JSONArray(playlist.dismissedUnavailableIds.sorted()))
            json.put(entry)
        }
        return json.toString()
    }

    private fun read(): List<MediaPlaylist> = decode(preferences.getString("playlists", "[]") ?: "[]")
    private fun decode(raw: String): List<MediaPlaylist> {
        val json = JSONArray(raw)
        return (0 until json.length()).map { index ->
            val item = json.getJSONObject(index)
            val tracks = item.getJSONArray("trackIds")
            val references = item.optJSONObject("trackReferences")
            val known = references?.let { stored -> stored.keys().asSequence().associateWith { id ->
                val values = stored.getJSONArray(id)
                (0 until values.length()).map { values.getString(it) }.filter { it.isNotBlank() }.toSet()
            } }.orEmpty()
            val ids = (0 until tracks.length()).map { tracks.getString(it) }.filter { it.isNotBlank() }.distinct()
            val members = ids.toHashSet()
            val labels = item.optJSONObject("trackLabels")?.let { stored ->
                stored.keys().asSequence().filter { it in members }.mapNotNull { id ->
                    val label = stored.optJSONObject(id) ?: return@mapNotNull null
                    val title = label.optString("title").trim().take(300)
                    if (title.isBlank()) null else id to PlaylistTrackLabel(title,
                        label.optString("artist").trim().take(300).takeIf { it.isNotBlank() })
                }.toMap()
            }.orEmpty()
            val dismissed = item.optJSONArray("dismissedUnavailableIds")?.let { stored ->
                (0 until stored.length()).map { stored.optString(it) }.filter { it in members }.toSet()
            }.orEmpty()
            MediaPlaylist(item.getString("id"), validatedName(item.getString("name")), ids, known, labels, dismissed)
        }.distinctBy { it.id }
    }

    private fun validatedName(name: String): String = name.trim().also { require(it.isNotEmpty()) { "Playlist name cannot be blank" } }

    companion object {
        // Serializes independent repository instances as well as concurrent UI operations.
        private val storageMutex = Mutex()
    }
}
