package com.domenota.medialoader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.RadioButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.domenota.medialoader.data.gapi.GapiKey
import com.domenota.medialoader.data.gapi.GapiKeyStore
import com.domenota.medialoader.ui.components.NeutralTextButton
import java.text.DateFormat
import java.util.Date

@Composable
fun GapiKeysDialog(
    store: GapiKeyStore,
    gateRevision: Any,
    onDismissRequest: () -> Unit,
) {
    var keys by remember(store) { mutableStateOf(store.snapshot()) }
    var nextKeyId by remember(store) { mutableStateOf(store.eligible().firstOrNull()?.id) }
    var menuKeyId by remember { mutableStateOf<String?>(null) }
    var primary by remember(store) { mutableStateOf(store.primaryMethod) }
    var primaryMenu by remember { mutableStateOf(false) }
    var youtubeReserve by remember(store) { mutableStateOf(store.youtubeReserveEnabled) }
    var fallback by remember(store) { mutableStateOf(if (primary == GapiKeyStore.PrimaryMethod.ACCOUNT) store.paidReserveEnabled else store.fallbackEnabled) }
    var help by remember { mutableStateOf(false) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GapiKey?>(null) }
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<GapiKey?>(null) }
    var balanceTarget by remember { mutableStateOf<GapiKey?>(null) }
    var limitInput by remember { mutableStateOf("") }
    var remainderInput by remember { mutableStateOf("") }
    var sharedWith by remember { mutableStateOf<String?>(null) }
    var balanceError by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        keys = store.snapshot()
        nextKeyId = store.eligible().firstOrNull()?.id
        youtubeReserve = store.youtubeReserveEnabled
        primary = store.primaryMethod
        fallback = if (primary == GapiKeyStore.PrimaryMethod.ACCOUNT) store.paidReserveEnabled else store.fallbackEnabled
    }
    fun mutate(action: () -> Boolean) {
        error = if (action()) null else "Не удалось сохранить изменение. Проверь данные и повтори."
        refresh()
    }
    LaunchedEffect(store, gateRevision) {
        while (true) { refresh(); kotlinx.coroutines.delay(1000) }
    }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text("GAPI: как подключить") },
        text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("1. Открой gapi.dev и нажми «Войти». Войди через Google или GitHub.")
            Text("2. В личном кабинете открой «Ключи API» и создай ключ. Скопируй его целиком.")
            Text("3. Вернись сюда, нажми «Добавить ключ», задай название и вставь ключ. Для приоритета перемести его выше.")
            Text("Баланс расчётный и учитывает запросы только с этого устройства. Точный остаток доступен в личном кабинете GAPI.")
            NeutralTextButton(onClick = { uriHandler.openUri("https://gapi.dev/ru/docs") }) { Text("Открыть GAPI") }
        } }, confirmButton = { NeutralTextButton(onClick = { help = false }) { Text("Понятно") } })
    // Always show masked built-in keys; developer settings must not control API availability.
    val visibleKeys = keys

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismissRequest) { Icon(Icons.Rounded.ArrowBack, "Назад") }
                    Text("Ключи GAPI", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = { help = true }) { Icon(Icons.Rounded.HelpOutline, "Справка GAPI") }
                    IconButton(enabled = store.storageAvailable, onClick = {
                        adding = true; name = ""; token = ""; error = null
                    }) { Icon(Icons.Rounded.Add, "Добавить ключ") }
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Расчётный баланс · только это устройство", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!store.storageAvailable) Text(
                        "Защищённое хранилище недоступно. GAPI отключён.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Основной метод Instagram и VK", Modifier.weight(1f))
                        Box {
                            NeutralTextButton(enabled = store.storageAvailable, onClick = { primaryMenu = true }) {
                                Text(if (primary == GapiKeyStore.PrimaryMethod.ACCOUNT) "Аккаунт" else "Ключи GAPI")
                            }
                            DropdownMenu(expanded = primaryMenu, onDismissRequest = { primaryMenu = false }) {
                                GapiKeyStore.PrimaryMethod.entries.forEach { method ->
                                    DropdownMenuItem(text = { Text(if (method == GapiKeyStore.PrimaryMethod.ACCOUNT) "Аккаунт" else "Ключи GAPI") },
                                        onClick = {
                                            primaryMenu = false
                                            store.primaryMethod = method
                                            refresh()
                                            if (primary != method) error = "Не удалось сохранить настройку"
                                        })
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Резервный способ")
                            Text(if (primary == GapiKeyStore.PrimaryMethod.ACCOUNT) "GAPI при подтверждённом отказе" else "Аккаунт при отказе GAPI", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = fallback, enabled = store.storageAvailable, onCheckedChange = {
                            if (primary == GapiKeyStore.PrimaryMethod.ACCOUNT) store.paidReserveEnabled = it
                            else store.fallbackEnabled = it
                            refresh()
                            if (fallback != it) error = "Не удалось сохранить настройку"
                        })
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Резервный для YouTube")
                            Text("yt-dlp → GAPI · 8 токенов за файл, 1 за список качеств", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = youtubeReserve, enabled = store.storageAvailable, onCheckedChange = {
                            store.youtubeReserveEnabled = it
                            refresh()
                            if (youtubeReserve != it) error = "Не удалось сохранить настройку"
                        })
                    }
                    if (youtubeReserve) Text("YouTube: " + (store.eligible().firstOrNull { (it.remaining ?: -1) >= 8 }?.name
                        ?: "нет ключа с подтверждённым остатком"), style = MaterialTheme.typography.bodySmall)
                    if (visibleKeys.isEmpty()) Text("Нет ключей GAPI", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    visibleKeys.forEachIndexed { index, key ->
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${index + 1}. ${key.name}", style = MaterialTheme.typography.titleSmall)
                                        Text("${if (key.builtIn) "Встроенный" else "Свой"} · ••••",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = key.enabled, enabled = store.storageAvailable, onCheckedChange = { enabled ->
                                        mutate { store.setEnabled(key.id, enabled) }
                                    })
                                    Box {
                                        IconButton(onClick = { menuKeyId = key.id }) { Icon(Icons.Rounded.MoreVert, "Действия ключа") }
                                        DropdownMenu(expanded = menuKeyId == key.id, onDismissRequest = { menuKeyId = null }) {
                                            DropdownMenuItem(text = { Text("Повысить приоритет") }, enabled = store.storageAvailable && index > 0,
                                                onClick = { menuKeyId = null; mutate { store.move(key.id, -1) } })
                                            DropdownMenuItem(text = { Text("Понизить приоритет") }, enabled = store.storageAvailable && index < visibleKeys.lastIndex,
                                                onClick = { menuKeyId = null; mutate { store.move(key.id, 1) } })
                                            DropdownMenuItem(text = { Text("Переименовать") }, enabled = store.storageAvailable, onClick = {
                                                menuKeyId = null; editing = key; name = key.name; token = ""; error = null
                                            })
                                            DropdownMenuItem(text = { Text("Изменить остаток") }, enabled = store.storageAvailable, onClick = {
                                                menuKeyId = null; balanceTarget = key
                                                limitInput = (key.monthlyLimit ?: 200).toString()
                                                remainderInput = key.remaining?.toString().orEmpty()
                                                sharedWith = keys.firstOrNull { it.id != key.id && it.balanceId == key.balanceId }?.id
                                                balanceError = null
                                            })
                                            if (key.invalid || key.exhaustedMonth == store.currentMonth() || key.pauseUntilMillis > System.currentTimeMillis()) {
                                                DropdownMenuItem(text = { Text("Сбросить локальный статус") }, enabled = store.storageAvailable,
                                                    onClick = { menuKeyId = null; mutate { store.resetStatus(key.id) } })
                                            }
                                            DropdownMenuItem(text = { Text("Удалить", color = MaterialTheme.colorScheme.error) }, enabled = store.storageAvailable,
                                                onClick = { menuKeyId = null; remove = key })
                                        }
                                    }
                                }
                                Text("Остаток: ${key.remaining?.toString() ?: "неизвестен"}${key.monthlyLimit?.let { " / $it" } ?: ""}")
                                if (key.remaining != null && key.monthlyLimit != null && key.monthlyLimit > 0) {
                                    LinearProgressIndicator(progress = { (key.remaining.toFloat() / key.monthlyLimit).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                                }
                                Text(if (!store.storageAvailable) "Хранилище недоступно" else if (nextKeyId == key.id && (primary == GapiKeyStore.PrimaryMethod.GAPI || fallback)) "Следующий доступный ключ" else keyStatus(key, store.currentMonth()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (key.invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                val linked = keys.filter { it.id != key.id && it.balanceId == key.balanceId }
                                if (linked.isNotEmpty()) Text("Общий счёт: ${linked.joinToString { it.name }}", style = MaterialTheme.typography.bodySmall)
                                key.lastUsage?.let { usage ->
                                    val timestamp = usage.substringBefore(" · ")
                                    val local = runCatching { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(java.time.Instant.parse(timestamp).toEpochMilli())) }.getOrNull()
                                    Text("Последний ответ счёта: ${local ?: "Дата неизвестна"}${usage.substringAfter(" · ", "").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                key.balanceCheckedAt?.let { Text("Сверено: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))}", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    if (adding || editing != null) AlertDialog(
        onDismissRequest = { adding = false; editing = null; token = ""; error = null },
        title = { Text(if (adding) "Добавить ключ GAPI" else "Название ключа") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it; error = null },
                    label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (adding) OutlinedTextField(
                    value = token, onValueChange = { token = it; error = null },
                    label = { Text("API ключ") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            NeutralTextButton(enabled = name.isNotBlank() && (!adding || token.isNotBlank()), onClick = {
                val saved = if (adding) store.add(name, token) else store.rename(editing!!.id, name)
                if (saved) {
                    token = ""; adding = false; editing = null; error = null; refresh()
                } else error = "Не удалось сохранить. Ключ должен быть уникальным и без пробелов."
            }) { Text("Сохранить") }
        },
        dismissButton = { NeutralTextButton(onClick = {
            token = ""; adding = false; editing = null; error = null
        }) { Text("Отмена") } },
    )
    balanceTarget?.let { key ->
        val limit = limitInput.toIntOrNull()
        val remaining = remainderInput.toIntOrNull()
        AlertDialog(onDismissRequest = { balanceTarget = null }, title = { Text("Остаток GAPI") },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Расчётный баланс · обновляется 1-го числа в 00:00 UTC (03:00 МСК).")
                OutlinedTextField(limitInput, { limitInput = it.filter(Char::isDigit); balanceError = null },
                    label = { Text("Месячный лимит") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(remainderInput, { remainderInput = it.filter(Char::isDigit); balanceError = null },
                    label = { Text("Осталось токенов") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                Text("Счёт GAPI", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(sharedWith == null, onClick = { sharedWith = null }); Text("Отдельный аккаунт")
                }
                keys.filter { it.id != key.id }.forEach { other ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(sharedWith == other.id, onClick = {
                            sharedWith = other.id
                            limitInput = (other.monthlyLimit ?: 200).toString()
                            remainderInput = other.remaining?.toString().orEmpty()
                        })
                        Text("Общий с «${other.name}»")
                    }
                }
                Text("Ключи одного аккаунта используют общий баланс. Укажи фактический остаток из кабинета.",style = MaterialTheme.typography.bodySmall)
                balanceError?.let { Text(it,color = MaterialTheme.colorScheme.error) }
            } }, confirmButton = {
                NeutralTextButton(enabled = limit != null && limit > 0 && remaining != null && remaining in 0..limit, onClick = {
                    if (store.setBalance(key.id,requireNotNull(limit),requireNotNull(remaining),sharedWith)) {
                        balanceTarget = null; refresh()
                    } else balanceError = "Не удалось сохранить баланс"
                }) { Text("Сохранить") }
            }, dismissButton = { NeutralTextButton({ balanceTarget = null }) { Text("Отмена") } })
    }
    remove?.let { key ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("Удалить ключ?") },
            text = { Text("«${key.name}» будет удалён из списка ключей GAPI.") },
            confirmButton = { NeutralTextButton(onClick = {
                mutate { store.remove(key.id) }; remove = null
            }) { Text("Удалить", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { NeutralTextButton(onClick = { remove = null }) { Text("Отмена") } },
        )
    }
}

private fun keyStatus(key: GapiKey, currentMonth: String): String = when {
    !key.enabled -> "Выключен"
    key.invalid -> "Ключ отклонён сервисом"
    key.exhaustedMonth == currentMonth || key.remaining == 0 -> "Месячный лимит исчерпан · восстановится в следующем месяце (UTC)"
    key.pauseUntilMillis > System.currentTimeMillis() ->
        "Пауза до ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(key.pauseUntilMillis))}"
    else -> "Готов к запросам"
}
