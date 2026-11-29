package com.domenota.medialoader.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticEvent
import com.domenota.medialoader.data.privatevault.privateDiagnosticSession
import com.domenota.medialoader.ui.navigation.JournalAccess
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w390dp-h800dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivateAdminJournalControlsTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Test fun diagnosticPanelActivatesAndDisablesWithoutChangingJournalAdmission() {
        val prefs=compose.activity.getSharedPreferences("ui",0)
        val wasAllowed=JournalAccess.allowed(prefs)
        try{
            compose.runOnIdle{
                privateDiagnosticSession.deactivate()
                privateDiagnosticSession.setForeground(true)
                JournalAccess.setAllowed(prefs,true)
            }
            var codeOpen by mutableStateOf(true)
            compose.setContent{MaterialTheme{PrivateAdminJournalControls(codeOpen){codeOpen=false}}}
            compose.onNode(hasSetTextAction()).performTextInput("23813217")
            compose.onNodeWithText("Включить").performClick()
            compose.onNodeWithText("Режим администратора").assertExists()
            compose.onNodeWithTag("private-admin-detail").performClick()
            compose.runOnIdle{
                assertTrue(privateDiagnosticSession.state.value.detailed)
                privateDiagnosticSession.record(PrivateDiagnosticEvent.RESTORE,count=1,elapsedMs=20)
            }
            compose.onNodeWithText("Просмотр").performClick()
            compose.onNodeWithText("event=RESTORE",substring=true).assertExists()
            compose.onNodeWithText("Закрыть").performClick()
            compose.onNodeWithText("Очистить").performClick()
            compose.onNodeWithText("Отключить режим").performClick()
            compose.runOnIdle{
                assertFalse(privateDiagnosticSession.state.value.active)
                assertTrue(JournalAccess.allowed(prefs))
            }
        }finally{
            // Cleanup must not wait for Compose idleness: that could hide the original assertion.
            compose.runOnUiThread{
                privateDiagnosticSession.deactivate()
                privateDiagnosticSession.setForeground(false)
                JournalAccess.setAllowed(prefs,wasAllowed)
            }
        }
    }
}
