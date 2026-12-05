package com.domenota.medialoader.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Same-window journal: the app drawer can observe its existing edge gesture.
 * Keep the caller's journal state alive while another route is on top. */
@Composable
internal fun JournalSurface(onClose:()->Unit, adminAvailable:Boolean=false, content:@Composable ColumnScope.()->Unit) {
    com.domenota.medialoader.ui.components.ProtectRecentsSurface()
    var codeOpen by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    BackHandler(onBack=onClose)
    Box(Modifier.fillMaxSize().semantics { paneTitle="Журнал приложения" },contentAlignment=Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=.56f))
            .clickable(interactionSource=remember{MutableInteractionSource()},indication=null,onClick=onClose))
        Surface(Modifier.fillMaxSize().testTag("journal-surface"),shape=androidx.compose.ui.graphics.RectangleShape,
            tonalElevation=if(com.domenota.medialoader.ui.theme.isDarkPalette)0.dp else 6.dp) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Article,null,tint=MaterialTheme.colorScheme.primary)
                    Text("Журнал приложения",style=MaterialTheme.typography.titleLarge,
                        modifier=if(adminAvailable)Modifier.pointerInput(Unit){
                            detectTapGestures(onPress={
                                val hold=scope.launch{delay(3000);codeOpen=true}
                                try{tryAwaitRelease()}finally{hold.cancel()}
                            })
                        }else Modifier)
                }
                Spacer(Modifier.height(4.dp))
                if(adminAvailable)PrivateAdminJournalControls(codeOpen){codeOpen=false}
                content()
            }
        }
    }
}
