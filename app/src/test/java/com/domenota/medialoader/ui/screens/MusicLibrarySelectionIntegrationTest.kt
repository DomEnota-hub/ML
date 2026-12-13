package com.domenota.medialoader.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicLibrarySelectionIntegrationTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    @Test fun unavailablePlaylistSummaryExpandsAndCollapsesWithoutDroppingMembership() {
        var playlist by mutableStateOf(com.domenota.medialoader.data.library.MediaPlaylist("p", "Test", listOf("lost"),
            trackLabels = mapOf("lost" to com.domenota.medialoader.data.library.PlaylistTrackLabel("Lost title", "Artist"))))
        var removed: String? = null
        var opened = 0
        compose.setContent { MaterialTheme {
            val nav = rememberMusicPlaylistNavigationState()
            LaunchedEffect(Unit) { nav.selection.value = "p" }
            MusicModeScreen(
                items=emptyList(),allAudio=emptyList(),playlists=listOf(playlist),header={},loading=false,message=null,
                onOpen={ _,_-> opened++ },onOpenPrivate={},onCreate={ "created" },onRename={ _,_-> },
                onDeletePlaylist={},onAddTracks={ _,_-> },onRemoveTrack={ _, id -> removed=id },onMoveTrack={ _,_,_-> },
                onShare={},onDeleteFile={},tabOverride=1,playlistNavigation=nav,unavailableTrackBlockedKeys=emptySet(),
                onDismissUnavailable={ _, ids -> playlist = playlist.copy(dismissedUnavailableIds = playlist.dismissedUnavailableIds + ids) },
            )
        } }
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-toggle"))
        compose.onNodeWithTag("playlist-unavailable-toggle").assertExists()
        compose.onNodeWithText("Lost title").assertDoesNotExist()
        val toggle = compose.onNodeWithTag("playlist-unavailable-toggle")
        toggle.performClick()
        try {
            toggle.assert(SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Развёрнуто"))
        } catch (failure: AssertionError) {
            // Distinguish hit testing from a lost state write. This is diagnostic
            // only: never let the semantic fallback turn a failed touch green.
            val before = toggle.fetchSemanticsNode().config[
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
            toggle.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
            compose.waitForIdle()
            val after = toggle.fetchSemanticsNode().config[
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
            throw AssertionError("Physical touch did not expand: before semantic action=$before; after semantic action=$after", failure)
        }
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-row"))
        compose.onNodeWithText("Lost title").assertExists()
        compose.onNodeWithText("Artist").assertExists()
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-toggle"))
        compose.onNodeWithTag("playlist-unavailable-toggle").performClick()
        compose.onNodeWithText("Lost title").assertDoesNotExist()
        assertEquals(null, removed)
        assertEquals(0, opened)
        compose.onNodeWithTag("playlist-unavailable-toggle").performClick()
        compose.onNodeWithTag("playlist-unavailable-toggle").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Развёрнуто"))
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-row"))
        compose.onNodeWithContentDescription("Убрать недоступный трек 1 из плейлиста").performClick()
        compose.waitForIdle()
        assertEquals("lost", removed)
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-dismiss"))
        compose.onNodeWithTag("playlist-unavailable-dismiss").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("playlist-unavailable-toggle").assertDoesNotExist()
        assertEquals(listOf("lost"), playlist.trackIds)
        assertEquals(setOf("lost"), playlist.dismissedUnavailableIds)
        compose.onNodeWithTag("music-library").performScrollToNode(hasContentDescription("Действия с плейлистом Test"))
        compose.onNodeWithContentDescription("Действия с плейлистом Test").performClick()
        compose.onNodeWithText("Недоступные треки").performClick()
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-row"))
        compose.onNodeWithText("Lost title").assertExists()
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-dismiss"))
        compose.onNodeWithTag("playlist-unavailable-dismiss").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("playlist-unavailable-toggle").assertDoesNotExist()
        compose.runOnIdle { playlist = playlist.copy(trackIds = listOf("lost", "new")) }
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-toggle"))
        compose.onNodeWithTag("playlist-unavailable-toggle").performClick()
        compose.onNodeWithTag("playlist-unavailable-toggle").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Развёрнуто"))
        compose.onNodeWithTag("music-library").performScrollToNode(hasTestTag("playlist-unavailable-row"))
        compose.onNodeWithText("Трек №2").assertExists()
        compose.onNodeWithText("Lost title").assertDoesNotExist()
    }

    @Test fun selectedAudioGoesToExistingCollectionPickerAndNotToPlayback() {
        val track=DownloadEntity("collection-track","device","Safe.mp3",
            MediaType.AUDIO,DownloadState.COMPLETED,
            "content://media/external/audio/media/314",1024,1,
            sourceAudioTitle="Safe")
        var shares=emptyList<String>()
        var previews=0
        var collections=emptyList<String>()
        compose.setContent { MaterialTheme {
            MusicModeScreen(
                items=listOf(track),allAudio=listOf(track),playlists=emptyList(),
                header={},loading=false,message=null,
                onOpen={ _,_-> previews++ },onOpenPrivate={},
                onCreate={ "created" },onRename={ _,_-> },
                onDeletePlaylist={},onAddTracks={ _,_-> },
                onRemoveTrack={ _,_-> },onMoveTrack={ _,_,_-> },
                onShare={},onDeleteFile={},searchVisible=false,
                onAddCollection={ collections=it },onShareSelected={shares=it},
            )
        } }
        compose.onNodeWithTag("music-library")
            .performScrollToNode(hasTestTag("music-artwork-collection-track"))
        compose.onNodeWithTag("music-artwork-collection-track")
            .performTouchInput { longClick() }
        compose.onNodeWithTag("music-selection-bottom").assertExists()
        compose.onNodeWithText("Выбрано: 1").assertExists()
        assertEquals(0,previews)
        compose.onNodeWithTag("music-selected-share").performClick()
        assertEquals(listOf("collection-track"),shares)
        compose.onNodeWithTag("music-selected-collection").performClick()
        assertEquals(listOf("collection-track"),collections)
        assertEquals(0,previews)
        compose.onNodeWithTag("music-selection-bottom").assertDoesNotExist()
    }
}
