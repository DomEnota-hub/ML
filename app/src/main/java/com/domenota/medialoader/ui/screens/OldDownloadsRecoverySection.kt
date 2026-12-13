package com.domenota.medialoader.ui.screens

import com.domenota.medialoader.core.model.RussianQuantity

import androidx.activity.compose.BackHandler
import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.domenota.medialoader.data.MediaRepository
import com.domenota.medialoader.data.storage.OldDownloadCandidate
import com.domenota.medialoader.data.storage.OldDownloadInventory
import com.domenota.medialoader.data.storage.OldDownloadsPolicy
import com.domenota.medialoader.ui.components.NeutralTextButton
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Independent legacy-folder operation. No mutation on opening or inventory. */
@Composable
internal fun OldDownloadsRecoverySection(activeDownloadCount: Int, onBusyChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { MediaRepository.get(context) }
    val scope = rememberCoroutineScope()
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    var state by remember { mutableStateOf<OldDownloadInventory?>(null) }
    var status by remember { mutableStateOf("Инвентаризация не запускалась") }
    var busy by remember { mutableStateOf(false) }
    var selectedUri by remember { mutableStateOf<String?>(null) }
    var confirmedSources by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var showSkipped by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var grantAction by remember { mutableStateOf<String?>(null) }
    var grantBatches by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var grantIndex by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val available = !busy && grantAction == null && activeDownloadCount == 0
    val candidates = state?.candidates.orEmpty().filter { it.problem == null }
    val selected = candidates.firstOrNull { it.uri == selectedUri }
    val pending = state?.pending == true
    fun eligible(item: OldDownloadCandidate) = !item.missingHistory || confirmedSources
    suspend fun inspect() {
        state = repository.inspectOldDownloads()
        status = state!!.message
        if (selectedUri !in state!!.candidates.map { it.uri }) selectedUri = null
    }
    fun run(action: suspend () -> Unit) {
        if (busy || grantAction != null || activeDownloadCount != 0) return
        busy = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = "Операция остановлена: ${e.message ?: e.javaClass.simpleName}" }
            finally { busy = false }
        }
    }
    fun perform(action: String) = run {
        val result = when(action) {
            "trial" -> repository.runOldDownloadsRecovery(listOf(requireNotNull(selected)), true, confirmedSources) { status = it }
            "bulk" -> repository.runOldDownloadsRecovery(candidates.filter(::eligible), false, confirmedSources) { status = it }
            "resume" -> repository.resumeOldDownloadsRecovery { status = it }
            else -> { repository.confirmOldDownloadsTrial(); "Одиночная проверка подтверждена" }
        }
        inspect(); status = result
    }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) grantIndex++
        else { grantAction = null; grantBatches = emptyList(); status = "Разрешение записи не предоставлено. Перенос не запущен." }
    }
    LaunchedEffect(grantAction, grantIndex) {
        val action = grantAction ?: return@LaunchedEffect
        if (grantIndex >= grantBatches.size) {
            grantAction = null; grantBatches = emptyList()
            perform(action)
        } else try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                grantAction = null; grantBatches = emptyList()
                status = "Разрешение записи требует Android 11+"
                return@LaunchedEffect
            }
            val request = MediaStore.createWriteRequest(context.contentResolver, grantBatches[grantIndex].map(Uri::parse))
            grant.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } catch (e: Exception) { grantAction = null; grantBatches = emptyList(); status = "Запрос записи отклонён: ${e.message}" }
    }
    fun requestOrPerform(action: String) {
        val uris = when(action) {
            "trial" -> listOfNotNull(selected?.takeIf { it.needsWriteGrant }?.uri)
            "bulk" -> candidates.filter(::eligible).filter { it.needsWriteGrant }.map { it.uri }
            "resume" -> state?.pendingWriteUris.orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) perform(action)
        else { grantBatches = uris.distinct().chunked(2000); grantIndex = 0; grantAction = action }
    }
    LaunchedEffect(busy, grantAction) { onBusyChange(busy || grantAction != null) }
    DisposableEffect(Unit) { onDispose { onBusyChange(false) } }
    BackHandler(busy || grantAction != null) { }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Инвентаризация", style = MaterialTheme.typography.titleMedium)
                Text("Download/MediaLoader", style = MaterialTheme.typography.bodyMedium)
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { run { inspect() } }, enabled = available, modifier = Modifier.fillMaxWidth()) { Text("Проверить папку") }
                Text("Только чтение. Исходные даты, URI и содержимое сохраняются.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state != null) {
            val excluded = state!!.skipped.size + state!!.candidates.count { it.problem != null }
            if (state!!.diagnostics.isNotEmpty()) NeutralTextButton(onClick = { showDiagnostics = true }, enabled = !busy) { Text("Подробный отчёт") }
            if (excluded > 0) NeutralTextButton(onClick = { showSkipped = true }, enabled = !busy) { Text("Ограничения · $excluded") }
            if (pending) {
                Text("Незавершённая операция. Резерв и журнал сохранены.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                NeutralTextButton(onClick = { confirm = "resume" }, enabled = available) { Text("Продолжить по журналу") }
            } else {
                if (candidates.any { it.missingHistory }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmedSources, onCheckedChange = { confirmedSources = it }, enabled = available)
                        Text("Подтверждённый остаток ML: фото/видео Instagram, ADDICT и COTTON CANDY YouTube; прочее аудио — неизвестный источник.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
                Text("1 · Пробный перенос", style = MaterialTheme.typography.titleMedium)
                selected?.let {
                    Text(it.name, style = MaterialTheme.typography.bodyMedium)
                    Text("Исходная дата: ${dateFormat.format(Date(it.receivedMillis))}", style = MaterialTheme.typography.bodySmall)
                }
                NeutralTextButton(onClick = { picker = true }, enabled = available && candidates.isNotEmpty()) { Text("Выбрать файл (${candidates.size})") }
                NeutralTextButton(onClick = { confirm = "trial" }, enabled = available && selected?.let(::eligible) == true) { Text("Перенести один файл") }
                if (state!!.trialReady) {
                    Text("Одиночный перенос: ${state!!.trialName}\nДаты, SHA-256 и история подтверждены.", style = MaterialTheme.typography.bodySmall)
                    if (!state!!.trialConfirmed) {
                        Text("Аппаратная проверка: исходная дата и положение в галерее Xiaomi, наличие в «Загрузках».", style = MaterialTheme.typography.bodySmall)
                        NeutralTextButton(onClick = { confirm = "verify" }, enabled = available) { Text("Подтвердить результат проверки") }
                    }
                }
                HorizontalDivider()
                Text("2 · Массовое восстановление", style = MaterialTheme.typography.titleMedium)
                val bulk = candidates.filter(::eligible)
                Text(if (state!!.trialConfirmed) "Массовый режим доступен · ${RussianQuantity.FILE.count(bulk.size)}" else "Массовый режим закрыт", style = MaterialTheme.typography.bodySmall)
                NeutralTextButton(onClick = { confirm = "bulk" }, enabled = available && state!!.trialConfirmed && bulk.isNotEmpty()) { Text("Восстановить все оставшиеся (${bulk.size})") }
            }
        }
    }
    if (picker) AlertDialog(onDismissRequest = { picker = false }, title = { Text("Файл для одиночного переноса") },
        text = { LazyColumn(Modifier.heightIn(max = 360.dp)) { items(candidates, key = { it.uri }) { item ->
            Row(Modifier.fillMaxWidth().clickable { selectedUri = item.uri; picker = false }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = item.uri == selectedUri, onClick = { selectedUri = item.uri; picker = false })
                Column(Modifier.weight(1f)) {
                    Text(item.name)
                    Text("${dateFormat.format(Date(item.receivedMillis))} · ${item.bytes} Б", style = MaterialTheme.typography.bodySmall)
                    Text(if (item.missingHistory) "История отсутствует" else "Запись истории найдена", style = MaterialTheme.typography.bodySmall)
                    if (item.needsWriteGrant) Text("Требуется разрешение записи Android", style = MaterialTheme.typography.bodySmall)
                }
            }
        } } }, confirmButton = { NeutralTextButton(onClick = { picker = false }) { Text("Закрыть") } })
    if (showDiagnostics) AlertDialog(onDismissRequest = { showDiagnostics = false }, title = { Text("Диагностика переноса") },
        text = { LazyColumn(Modifier.heightIn(max = 420.dp)) { items(state?.diagnostics.orEmpty()) { Text(it, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall) } } },
        confirmButton = { NeutralTextButton(onClick = { showDiagnostics = false }) { Text("Закрыть") } })
    if (showSkipped) AlertDialog(onDismissRequest = { showSkipped = false }, title = { Text("Ограничения переноса") },
        text = { LazyColumn(Modifier.heightIn(max = 360.dp)) { items(state?.skipped.orEmpty() + state?.candidates.orEmpty().mapNotNull { c -> c.problem?.let { "${c.name} · $it" } }) { Text(it, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall) } } },
        confirmButton = { NeutralTextButton(onClick = { showSkipped = false }) { Text("Закрыть") } })
    confirm?.let { action ->
        val message = when(action) {
            "trial" -> "Один файл: ${selected?.name.orEmpty()}. Перенос существующего URI с проверкой исходных дат и восстановлением истории."
            "verify" -> "Дата, положение в галерее Xiaomi и запись в «Загрузках» проверены. Массовый режим станет доступен."
            "bulk" -> "Перенос ${candidates.count(::eligible)} оставшихся файлов. При несовпадении дат или содержимого серия остановится."
            else -> "Продолжение сохранённой операции с последнего подтверждённого этапа."
        }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("Подтверждение операции") }, text = { Text(message) },
            dismissButton = { NeutralTextButton(onClick = { confirm = null }) { Text("Отмена") } },
            confirmButton = { NeutralTextButton(onClick = {
                confirm = null
                requestOrPerform(action)
            }, enabled = available) { Text("Подтвердить") } })
    }
    if (busy) AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Проверка / перенос") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(status) } }, confirmButton = {})
}
