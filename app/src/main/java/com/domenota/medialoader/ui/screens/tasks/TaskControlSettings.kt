package com.domenota.medialoader.ui.screens.tasks

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.domenota.medialoader.core.recognition.MusicRecognitionMode
import com.domenota.medialoader.data.playback.MusicLoudnessPreferences
import com.domenota.medialoader.data.playback.WaveformAutomation
import com.domenota.medialoader.data.playback.WaveformMode
import com.domenota.medialoader.data.tasks.*
import com.domenota.medialoader.ui.components.AppNotice
import com.domenota.medialoader.ui.screens.gallery.GalleryOcrController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ControlPage(val label:String) {
    ROOT("Настройки Центра задач"), PROCESSES("Фоновые процессы"), WAVE("Звуковые волны"),
    RECOGNITION("Распознавание музыки"), PUSH("Уведомления телефона"), CHANNELS("Служебные уведомления"), PREVIEW("Предпросмотр шторки");
    fun parent()=when(this){WAVE,RECOGNITION->PROCESSES;CHANNELS,PREVIEW->PUSH;else->ROOT}
}
private fun recognitionLabel(mode:MusicRecognitionMode)=when(mode){MusicRecognitionMode.AUTO->"Автоматически";MusicRecognitionMode.MANUAL->"Только вручную";MusicRecognitionMode.OFF->"Выключено"}
private fun systemAllowed(context:Context)=TaskNotifications.canPost(context)&&NotificationManagerCompat.from(context).areNotificationsEnabled()
private fun openChannels(context:Context,channel:String?=null) {
    val manager=context.getSystemService(NotificationManager::class.java)
    val actual=channel?.takeIf{manager.getNotificationChannel(it)!=null}
    val intent=Intent(if(actual!=null)Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)
        if(actual!=null)putExtra(Settings.EXTRA_CHANNEL_ID,actual)
    }
    if(runCatching{context.startActivity(intent)}.isFailure)AppNotice.post(context,"Не удалось открыть настройки Android")
}
private val serviceChannels=listOf(
    "Загрузки, массовые загрузки и Shazam" to "active_download_service",
    "Сканирование профилей Instagram" to "instagram-profile",
    "Сканирование сообществ VK" to "vk-community",
    "Проверка избранного VK" to "vk-favorite-check",
    "Дубликаты музыки" to "duplicate_scan",
    "Дубликаты фото и видео" to "visual_duplicate_scan",
    "Безопасный перенос файлов" to "folder_visibility_transfer_v1",
    "Обработка медиа" to "media_processing",
    "Автообработка Instagram" to "instagram_automatic_share",
    "Музыкальный плеер" to null,
    "Плавающее видео" to "floating_video"
)

@Composable internal fun TaskControlSettingsScreen(ocr:GalleryOcrController?,recognitionMode:MusicRecognitionMode,
    onRecognitionModeChange:(MusicRecognitionMode)->Unit,initialPage:ControlPage=ControlPage.ROOT,onClose:()->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext
    val scope=rememberCoroutineScope()
    val value by TaskHistoryStore.settings.collectAsStateWithLifecycle()
    val policy=remember(app){TaskPushPreferences.get(app)}
    val push by policy.state.collectAsStateWithLifecycle()
    val waveform by WaveformAutomation.state.collectAsStateWithLifecycle()
    val tasks by TaskCenter.registry.tasks.collectAsStateWithLifecycle()
    val loudness=remember(app){MusicLoudnessPreferences.get(app)}
    val loudnessEnabled by loudness.enabled.collectAsStateWithLifecycle()
    var pageName by rememberSaveable{mutableStateOf(initialPage.name)}
    val page=ControlPage.valueOf(pageName)
    fun go(next:ControlPage){pageName=next.name}
    fun back(){if(page==ControlPage.ROOT)onClose() else go(page.parent())}
    BackHandler(enabled=page!=ControlPage.ROOT){back()}
    LaunchedEffect(app){withContext(Dispatchers.IO){WaveformAutomation.read(app)}}
    var waveBusy by remember{mutableStateOf(false)}
    fun waveAction(action:()->Boolean){
        if(waveBusy)return
        waveBusy=true
        scope.launch {
            try {
                val ok=withContext(Dispatchers.IO){action()}
                if(!ok)AppNotice.post(context,"Не удалось изменить настройку")
            } catch(e:CancellationException){throw e} catch(_:Exception){AppNotice.post(context,"Не удалось выполнить действие")}
            finally{waveBusy=false}
        }
    }
    val waveActive=tasks.firstOrNull{it.kind==TaskKind.WAVEFORM&&!it.idle&&!it.status.terminal}
    val wavePending=waveform.manual!=null||waveActive!=null
    val last=TaskCenterPresentation.latestConfirmed(tasks,TaskKind.WAVEFORM)
    var allowed by remember{mutableStateOf(systemAllowed(context))}
    var channelRevision by remember{mutableIntStateOf(0)}
    val owner=LocalLifecycleOwner.current
    DisposableEffect(owner,context) {
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME){allowed=systemAllowed(context);channelRevision++}}
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer)}
    }
    var openGroups by rememberSaveable{mutableStateOf(arrayListOf(TaskSection.MUSIC.name))}
    var openTopics by rememberSaveable{mutableStateOf(arrayListOf(PushTopic.WAVEFORM.name))}
    var confirm by remember{mutableStateOf(false)}
    var retentionMenu by remember{mutableStateOf(false)}
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Очистить историю задач?")},
        text={Text("Файлы, результаты и история загрузок сохранятся.")},
        confirmButton={TextButton({TaskCenter.registry.clearHistory();confirm=false}){Text("Очистить",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton({confirm=false}){Text("Отмена")}})
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(::back){Icon(Icons.AutoMirrored.Rounded.ArrowBack,"Назад")}
            Text(page.label,Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
        }
        key(page){LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            when(page){
                ControlPage.ROOT->{
                    item { ControlGroup("Управление задачами") {
                        ControlLink("Фоновые процессы","Звуковые волны: ${waveform.mode.label}",Icons.Rounded.Tune){go(ControlPage.PROCESSES)}
                        HorizontalDivider()
                        val count=PushTopic.entries.count{topic->PushEvent.entries.any{push.configured(topic,it)}}
                        ControlLink("Уведомления телефона",when{!allowed->"Запрещено Android";!push.enabled->"Необязательные уведомления отключены";else->"Разрешено категорий: $count"},Icons.Rounded.Notifications){go(ControlPage.PUSH)}
                    } }
                    item { ControlGroup("Текущие параметры") {
                        if(ocr!=null){ControlSwitch("OCR только при зарядке","Условие фоновой индексации",value.charging||ocr.chargeOnly,enabled=!value.charging,onChange=ocr::updateChargeOnly);HorizontalDivider()}
                        ControlSwitch("Учитывать энергосбережение","Для автоматических задач",value.batterySaver){TaskHistoryStore.update(value.copy(batterySaver=it))}
                    } }
                    item { ControlGroup("История") {
                        Box {
                            ControlLink("Хранение истории",if(value.retention==0)"Без ограничений" else "${value.retention} дн."){retentionMenu=true}
                            DropdownMenu(expanded=retentionMenu,onDismissRequest={retentionMenu=false}){
                                TaskSettings.RETENTION.forEach{days->DropdownMenuItem(text={Text(if(days==0)"Без ограничений" else "$days дн.")},onClick={retentionMenu=false;TaskHistoryStore.update(value.copy(retention=days))})}
                            }
                        }
                        HorizontalDivider()
                        TextButton({confirm=true}){Text("Очистить историю задач",color=MaterialTheme.colorScheme.error)}
                    } }
                }
                ControlPage.PROCESSES->{
                    item { ControlGroup("Музыка") {
                        ControlLink("Генерация звуковых волн",waveform.mode.label,Icons.Rounded.GraphicEq){go(ControlPage.WAVE)}
                        HorizontalDivider();ControlSwitch("Выравнивание громкости","Текущий и следующий трек",loudnessEnabled,onChange=loudness::setEnabled)
                        HorizontalDivider();ControlLink("Распознавание музыки (Shazam)",recognitionLabel(recognitionMode)){go(ControlPage.RECOGNITION)}
                        HorizontalDivider();ControlText("Дубликаты музыки и тексты песен","По твоей команде")
                    } }
                    item { ControlGroup("Медиатека") {
                        if(ocr!=null){
                            ControlSwitch("Фоновое распознавание текста","Сохранённый индекс остаётся доступен",ocr.enabled){if(it!=ocr.enabled)ocr.toggle()}
                            HorizontalDivider();ControlSwitch("OCR только при зарядке","Для фонового распознавания",value.charging||ocr.chargeOnly,enabled=!value.charging,onChange=ocr::updateChargeOnly)
                            HorizontalDivider()
                        }else ControlText("Распознавание текста","Недоступно в текущем состоянии")
                        ControlText("Дубликаты фото и видео","По твоей команде")
                    } }
                    item { ControlGroup("Условия фоновой работы") {
                        ControlSwitch("Только при зарядке","OCR и автоматические звуковые волны",value.charging){TaskHistoryStore.update(value.copy(charging=it))}
                        HorizontalDivider();ControlSwitch("Учитывать энергосбережение","Автоматические задачи ожидают условий",value.batterySaver){TaskHistoryStore.update(value.copy(batterySaver=it))}
                    } }
                    item { ControlHint("Обновление каталога, проверки доступа и сохранности файлов не блокируются.") }
                }
                ControlPage.WAVE->{
                    item { ControlGroup("Автоматический запуск") {
                        WaveformMode.entries.forEachIndexed{index,mode->
                            if(index>0)HorizontalDivider()
                            ControlChoice(mode.label,when(mode){WaveformMode.MANUAL->"Без запуска при открытии приложения, изменениях каталога и по таймеру";WaveformMode.CHANGED->"Только файлы без актуальной волны";WaveformMode.PERIODIC->"Проверка библиотеки каждые 6 часов"},waveform.mode==mode,!waveBusy){waveAction{WaveformAutomation.change(app,mode)}}
                        }
                    } }
                    item { ControlHint("Сохранённые волны остаются доступны. В открытом плеере и редакторе волна строится при необходимости.") }
                    item { ControlGroup(if(wavePending)"Текущая проверка" else "Последний результат") {
                        val row=waveActive?:last.takeUnless{wavePending}
                        if(row!=null){
                            ControlText(TaskCenterPresentation.title(row),row.status.label)
                            TaskCenterPresentation.progressText(row)?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
                            row.files?.fraction?.let{LinearProgressIndicator(progress={it},modifier=Modifier.fillMaxWidth().padding(vertical=8.dp))}
                            row.details?.outcomes?.let{outcome->
                                ControlHint("Создано: ${outcome.generated} · В кэше: ${outcome.cached} · Пропущено: ${outcome.skipped}")
                                if(outcome.failed>0)Text("Ошибки обработки: ${outcome.failed}",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium)
                            }
                        } else ControlText(if(wavePending)"Ручная проверка в очереди" else "Нет сохранённых результатов",if(wavePending)"Ожидание запуска Android" else "")
                        Spacer(Modifier.height(8.dp))
                        if(wavePending)OutlinedButton(onClick={waveAction{WaveformAutomation.stop(app)}},enabled=!waveBusy,modifier=Modifier.fillMaxWidth()){Text("Остановить")}
                        else {
                            Button(onClick={waveAction{WaveformAutomation.begin(app,false)}},enabled=!waveBusy,modifier=Modifier.fillMaxWidth()){Text("Запустить вручную")}
                            if((last?.details?.outcomes?.failed?:0)>0)OutlinedButton(onClick={waveAction{WaveformAutomation.begin(app,true)}},enabled=!waveBusy,modifier=Modifier.fillMaxWidth()){Text("Повторить ошибки")}
                        }
                    } }
                    item { ControlHint("Неизменившиеся проблемные файлы повторно обрабатываются только по твоей команде.") }
                }
                ControlPage.RECOGNITION->{
                    item { ControlGroup("Режим Shazam") {
                        listOf(MusicRecognitionMode.MANUAL,MusicRecognitionMode.AUTO,MusicRecognitionMode.OFF).forEachIndexed{index,mode->
                            if(index>0)HorizontalDivider()
                            ControlChoice(recognitionLabel(mode),when(mode){MusicRecognitionMode.MANUAL->"Распознавать после твоей команды";MusicRecognitionMode.AUTO->"После загрузки определить трек и записать метаданные";MusicRecognitionMode.OFF->"Не обращаться к сервису распознавания"},recognitionMode==mode){onRecognitionModeChange(mode)}
                        }
                    } }
                }
                ControlPage.PUSH->{
                    item { ControlGroup(null) {
                        ControlSwitch("Уведомления приложения",if(push.enabled)"Необязательные push разрешены" else "Необязательные push отключены",push.enabled,onChange=policy::setEnabled)
                        HorizontalDivider();ControlLink("Разрешение Android",if(allowed)"Уведомления разрешены" else "Запрещено системой"){openChannels(context)}
                    } }
                    item { Text("Категории",style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                    (TaskSection.entries.map{it.name to it.label}+listOf("OTHER" to "Другие уведомления")).forEach{(group,title)->
                        item("push-$group") {
                            val topics=PushTopic.entries.filter{(it.section?.name?:"OTHER")==group}
                            val expanded=group in openGroups
                            ControlGroup(null) {
                                ControlExpand(title,"${topics.count{topic->PushEvent.entries.any{push.configured(topic,it)}}} из ${topics.size} типов разрешено",expanded,TaskSection.entries.firstOrNull{it.name==group}){openGroups=ArrayList(if(expanded)openGroups-group else openGroups+group)}
                                if(expanded) {
                                    topics.forEach{topic->
                                        HorizontalDivider()
                                        val opened=topic.name in openTopics
                                        val enabled=PushEvent.entries.filter{push.configured(topic,it)}
                                        ControlExpand(topic.label,if(!push.enabled||!allowed)"Отключены общим разрешением" else if(enabled.isEmpty())"Запрещены" else enabled.joinToString(" · "){when(it){PushEvent.PROGRESS->"Ход";PushEvent.SUCCESS->"Готово";PushEvent.ERROR->"Ошибки";PushEvent.CANCEL->"Отмена"}},opened){openTopics=ArrayList(if(opened)openTopics-topic.name else openTopics+topic.name)}
                                        if(opened)Column(Modifier.padding(start=12.dp)){
                                            PushTopicControls(topic,push,push.enabled&&allowed,{event,on->policy.set(topic,event,on)}){go(ControlPage.CHANNELS)}
                                        }
                                    }
                                    if(group==TaskSection.MUSIC.name){HorizontalDivider();ControlLink("Распознавание музыки (Shazam)","Служебное уведомление Android"){openChannels(context,"active_download_service")}}
                                    if(group=="OTHER"){HorizontalDivider();ControlLink("Проверка избранного VK","Служебное уведомление Android"){openChannels(context,"vk-favorite-check")}}
                                }
                            }
                        }
                    }
                    item { ControlGroup("Дополнительно") {
                        ControlLink("Служебные уведомления","Активные сервисы и плеер"){go(ControlPage.CHANNELS)}
                        HorizontalDivider();ControlLink("Предпросмотр шторки","Примеры выбранных разрешений"){go(ControlPage.PREVIEW)}
                    } }
                    item { ControlHint("Запрет уведомлений не влияет на задачи и их историю.") }
                }
                ControlPage.CHANNELS->{
                    item { ControlHint("Android требует уведомление для работающего foreground-сервиса. Управляй его системным каналом; ML не останавливает сервис ради скрытия уведомления.") }
                    item { ControlGroup(null) {
                        val manager=context.getSystemService(NotificationManager::class.java)
                        // Re-read channel state when returning from Android settings.
                        val channels=remember(channelRevision,context){serviceChannels.associate{(title,id)->title to id?.let{manager.getNotificationChannel(it)}}}
                        serviceChannels.forEachIndexed{index,(title,id)->
                            if(index>0)HorizontalDivider()
                            val channel=channels[title]
                            ControlLink(title,when{!allowed->"Запрещено Android";channel==null->"Настройки приложения Android";channel.importance==NotificationManager.IMPORTANCE_NONE->"Запрещено каналом";else->"Разрешено каналом"}){openChannels(context,id)}
                        }
                    } }
                }
                ControlPage.PREVIEW->{
                    item { ControlHint("Демонстрационные уведомления, не отправляются в телефон.") }
                    val samples=listOf(Triple(PushTopic.DOWNLOAD,PushEvent.SUCCESS,"Видео сохранено"),Triple(PushTopic.WAVEFORM,PushEvent.ERROR,"Ошибки обработки: 4"),Triple(PushTopic.EXPORT,PushEvent.SUCCESS,"Файл сохранён"),Triple(PushTopic.OCR,PushEvent.PROGRESS,"468 из 10847 фото"),Triple(PushTopic.LOUDNESS,PushEvent.SUCCESS,"Завершено"))
                    val visible=samples.filter{(topic,event,_)->allowed&&push.allows(topic,event)}
                    if(visible.isEmpty())item { ControlHint("Нет разрешённых примеров уведомлений") }
                    visible.forEach{(topic,event,body)->item("sample-${topic.name}"){ControlGroup(null){Text("MediaLoader · пример",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);ControlText(topic.label+" · "+event.label,body)}}}
                    item { OutlinedButton(onClick={go(ControlPage.PUSH)},modifier=Modifier.fillMaxWidth()){Text("Изменить разрешения")} }
                }
            }
        }}
    }
}
@Composable internal fun PushTopicControls(topic:PushTopic,settings:PushSettings,enabled:Boolean,onChange:(PushEvent,Boolean)->Unit,onChannels:()->Unit){
    PushEvent.entries.forEach{event->
        if(topic.supports(event))ControlSwitch(event.label,"",settings.configured(topic,event),enabled){onChange(event,it)}
        else ControlLink("Ход работы","Служебное уведомление Android",onClick=onChannels)
    }
}
@Composable private fun ControlGroup(title:String?,content:@Composable ColumnScope.()->Unit){
    Column {
        title?.let{Text(it,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(bottom=6.dp))}
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainerLow){Column(Modifier.padding(horizontal=12.dp,vertical=4.dp),content=content)}
    }
}
@Composable private fun ControlHint(text:String){Text(text,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(horizontal=4.dp,vertical=4.dp))}
@Composable private fun ControlText(title:String,subtitle:String){Column(Modifier.padding(vertical=8.dp)){Text(title,style=MaterialTheme.typography.bodyLarge);if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
@Composable private fun ControlLink(title:String,subtitle:String,icon:ImageVector?=null,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        icon?.let{CategoryIcon(it,MaterialTheme.colorScheme.primary)}
        Box(Modifier.weight(1f)){ControlText(title,subtitle)};Icon(Icons.Rounded.ChevronRight,"Открыть",tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun ControlExpand(title:String,subtitle:String,expanded:Boolean,section:TaskSection?=null,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=onClick).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        section?.let{CategoryIcon(sectionIcon(it),sectionColor(it))}
        Box(Modifier.weight(1f)){ControlText(title,subtitle)};Icon(if(expanded)Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,if(expanded)"Свернуть" else "Развернуть",tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun ControlSwitch(title:String,subtitle:String,checked:Boolean,enabled:Boolean=true,onChange:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Box(Modifier.weight(1f)){ControlText(title,subtitle)}
        Switch(checked,onChange,modifier=Modifier.semantics{contentDescription=title},enabled=enabled,colors=SwitchDefaults.colors(uncheckedThumbColor=MaterialTheme.colorScheme.onSurfaceVariant,uncheckedTrackColor=MaterialTheme.colorScheme.surfaceVariant,uncheckedBorderColor=MaterialTheme.colorScheme.outline))
    }
}
@Composable private fun ControlChoice(title:String,subtitle:String,selected:Boolean,enabled:Boolean=true,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled,onClick=onClick).heightIn(min=64.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        RadioButton(selected,onClick=null,enabled=enabled);Box(Modifier.weight(1f)){ControlText(title,subtitle)}
    }
}
