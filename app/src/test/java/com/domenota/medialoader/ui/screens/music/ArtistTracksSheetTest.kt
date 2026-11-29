package com.domenota.medialoader.ui.screens.music

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtistTracksSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun row(id: String, artist: String) = DownloadEntity(id, "device", "$id.mp3", MediaType.AUDIO,
        DownloadState.COMPLETED, "content://media/external/audio/media/$id", null, 0, sourceAudioArtist = artist)

    @Test fun listActionsUseAllMatchingAliasesAndRevocationDisablesThem() {
        val rows = listOf(row("1", "ЛСП"), row("2", "LSP"), row("3", "Another"))
        var blocked by mutableStateOf(emptySet<String>())
        var queued = emptyList<String>()
        var saved: Pair<String, List<String>>? = null
        compose.setContent { MaterialTheme {
            ArtistTracksSheet("ЛСП", rows, blocked, {}, { queued = it.map { track -> track.id } },
                { name, tracks -> saved = name to tracks.map { it.id } })
        } }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Композиций: 2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("3.mp3").assertDoesNotExist()
        compose.onNodeWithText("Добавить в очередь").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Список добавлен в очередь").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(listOf("1", "2"), queued) }
        compose.onNodeWithText("Создать плейлист").performClick()
        compose.onNodeWithText("Создать", useUnmergedTree = true).performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Плейлист создан").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals("ЛСП" to listOf("1", "2"), saved) }
        compose.runOnIdle { blocked = setOf("1", "2") }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Композиций: 0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1.mp3").assertDoesNotExist()
        compose.onNodeWithText("Добавить в очередь").assertIsNotEnabled()
        compose.onNodeWithText("Создать плейлист").assertIsNotEnabled()
    }
}
