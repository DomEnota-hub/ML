package com.domenota.medialoader.ui.screens.tasks
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.domenota.medialoader.data.tasks.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@LooperMode(LooperMode.Mode.PAUSED)
class TaskCenterUiTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Test fun pushControlChangesOnlySelectedEventAndHonorsMaster(){
        var settings by mutableStateOf(PushSettings())
        var master by mutableStateOf(true)
        compose.setContent { MaterialTheme(colorScheme=lightColorScheme()) {
            androidx.compose.foundation.layout.Column {
                PushTopicControls(PushTopic.WAVEFORM,settings,master,{event,on->
                    settings=settings.copy(overrides=settings.overrides+(PushSettings.key(PushTopic.WAVEFORM,event) to on))
                }){}
            }
        } }
        compose.onNodeWithContentDescription(PushEvent.ERROR.label).performClick()
        compose.runOnIdle {
            org.junit.Assert.assertTrue(settings.allows(PushTopic.WAVEFORM,PushEvent.ERROR))
            org.junit.Assert.assertFalse(settings.allows(PushTopic.WAVEFORM,PushEvent.SUCCESS))
            org.junit.Assert.assertFalse(settings.allows(PushTopic.OCR,PushEvent.ERROR))
            master=false
        }
        compose.onNodeWithContentDescription(PushEvent.ERROR.label).assertIsNotEnabled()
    }
    @Test fun darkOverviewActiveCounterOpensWholeSweep(){
        val task=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"test"),TaskKind.WAVEFORM,TaskStatus.RUNNING,files=TaskProgress(20,240))
        compose.setContent { MaterialTheme(colorScheme=darkColorScheme()){
            TaskCenterContent(listOf(task),listOf(task),setOf(TaskOwner.WAVEFORM),{},{},{_,_->false})
        } }
        compose.onNodeWithText("Активные").performClick()
        compose.onNodeWithText("Генерация звуковых волн").assertExists()
        compose.onNodeWithText("20 из 240 треков").assertExists()
    }
    @Test fun lightHistoryShowsKnownCountsAfterExpansion(){
        val task=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"end"),TaskKind.WAVEFORM,TaskStatus.COMPLETE,files=TaskProgress(20,20),updatedAt=200,
            details=TaskDetails(TaskCorrelation.create(),100,TaskTrigger.BACKGROUND,outcomes=TaskOutcomes(12,8)))
        compose.setContent { MaterialTheme(colorScheme=lightColorScheme()){
            TaskCenterContent(listOf(task),emptyList(),setOf(TaskOwner.WAVEFORM),{},{},{_,_->false})
        } }
        compose.onNodeWithText("История").performClick()
        compose.onNodeWithText("Генерация звуковых волн").performClick()
        compose.onNodeWithText("Создано:").assertExists()
        compose.onNodeWithText("Уже в кэше:").assertExists()
        compose.onNodeWithText("Пропущено:").assertDoesNotExist()
        compose.onNodeWithText("Ошибки:").assertDoesNotExist()
        org.junit.Assert.assertEquals("Создано: 28",TaskCenterPresentation.outcomeSummary(TaskKind.WAVEFORM,TaskOutcomes(generated=28)))
        org.junit.Assert.assertEquals("Проверено: 0",TaskCenterPresentation.outcomeSummary(TaskKind.WAVEFORM,TaskOutcomes()))
        org.junit.Assert.assertEquals("В кэше: 5 · Пропущено: 2 · Ошибки: 1",TaskCenterPresentation.outcomeSummary(TaskKind.WAVEFORM,TaskOutcomes(cached=5,skipped=2,failed=1)))
        org.junit.Assert.assertEquals("Получено: 3 · Уже доступны: 2",TaskCenterPresentation.outcomeSummary(TaskKind.LYRICS,TaskOutcomes(cached=2,generated=3)))
        org.junit.Assert.assertEquals("",TaskCenterPresentation.outcomeSummary(TaskKind.WAVEFORM,TaskOutcomes(failed=1),includeFailed=false))
        org.junit.Assert.assertEquals(listOf("Проверено" to 0),TaskCenterPresentation.outcomeLines(TaskKind.WAVEFORM,TaskOutcomes(),includeChecked=true,detailed=true))
    }

    @Test fun partialHistoryAndLatestConfirmedResultRemainDistinctFromErrors(){
        val partial=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"partial"),TaskKind.WAVEFORM,TaskStatus.PARTIAL,
            files=TaskProgress(2,2),updatedAt=100,details=TaskDetails(TaskCorrelation.create(),10,TaskTrigger.BACKGROUND,outcomes=TaskOutcomes(skipped=2)))
        val complete=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"complete"),TaskKind.WAVEFORM,TaskStatus.COMPLETE,
            files=TaskProgress(20,20),updatedAt=50,details=TaskDetails(TaskCorrelation.create(),10,TaskTrigger.PERIODIC,outcomes=TaskOutcomes(20,0)))
        org.junit.Assert.assertEquals(partial,TaskCenterPresentation.latestConfirmed(listOf(partial,complete),TaskKind.WAVEFORM))
        org.junit.Assert.assertTrue(TaskCenterPresentation.errors(listOf(partial,complete)).isEmpty())
        compose.setContent { MaterialTheme(colorScheme=lightColorScheme()){
            TaskCenterContent(listOf(partial,complete),emptyList(),setOf(TaskOwner.WAVEFORM),{},{},{_,_->false})
        } }
        compose.onNodeWithText("История").performClick()
        compose.onNodeWithText("Частичные").performClick()
        compose.onNodeWithText("Частично завершено").assertExists()
        compose.onNodeWithText("2 из 2 треков").assertExists()
    }
    @Test fun lyricsPausedTaskDispatchesResumeAndCancel(){
        val task=TaskSnapshot(taskId(TaskOwner.LYRICS,"lyrics-paused"),TaskKind.LYRICS,TaskStatus.PAUSED,
            files=TaskProgress(3,12),commands=setOf(TaskCommand.RESUME,TaskCommand.CANCEL))
        val seen=mutableListOf<Pair<String,TaskCommand>>()
        compose.setContent { MaterialTheme(colorScheme=darkColorScheme()){
            TaskCenterContent(listOf(task),listOf(task),setOf(TaskOwner.LYRICS),{},{},{id,action->seen.add(id to action);true})
        } }
        compose.onNodeWithText("На паузе").performClick()
        compose.onNodeWithText("Поиск текстов песен").assertExists()
        compose.onNodeWithText("3 из 12 треков").assertExists()
        compose.onNodeWithText("Пауза").assertDoesNotExist()
        compose.onNodeWithText("Продолжить").performClick()
        compose.onNodeWithText("Отмена").performClick()
        compose.runOnIdle{org.junit.Assert.assertEquals(listOf(task.id to TaskCommand.RESUME,task.id to TaskCommand.CANCEL),seen)}
    }
    @Test fun taskCommandsDispatchOnlyAdvertisedActions(){
        val task=TaskSnapshot(taskId(TaskOwner.BULK,"actions"),TaskKind.BULK,TaskStatus.RUNNING,commands=setOf(TaskCommand.PAUSE,TaskCommand.CANCEL))
        val seen=mutableListOf<Pair<String,TaskCommand>>()
        compose.setContent { MaterialTheme(colorScheme=darkColorScheme()){
            TaskCenterContent(listOf(task),listOf(task),setOf(TaskOwner.BULK),{},{},{id,action->seen.add(id to action);true})
        } }
        compose.onNodeWithText("Активные").performClick()
        compose.onNodeWithText("Продолжить").assertDoesNotExist()
        compose.onNodeWithText("Пауза").performClick()
        compose.onNodeWithText("Отмена").performClick()
        compose.runOnIdle{org.junit.Assert.assertEquals(listOf(task.id to TaskCommand.PAUSE,task.id to TaskCommand.CANCEL),seen)}
    }
    @Test fun notificationOpensExactHistoricalTaskAndExpandedResult() {
        val task=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"notification"),TaskKind.WAVEFORM,TaskStatus.PARTIAL,
            files=TaskProgress(4,4),updatedAt=100,details=TaskDetails(TaskCorrelation.create(),10,
                TaskTrigger.PERIODIC,outcomes=TaskOutcomes(cached=3,failed=1)))
        val later=task.copy(id=taskId(TaskOwner.WAVEFORM,"notification-second"),status=TaskStatus.COMPLETE,
            files=TaskProgress(50,50),updatedAt=200,details=TaskDetails(TaskCorrelation.create(),20,
                TaskTrigger.PERIODIC,outcomes=TaskOutcomes(cached=43,generated=7)))
        var selected by mutableStateOf(task.id)
        var sequence by mutableLongStateOf(1L)
        compose.setContent { MaterialTheme(colorScheme=darkColorScheme()) {
            TaskCenterContent(listOf(task,later),emptyList(),setOf(TaskOwner.WAVEFORM),{},{},{_,_->false},
                initialTaskId=selected,notificationSequence=sequence)
        } }
        compose.waitUntil(10000){compose.onAllNodesWithText("Уже в кэше:").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Уже в кэше:").assertExists()
        compose.onNodeWithText("4 из 4 треков").assertExists()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithText("43").assertDoesNotExist()
        compose.runOnIdle{selected=later.id;sequence=2L}
        compose.waitUntil(10000){compose.onAllNodesWithText("43").fetchSemanticsNodes().size==1}
        compose.onNodeWithText("43").assertExists()
        compose.onNodeWithText("50 из 50 треков").assertExists()
        compose.onNodeWithText("3").assertDoesNotExist()
    }

}
