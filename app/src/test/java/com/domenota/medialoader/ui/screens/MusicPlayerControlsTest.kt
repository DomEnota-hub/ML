package com.domenota.medialoader.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.ui.screens.music.LyricsExpandablePanel
import com.domenota.medialoader.ui.screens.music.LyricsLookupProgress
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import com.domenota.medialoader.ui.screens.music.PlainLyricsList
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.ui.screens.music.MusicPlayerControls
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
class MusicPlayerControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun artistHasAnAccessibleActionOnlyWithKnownCredit() {
        var track by mutableStateOf(DownloadEntity("a", "device", "Track", MediaType.AUDIO,
            DownloadState.COMPLETED, "content://media/42", null, 0, sourceAudioArtist = "ЛСП"))
        var opened = false
        compose.setContent { MaterialTheme {
            MusicPlayerControls(track, null, 0, 180_000, false, false, Player.REPEAT_MODE_OFF, 1f,
                onBack = {}, onEqualizer = null, onQueue = {}, onFavorite = null, onArtist = { opened = true })
        } }
        compose.onNodeWithTag("music-player-artist").assertHasClickAction().performClick()
        compose.runOnIdle { assertTrue(opened); track = track.copy(sourceAudioArtist = null) }
        compose.onNodeWithTag("music-player-artist").assertHasNoClickAction()
    }
    @Test fun bookmarksUseHeaderToggleAndCloseOnTrackChange() {
        var track by mutableStateOf(DownloadEntity("a", "device", "Track", MediaType.AUDIO,
            DownloadState.COMPLETED, "content://media/42", null, 0))
        compose.setContent { MaterialTheme {
            MusicPlayerControls(track, null, 60_000, 180_000, false, false, Player.REPEAT_MODE_OFF, 1f,
                onBack = {}, onEqualizer = null, onQueue = {}, onFavorite = null, onEdit = {},
                bookmarks = { Text("Тестовый список закладок") })
        } }
        val button = compose.onNodeWithContentDescription("Закладки")
        button.assertIsDisplayed()
        compose.onNodeWithText("Тестовый список закладок").assertDoesNotExist()
        assertTrue(button.fetchSemanticsNode().boundsInRoot.right <=
            compose.onNodeWithContentDescription("Остановка воспроизведения").fetchSemanticsNode().boundsInRoot.left)
        button.performClick()
        compose.onNodeWithText("Тестовый список закладок").assertExists()
        compose.onNodeWithContentDescription("Свернуть закладки").performClick()
        compose.onNodeWithText("Тестовый список закладок").assertDoesNotExist()
        button.performClick()
        compose.runOnIdle { track = track.copy(id = "b", savedUri = "content://media/43") }
        compose.onNodeWithText("Тестовый список закладок").assertDoesNotExist()
        button.assertIsDisplayed()
    }

    @Test fun trackTitleReservesTwoLinesAndExpandsOnlyWhenClipped() {
        val longTitle = (1..24).joinToString(" ") { "Long title $it" }
        var track by mutableStateOf(DownloadEntity("a", "device", "Track", MediaType.AUDIO,
            DownloadState.COMPLETED, "content://media/42", null, 0, sourceAudioTitle="Short"))
        compose.setContent { MaterialTheme {
            MusicPlayerControls(track, null, 0, 180_000, false, false, Player.REPEAT_MODE_OFF, 1f,
                onBack = {}, onEqualizer = null, onQueue = {}, onFavorite = null)
        } }
        val title = compose.onNodeWithTag("music-player-title")
        fun titleHeight() = title.fetchSemanticsNode().boundsInRoot.height
        val collapsed = titleHeight()
        title.assertHasNoClickAction()
        compose.runOnIdle { track=track.copy(id="b", sourceAudioTitle=longTitle) }
        title.assertHasClickAction()
        assertEquals(collapsed, titleHeight(), 1f)
        title.performClick()
        assertTrue(titleHeight()>collapsed)
        title.performClick()
        assertEquals(collapsed, titleHeight(), 1f)
        title.performClick()
        compose.runOnIdle { track=track.copy(id="c", sourceAudioTitle="Short again") }
        title.assertHasNoClickAction()
        assertEquals(collapsed, titleHeight(), 1f)
    }

    @Test fun lyricsLookupUsesIndeterminateThemedScannerAndDisappearsWhenDone() {
        var searching by mutableStateOf(true)
        compose.setContent { MaterialTheme {
            LyricsExpandablePanel({}, {}) {
                Column(Modifier.fillMaxSize()) {
                    Text("Текст песни")
                    if(searching) LyricsLookupProgress()
                }
            }
        } }
        val scanner=compose.onNodeWithTag("music-sync-motion")
        scanner.assertIsDisplayed().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo,ProgressBarRangeInfo.Indeterminate))
        compose.onNodeWithText("Текст песни").assertIsDisplayed()
        compose.runOnIdle{searching=false}
        scanner.assertDoesNotExist()
        compose.onNodeWithText("Текст песни").assertIsDisplayed()
    }

    @Test fun alignmentCardUsesRealProgressAndExplicitRetryCancelActions() {
        val initial=com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.State(
            message="Обнаружен разрыв временной шкалы аудио",terminalStatus=com.domenota.medialoader.data.tasks.TaskStatus.FAILED)
        var state by mutableStateOf(initial)
        var started=0;var cancelled=0
        compose.setContent { MaterialTheme {
            com.domenota.medialoader.ui.screens.music.LyricsAlignmentCard(state,true,null,state.message,true,
                onStart={started++;state=state.copy(running=true,message="Анализ аудио",percent=42,terminalStatus=null)},
                onCancel={cancelled++;state=initial})
        } }
        compose.onNodeWithText("Не удалось синхронизировать").assertIsDisplayed()
        compose.onNodeWithText("Исходный текст сохранён").assertIsDisplayed()
        compose.onNodeWithText("Повторить").performClick()
        compose.onNodeWithText("Анализ аудио · 42%").assertIsDisplayed()
        compose.onNodeWithTag("lyrics-alignment-progress").assert(SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo,ProgressBarRangeInfo(.42f,0f..1f)))
        compose.onNodeWithText("Отменить").performClick()
        compose.runOnIdle{assertEquals(1,started);assertEquals(1,cancelled)}
        compose.onNodeWithTag("lyrics-alignment-progress").assertDoesNotExist()
    }
    @Test fun savedAlignmentHasIndependentPreviewAndRecomputeActions() {
        var opened=0;var recomputed=0
        val state=com.domenota.medialoader.data.playback.alignment.LyricsAlignmentCoordinator.State()
        compose.setContent { MaterialTheme {
            com.domenota.medialoader.ui.screens.music.LyricsAlignmentCard(state,false,null,null,true,
                onStart={recomputed++},onCancel={},onPreview={opened++},prepared="Подготовлены фрагменты: 64/64")
        } }
        compose.onNodeWithText("Подготовлены фрагменты: 64/64").assertIsDisplayed()
        compose.onNodeWithTag("lyrics-open-preview").performClick()
        compose.runOnIdle{assertEquals(1,opened);assertEquals(0,recomputed)}
        compose.onNodeWithText("Синхронизировать заново").performClick()
        compose.runOnIdle{assertEquals(1,opened);assertEquals(1,recomputed)}
    }
    @Test fun plainLyricsCanScrollToLastLineInBothPanelHeights() {
        val lines=(1..120).map { "Test line $it" }
        compose.setContent { MaterialTheme {
            val state=rememberLazyListState()
            LyricsExpandablePanel({}, {}) {
                Column(Modifier.fillMaxSize()) {
                    Text("Текст песни",Modifier.padding(12.dp))
                    PlainLyricsList(lines,state,Modifier.weight(1f))
                }
            }
        } }
        val list=compose.onNodeWithTag("lyrics-plain-list")
        val handle=compose.onNodeWithTag("lyrics-panel-handle")
        fun resize(label:String) {
            val action=handle.fetchSemanticsNode().config[SemanticsActions.CustomActions].first{it.label==label}
            compose.runOnIdle{assertTrue(action.action())}
            compose.waitForIdle()
        }
        fun checkLast() {
            list.performScrollToIndex(lines.lastIndex)
            val bounds=list.fetchSemanticsNode().boundsInRoot
            val last=compose.onNodeWithText(lines.last()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(last.bottom<=bounds.bottom)
            assertTrue(last.top>=bounds.top)
        }
        val normalHeight=list.fetchSemanticsNode().boundsInRoot.height
        list.performTouchInput{swipeUp()}
        compose.onNodeWithText(lines.first()).assertDoesNotExist()
        checkLast()
        resize("Развернуть")
        assertTrue(list.fetchSemanticsNode().boundsInRoot.height>normalHeight)
        checkLast()
        list.performScrollToIndex(0)
        compose.onNodeWithText(lines.first()).assertIsDisplayed()
        resize("Свернуть")
        assertEquals(normalHeight,list.fetchSemanticsNode().boundsInRoot.height,1f)
        checkLast()
    }

    @Test fun playerActionsReachSessionAndSecondaryControlsRemainReachable() {
        val player = ExoPlayer.Builder(compose.activity).build()
        val track = DownloadEntity("a", "device", "Track", MediaType.AUDIO, DownloadState.COMPLETED, "content://media/42", null, 0)
        var eq = 0; var queue = 0; var favorite = 0; var editor = 0; var recognition=0; var playlist=0
        try {
            player.setMediaItems(listOf(MediaItem.Builder().setMediaId("a").setUri("file:///a.mp3").build(),
                MediaItem.Builder().setMediaId("b").setUri("file:///b.mp3").build()))
            compose.setContent { MaterialTheme {
                MusicPlayerControls(track, player, 60_000, 180_000, false, false, Player.REPEAT_MODE_OFF, 1f,
                    onBack = {}, onEqualizer = { eq++ }, onQueue = { queue++ },
                    onFavorite = { favorite++ }, onEdit = { editor++ },onRecognize={recognition++},onPlaylist={playlist++})
            } }
            compose.onNodeWithContentDescription("Перемешать").performClick()
            assertTrue(player.shuffleModeEnabled)
            // Even before the next listener-driven recomposition, a second
            // explicit press must toggle the live session, not a stale UI value.
            compose.onNodeWithContentDescription("Перемешать").performClick()
            assertFalse(player.shuffleModeEnabled)
            compose.onNodeWithContentDescription("Перемешать").performClick()
            assertTrue(player.shuffleModeEnabled)
            compose.onNodeWithContentDescription("Повтор выключен").performClick()
            assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
            compose.onNodeWithContentDescription("Эквалайзер").performScrollTo().performClick()
            compose.onNodeWithContentDescription("Очередь").performClick()
            compose.onNodeWithContentDescription("Избранное").performClick()
            compose.onNodeWithContentDescription("Редактировать").performClick()
            compose.onNodeWithContentDescription("Распознать композицию").performScrollTo().performClick()
            assertEquals(1,recognition)
            compose.onNodeWithContentDescription("Добавить в плейлист").performScrollTo().performClick()
            assertEquals(1,playlist)
            assertEquals(2,player.mediaItemCount)
            val entry=com.domenota.medialoader.data.library.MediaPlaylist("p","List",listOf("a"),
                mapOf("a" to setOf("alias-a")))
            assertTrue(com.domenota.medialoader.ui.screens.music.playlistContainsTrack(entry,setOf("a")))
            assertTrue(com.domenota.medialoader.ui.screens.music.playlistContainsTrack(entry,setOf("alias-a")))
            assertFalse(com.domenota.medialoader.ui.screens.music.playlistContainsTrack(entry,setOf("b")))
            compose.onNodeWithContentDescription("Дополнительно").assertDoesNotExist()
            compose.onNodeWithContentDescription("Скорость воспроизведения: 1.0×").performScrollTo().performClick()
            compose.onNodeWithText("1.25×").assertExists()
            assertEquals(1, editor)
            assertEquals(1, eq); assertEquals(1, queue); assertEquals(1, favorite)
        } finally { player.release() }
    }

    @Test fun intervalEditorShowsActualRowsAndSavesIndependentBounds() {
        val player=ExoPlayer.Builder(compose.activity).build()
        val rows=listOf(
            com.domenota.medialoader.data.playback.LyricTimingRow("Первая настоящая строка",100L,900L,
                com.domenota.medialoader.data.playback.LyricTimingStatus.MANUAL),
            com.domenota.medialoader.data.playback.LyricTimingRow("Вторая настоящая строка",2000L,3000L,
                com.domenota.medialoader.data.playback.LyricTimingStatus.DRAFT))
        var saved:List<com.domenota.medialoader.data.playback.LyricTimingRow>?=null
        try{
            compose.setContent{MaterialTheme{
                com.domenota.medialoader.ui.screens.music.LyricsTimingEditor(player,0,10000,rows,false,"Композиция",
                    allowed={true},loadWave={FloatArray(200){.4f}},onClose={},message=null,onSave={saved=it})
            }}
            compose.onNodeWithTag("timing-selected-text").assertTextEquals("Вторая настоящая строка")
            compose.onNodeWithTag("timing-rows").assertExists()
            compose.onNodeWithTag("timing-nudges").assertIsDisplayed()
            compose.onNodeWithTag("timing-seek").assertIsDisplayed()
            val wave=compose.onNodeWithTag("timing-wave").fetchSemanticsNode().boundsInRoot
            val nudges=compose.onNodeWithTag("timing-nudges").fetchSemanticsNode().boundsInRoot
            assertTrue(nudges.top>=wave.bottom)
            repeat(4){compose.onNodeWithTag("timing-zoom").performClick()}
            compose.onNodeWithText("16×").assertIsDisplayed()
            compose.onNodeWithTag("timing-nudge--100").assertHasClickAction().assertIsDisplayed()
            compose.onNodeWithText("Подтвердить").assertIsDisplayed().performClick()
            compose.onNodeWithTag("timing-save").assertIsDisplayed().performClick()
            compose.runOnIdle{
                assertEquals(rows[0],saved?.get(0))
                assertEquals(2000L,saved?.get(1)?.startMs)
                assertEquals(3000L,saved?.get(1)?.endMs)
                assertTrue(saved?.get(1)?.confirmed==true)
            }
        }finally{player.release()}
    }
}
