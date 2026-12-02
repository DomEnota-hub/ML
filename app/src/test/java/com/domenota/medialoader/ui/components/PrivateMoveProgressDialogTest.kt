package com.domenota.medialoader.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.data.privatevault.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivateMoveProgressDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun fastTransferDoesNotFlashProgressAndNextBatchGetsItsOwnDelay() {
        val progress = MutableStateFlow(PrivateMoveProgress(run = 1, total = 8))
        var busy by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { MaterialTheme { if (busy) PrivateMoveProgressDialog(progress) } }
        compose.onNodeWithTag("private-move-input-shield").assertExists()
        compose.onNodeWithTag("private-move-progress").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(150)
        compose.runOnIdle { busy = false }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("private-move-progress").assertDoesNotExist()
        compose.runOnIdle { progress.value = PrivateMoveProgress(run = 2, total = 8); busy = true }
        compose.mainClock.advanceTimeBy(150)
        compose.onNodeWithTag("private-move-progress").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithTag("private-move-progress").assertExists()
        compose.runOnIdle { progress.value = progress.value.copy(processed = 4, current = 5, phase = PrivateMovePhase.VERIFY) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("4 из 8").assertExists()
        compose.onNodeWithText("Проверяем копию").assertExists()
        compose.onNodeWithText("Что происходит").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Копия файла сохранена").assertExists()
        compose.runOnIdle { progress.value = progress.value.copy(processed = 7, current = 8, phase = PrivateMovePhase.DELETE) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Не завершено: Удаление из общего доступа").assertExists()
        compose.runOnIdle { progress.value = progress.value.copy(processed = 8, currentCompleted = true) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription("Выполнено: Удаление из общего доступа").assertExists()
        compose.onNodeWithTag("private-move-progress").assertExists()
        compose.runOnIdle { busy = false }
        // The Dialog owns a separate window/composition. Finish all pending UI
        // work before asserting its disposal, rather than assuming one virtual frame.
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag("private-move-progress").assertDoesNotExist()
        compose.onNodeWithTag("private-move-input-shield").assertDoesNotExist()
    }
}
