package com.domenota.medialoader.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.privatevault.PrivateMovePhase
import com.domenota.medialoader.data.privatevault.PrivateMoveProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** A modal input shield exists immediately; only its visible progress waits. */
@Composable
internal fun PrivateMoveProgressDialog(progress: StateFlow<PrivateMoveProgress>, busy: Boolean) {
    val observed by progress.collectAsStateWithLifecycle()
    // Capture the final receipt from an effect, never by reading the flow in
    // composition. Keep an already-expanded dialog alive during that handoff.
    val completion = remember(progress, busy) { mutableStateOf<PrivateMoveProgress?>(null) }
    LaunchedEffect(progress, busy) {
        if (!busy) completion.value = progress.value
    }
    val finalStatus = completion.value
    val status = finalStatus ?: observed
    var visible by remember(status.run) { mutableStateOf(false) }
    var details by remember(status.run) { mutableStateOf(false) }
    var confirmedFile by remember(status.run) { mutableIntStateOf(0) }
    val holdFinal = !busy && details && status.currentCompleted &&
        status.total > 0 && status.processed == status.total
    val awaitingFinal = !busy && finalStatus == null && visible && details
    LaunchedEffect(status.run, busy, holdFinal, awaitingFinal) {
        if (busy) {
            delay(300)
            visible = true
        } else if (!awaitingFinal) {
            // Only keep an already-visible expanded success checklist briefly.
            // Fast transfers must still finish without flashing a dialog.
            if (visible && holdFinal) delay(650)
            visible = false
        }
    }
    LaunchedEffect(status.run, status.lastCompletedFile, visible) {
        confirmedFile = if (visible) status.lastCompletedFile else 0
        if (confirmedFile > 0) {
            delay(650)
            confirmedFile = 0
        }
    }
    if (!busy && !(visible && (holdFinal || awaitingFinal))) return
    val showProgress = visible && status.total > 0 && (status.processed < status.total || status.currentCompleted)
    DisposableEffect(Unit) {
        AppLog.d("Navigation", "PRIVATE_MOVE_SHIELD mounted=true")
        onDispose { AppLog.d("Navigation", "PRIVATE_MOVE_SHIELD mounted=false") }
    }
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window, showProgress) {
            window?.setDimAmount(if (showProgress) 0.32f else 0f)
            onDispose { }
        }
        if (!showProgress) Box(Modifier.size(1.dp).testTag("private-move-input-shield"))
        else Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(24.dp).testTag("private-move-progress")) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                    }
                    Text("Перенос в личное", style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${status.processed} из ${status.total}", style = MaterialTheme.typography.headlineSmall)
                    Text(if (status.failed == 0) "уже перенесено" else "обработано", style = MaterialTheme.typography.bodySmall)
                }
                LinearProgressIndicator(progress = { if (status.total == 0) 0f else (status.processed.toFloat() / status.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
                Text(if (status.currentCompleted) "Файл перенесён" else privateMovePhaseLabel(status.phase), style = MaterialTheme.typography.titleMedium)
                if (status.current > 0) Text("Текущий файл · ${status.current} из ${status.total}", style = MaterialTheme.typography.bodySmall)
                if (status.failed > 0) Text("Ошибок: ${status.failed}", color = MaterialTheme.colorScheme.error)
                TextButton({ details = !details }, contentPadding = PaddingValues(0.dp)) {
                    Text("Что происходит")
                    Icon(if (details) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null)
                }
                if (details) {
                    // A StateFlow collector may skip the short currentCompleted
                    // emission between files. Display the durable success receipt,
                    // explicitly naming its file instead of marking the next one.
                    val previousConfirmed = !status.currentCompleted &&
                        confirmedFile > 0 && confirmedFile < status.current
                    if (previousConfirmed) Text("Файл $confirmedFile из ${status.total} · перенесён",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    val completed = status.currentCompleted || previousConfirmed
                    val copied = completed || status.phase.ordinal >= PrivateMovePhase.VERIFY.ordinal
                    val verified = completed || status.phase.ordinal >= PrivateMovePhase.PRIVACY.ordinal
                    PrivateMoveStep("Копия файла сохранена", copied)
                    PrivateMoveStep("Проверяем целостность копии", verified)
                    PrivateMoveStep("Удаление из общего доступа", completed)
                }
            }
        }
    }
}

@Composable
private fun PrivateMoveStep(label: String, done: Boolean) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (done) Icons.Rounded.Check else Icons.Rounded.RadioButtonUnchecked,
            if (done) "Выполнено: $label" else "Не завершено: $label", Modifier.size(18.dp),
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

private fun privateMovePhaseLabel(phase: PrivateMovePhase): String = when (phase) {
    PrivateMovePhase.WAITING -> "Подготавливаем перенос"
    PrivateMovePhase.IDENTITY -> "Проверяем доступ к файлу"
    PrivateMovePhase.COPY -> "Копируем файл"
    PrivateMovePhase.VERIFY -> "Проверяем копию"
    PrivateMovePhase.PRIVACY -> "Закрываем общий доступ"
    PrivateMovePhase.COMMIT -> "Сохраняем в личном"
    PrivateMovePhase.DELETE -> "Завершаем перенос"
}
