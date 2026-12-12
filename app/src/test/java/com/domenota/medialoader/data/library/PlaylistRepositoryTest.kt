package com.domenota.medialoader.data.library

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistRepositoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clear() {
        context.getSharedPreferences("media_playlists", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun membershipOrderingAndReloadRetainUnavailableIds() = runBlocking {
        val repository = PlaylistRepository(context)
        val id = repository.create("  Morning  ")
        repository.addTracks(id, listOf("app-a", "phone:audio:42", "app-a", "unavailable"))
        repository.moveTrack(id, "unavailable", Int.MIN_VALUE)
        assertEquals(listOf("unavailable", "app-a", "phone:audio:42"), repository.playlists.value.single().trackIds)
        repository.rename(id, "Evening")
        repository.removeTrack(id, "app-a")
        val restored = withTimeout(5_000) {
            PlaylistRepository(context).playlists.first { it.isNotEmpty() }.single()
        }
        assertEquals(MediaPlaylist(id, "Evening", listOf("unavailable", "phone:audio:42")), restored)
        repository.delete(id)
        assertTrue(repository.playlists.value.isEmpty())
        assertEquals("[]", context.getSharedPreferences("media_playlists", 0).getString("playlists", null))
    }

    @Test fun concurrentMutationsPreserveAllMemberships() = runBlocking {
        val repository = PlaylistRepository(context)
        val id = repository.create("Concurrent")
        coroutineScope { (1..30).map { index -> async { repository.addTracks(id, listOf("track-$index")) } }.forEach { it.await() } }
        assertEquals(30, repository.playlists.value.single().trackIds.distinct().size)
    }

    @Test fun invalidMutationDoesNotChangePersistedPlaylist() = runBlocking {
        val repository = PlaylistRepository(context)
        val id = repository.create("Safe")
        assertTrue(runCatching { repository.rename(id, "  ") }.isFailure)
        assertTrue(runCatching { repository.addTracks(id, listOf("")) }.isFailure)
        assertTrue(runCatching { repository.rename("missing", "Name") }.isFailure)
        assertEquals(MediaPlaylist(id, "Safe", emptyList()), repository.playlists.value.single())
    }

    @Test fun knownAliasesBecomeOneMemberWithoutDroppingUnavailableOrChangingOrder() = runBlocking {
        val repository = PlaylistRepository(context)
        val id = repository.create("Mixed")
        repository.addTracks(id, listOf("phone:audio:42", "missing", "download-42", "other"))
        repository.rememberTrackLabels(id, mapOf("phone:audio:42" to PlaylistTrackLabel("Known", "Artist"),
            "missing" to PlaylistTrackLabel("Lost"), "not-member" to PlaylistTrackLabel("Ignore")))
        repository.dismissUnavailableTracks(id, setOf("phone:audio:42", "missing", "not-member"))
        repository.reconcileAliases(mapOf("phone:audio:42" to "download-42"))
        assertEquals(listOf("download-42", "missing", "other"), repository.playlists.value.single().trackIds)
        assertEquals(setOf("download-42", "missing"), repository.playlists.value.single().dismissedUnavailableIds)
        assertEquals(PlaylistTrackLabel("Known", "Artist"), repository.playlists.value.single().trackLabels["download-42"])
        repository.addTracksResolved(id, listOf("phone:audio:42", "new"), mapOf("phone:audio:42" to "download-42"))
        assertEquals(listOf("download-42", "missing", "other", "new"), repository.playlists.value.single().trackIds)
        val restored = withTimeout(5000) { PlaylistRepository(context).playlists.first { it.isNotEmpty() }.single() }
        assertEquals(listOf("download-42", "missing", "other", "new"), restored.trackIds)
        assertEquals(setOf("download-42", "missing"), restored.dismissedUnavailableIds)
        assertEquals(listOf("new"), restored.undismissedUnavailable(listOf("missing", "new")))
        assertEquals(emptyList<String>(), restored.undismissedUnavailable(listOf("missing")))
        assertEquals(PlaylistTrackLabel("Lost"), restored.unavailableLabel("missing", emptySet()))
        assertEquals(PlaylistTrackLabel("Known", "Artist"), restored.unavailableLabel("download-42", emptySet()))
        assertNull(restored.unavailableLabel("download-42", setOf("phone:audio:42")))
        assertNull(restored.unavailableLabel("missing", null))
        assertFalse("not-member" in restored.trackLabels)
        val old = restored.copy(trackReferences = mapOf("other" to setOf("file:/storage/emulated/0/Music/Old.mp3")))
        assertEquals(PlaylistTrackLabel("Old.mp3"), old.unavailableLabel("other", emptySet()))
        assertEquals(PlaylistTrackLabel("History", "Artist"),
            old.unavailableLabel("other", emptySet(), PlaylistTrackLabel("History", "Artist")))
        assertNull(old.unavailableLabel("other", null, PlaylistTrackLabel("History", "Artist")))
        assertNull(old.unavailableLabel("other", setOf("file:/storage/emulated/0/Music/Old.mp3")))
        assertNull(old.copy(trackReferences = mapOf("other" to setOf("file:/storage/emulated/0/Android/data/pkg/Secret.mp3")))
            .unavailableLabel("other", emptySet()))
        repository.removeTrack(id, "missing")
        assertFalse("missing" in repository.playlists.value.single().trackLabels)
        assertFalse("missing" in repository.playlists.value.single().dismissedUnavailableIds)
        repository.addTracks(id, listOf("missing"))
        assertEquals(listOf("missing"), repository.playlists.value.single().undismissedUnavailable(listOf("missing")))
        repository.addTracksResolved(id, listOf("missing"), mapOf("missing" to "renamed-missing"))
        repository.dismissUnavailableTracks(id, setOf("missing"))
        assertTrue("renamed-missing" in repository.playlists.value.single().dismissedUnavailableIds)
        val raw = context.getSharedPreferences("media_playlists", 0).getString("playlists", null)
        repository.dismissUnavailableTracks(id, setOf("missing"))
        assertEquals(raw, context.getSharedPreferences("media_playlists", 0).getString("playlists", null))
    }

    @Test fun historyOnlyCleanupKeepsMergedPhoneTrackPlayableAfterRestart() = runBlocking {
        val repository = PlaylistRepository(context)
        val id = repository.create("Keep files")
        repository.addTracks(id, listOf("before", "phone:audio:42", "after"))
        repository.reconcileAliases(mapOf("phone:audio:42" to "download-42", "download-42" to "download-42"))
        assertEquals(listOf("before", "download-42", "after"), repository.playlists.value.single().trackIds)
        // History is cleared; a fresh MediaStore scan still contains the same original track.
        val restarted = PlaylistRepository(context)
        restarted.awaitLoaded()
        restarted.reconcileAliases(mapOf("phone:audio:42" to "phone:audio:42"))
        assertEquals(listOf("before", "phone:audio:42", "after"), restarted.playlists.value.single().trackIds)
        restarted.addTracksResolved(id, listOf("phone:audio:42"), mapOf("phone:audio:42" to "phone:audio:42"))
        assertEquals(3, restarted.playlists.value.single().trackIds.size)
    }
    @Test fun folderBatchCreateAndRepeatedAddKeepCanonicalMembersInOrder() = runBlocking {
        val repository = PlaylistRepository(context)
        val aliases=mapOf("phone:audio:42" to "download-42","download-42" to "download-42")
        assertTrue(runCatching { repository.createFromTracks("Empty",emptyList(),aliases) }.isFailure)
        val id=repository.createFromTracks("Folder",listOf("phone:audio:42","second","download-42"),aliases)
        repository.addTracksResolved(id,listOf("download-42","second","third","phone:audio:42"),aliases)
        val restored=PlaylistRepository(context)
        restored.awaitLoaded()
        val entry=restored.playlists.value.single()
        assertEquals(listOf("download-42","second","third"),entry.trackIds)
        assertTrue("phone:audio:42" in entry.trackReferences.getValue("download-42"))
    }
    @Test fun readsLegacyPlaylistWithoutReferenceField() = runBlocking {
        context.getSharedPreferences("media_playlists", 0).edit().putString("playlists",
            """[{"id":"old","name":"Legacy","trackIds":["phone:audio:42","missing"]}]""").commit()
        val repository = PlaylistRepository(context)
        repository.awaitLoaded()
        assertEquals(listOf("phone:audio:42", "missing"), repository.playlists.value.single().trackIds)
        repository.reconcileAliases(mapOf("phone:audio:42" to "download"))
        assertEquals(listOf("download", "missing"), repository.playlists.value.single().trackIds)
    }
}
