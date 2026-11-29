package com.domenota.medialoader.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.data.privatevault.privateDiagnosticSession
import com.domenota.medialoader.ui.navigation.JournalAccess
import com.domenota.medialoader.ui.components.AppNotice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PrivateAdminJournalControls(codeOpen:Boolean,onCloseCode:()->Unit) {
    val context=LocalContext.current
    val focus=LocalFocusManager.current
    val prefs=remember(context){context.getSharedPreferences("ui",Context.MODE_PRIVATE)}
    val state by privateDiagnosticSession.state.collectAsState()
    val count by privateDiagnosticSession.count.collectAsState()
    val scope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var pendingExport by remember{mutableStateOf<String?>(null)}
    var preview by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(state.active,state.foreground){if(!state.active||!state.foreground)preview=null}
    // The user explicitly chooses the export file. Auto-disable may occur while
    // the system picker is open; only this already-approved, sanitized snapshot
    // can be exported, and the existing journal gate is checked again.
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")){uri->
        val text=pendingExport
        pendingExport=null
        if(uri!=null&&text!=null&&JournalAccess.allowed(prefs)){
            scope.launch {
                val success=withContext(Dispatchers.IO){
                    runCatching {
                        check(JournalAccess.allowed(prefs))
                        requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(text)}
                    }.isSuccess
                }
                AppNotice.post(context,if(success)"Диагностика сохранена" else "Не удалось сохранить диагностику")
            }
        }
    }
    LaunchedEffect(state.active){expanded=state.active}
    // Keep diagnostic entry and read-only preview in the existing journal window.
    // Neither operation needs another Android window or dialog focus owner.
    BackHandler(enabled=codeOpen||preview!=null) {
        focus.clearFocus()
        if(codeOpen)onCloseCode()else preview=null
    }
    if(codeOpen) {
        var code by remember{mutableStateOf("")}
        var error by remember{mutableStateOf(false)}
        Surface(Modifier.fillMaxWidth().padding(vertical=4.dp),
            color=MaterialTheme.colorScheme.surfaceContainer,shape=MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                Text("Код администратора",style=MaterialTheme.typography.titleMedium)
                OutlinedTextField(code,{code=it.filter(Char::isDigit).take(8);error=false},
                    modifier=Modifier.fillMaxWidth().padding(top=6.dp).testTag("private-admin-code"),
                    label={Text("Код")},singleLine=true,visualTransformation=PasswordVisualTransformation(),
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),isError=error)
                if(error)Text("Неверный код",color=MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    TextButton({focus.clearFocus();onCloseCode()}){Text("Отмена")}
                    TextButton(onClick={
                        if(privateDiagnosticSession.activate(code,JournalAccess.allowed(prefs))){
                            focus.clearFocus();expanded=true;onCloseCode()
                        }else error=true
                    },enabled=code.length==8){Text("Включить")}
                }
            }
        }
    }
    if(state.active&&state.foreground&&preview!=null)Surface(
        Modifier.fillMaxWidth().padding(vertical=4.dp),color=MaterialTheme.colorScheme.surfaceContainer,
        shape=MaterialTheme.shapes.medium) {
        Column(Modifier.padding(10.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Диагностика личного",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                TextButton({preview=null}){Text("Закрыть")}
            }
            Text(preview.orEmpty(),Modifier.heightIn(max=140.dp).verticalScroll(rememberScrollState()),
                style=MaterialTheme.typography.bodySmall)
        }
    }
    if(state.active&&!codeOpen&&preview==null)Surface(Modifier.fillMaxWidth().padding(vertical=4.dp),color=MaterialTheme.colorScheme.surfaceContainer,
        shape=MaterialTheme.shapes.medium){
        Column(Modifier.padding(horizontal=10.dp,vertical=4.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Режим администратора",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                TextButton({expanded=!expanded}){Text(if(expanded)"Свернуть" else "Настройки")}
            }
            if(expanded){
                AdminSwitch("Расширенный журнал личного",state.detailed,privateDiagnosticSession::setDetailed,"private-admin-detail")
                AdminSwitch("Автоматически отключать в фоне",state.autoDisable,{value->
                    privateDiagnosticSession.setAutoDisable(value)
                    prefs.edit().putBoolean("private_admin_auto_disable",value).apply()
                })
                Text("Диагностический режим не меняет авторизацию и защиту личного.",style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("Событий: $count",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                    TextButton({preview=privateDiagnosticSession.export()},enabled=count>0){Text("Просмотр")}
                    TextButton(onClick={
                        privateDiagnosticSession.export()?.let{snapshot->
                            pendingExport=snapshot
                            exporter.launch("MediaLoader_private_diagnostics.md")
                        }
                    },enabled=count>0&&pendingExport==null){Text("Экспорт")}
                }
                Row(Modifier.fillMaxWidth()){
                    TextButton({privateDiagnosticSession.clear()},enabled=count>0){Text("Очистить")}
                    TextButton({privateDiagnosticSession.deactivate()}){Text("Отключить режим")}
                }
            }
        }
    }
}
@Composable
private fun AdminSwitch(label:String,value:Boolean,onChange:(Boolean)->Unit,tag:String=""){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
        Switch(value,onChange,modifier=if(tag.isNotEmpty())Modifier.testTag(tag) else Modifier)
    }
}
