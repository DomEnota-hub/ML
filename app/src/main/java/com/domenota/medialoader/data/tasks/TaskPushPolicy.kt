package com.domenota.medialoader.data.tasks

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class PushEvent(val label:String) {
    PROGRESS("Во время обработки"), SUCCESS("При завершении"), ERROR("При ошибках"), CANCEL("При отмене");
    companion object {
        fun from(status:TaskStatus)=when(status){
            TaskStatus.COMPLETE->SUCCESS;TaskStatus.PARTIAL,TaskStatus.FAILED->ERROR;TaskStatus.CANCELLED->CANCEL;else->PROGRESS
        }
    }
}
internal enum class PushTopic(val label:String,val section:TaskSection?,val progress:Boolean,val legacyDirect:Boolean=false) {
    DOWNLOAD("Загрузка файлов",TaskSection.DOWNLOADS,true,true),
    BULK("Массовая загрузка",TaskSection.DOWNLOADS,true,true),
    PROFILE("Сканирование профиля",TaskSection.DOWNLOADS,true),
    COMMUNITY("Сканирование сообщества",TaskSection.DOWNLOADS,false),
    OCR("Распознавание текста",TaskSection.LIBRARY,true),
    VISUAL_DUPLICATES("Дубликаты фото и видео",TaskSection.LIBRARY,false),
    FILE_OPERATION("Операции с файлами",TaskSection.LIBRARY,false),
    WAVEFORM("Генерация звуковых волн",TaskSection.MUSIC,true),
    LOUDNESS("Анализ громкости",TaskSection.MUSIC,true),
    AUDIO_DUPLICATES("Дубликаты музыки",TaskSection.MUSIC,false),
    LYRICS("Поиск текстов песен",TaskSection.MUSIC,true),
    EXPORT("Экспорт",TaskSection.EDITORS,false,true),
    BATCH_EDIT("Пакетная обработка",TaskSection.EDITORS,false,true),
    MODEL("Загрузка AI-моделей",TaskSection.MODELS,true),
    IG_SHARE("Автообработка ссылок Instagram",null,true,true);
    fun supports(event:PushEvent)=event!=PushEvent.PROGRESS||progress
    fun defaultAllowed(event:PushEvent,legacyTasks:Boolean)=when {
        this==AUDIO_DUPLICATES||this==VISUAL_DUPLICATES -> event==PushEvent.SUCCESS||legacyTasks
        legacyDirect -> true
        else -> legacyTasks
    }
    /** Existing optional senders only. Foreground service channels are separate. */
    fun channels(event:PushEvent):Set<String> {
        if(!supports(event))return emptySet()
        return when(this) {
            DOWNLOAD,BULK->setOf("download_batches")
            PROFILE,COMMUNITY->if(event==PushEvent.PROGRESS)setOf("download_batches") else setOf("download_batches","task-center-completion")
            IG_SHARE->if(event==PushEvent.CANCEL)setOf("download_batches") else setOf("instagram_automatic_share","download_batches")
            AUDIO_DUPLICATES->if(event==PushEvent.SUCCESS)setOf("duplicate_scan") else setOf("task-center-completion")
            VISUAL_DUPLICATES->if(event==PushEvent.SUCCESS)setOf("visual_duplicate_scan") else setOf("task-center-completion")
            EXPORT,BATCH_EDIT->setOf("media_processing")
            else->setOf(if(event==PushEvent.PROGRESS)"task-center-progress" else "task-center-completion")
        }
    }
    companion object {
        fun from(kind:TaskKind)=valueOf(kind.name)
        private val bulk=Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}:.+$")
        fun fromBatch(key:String)=when {
            key.startsWith("instagram_share_")->IG_SHARE
            key.startsWith("instagram-profile-")->PROFILE
            key.startsWith("vk-community-")->COMMUNITY
            bulk.matches(key)->BULK
            else->DOWNLOAD
        }
    }
}
internal data class PushSettings(val enabled:Boolean=true,val legacyTasks:Boolean=false,val overrides:Map<String,Boolean> = emptyMap()) {
    fun configured(topic:PushTopic,event:PushEvent):Boolean=topic.supports(event)&&
        (overrides[key(topic,event)]?:topic.defaultAllowed(event,legacyTasks))
    fun allows(topic:PushTopic,event:PushEvent)=enabled&&configured(topic,event)
    fun available(topic:PushTopic,event:PushEvent,systemAllowed:Boolean,blocked:Set<String>):Boolean =
        systemAllowed&&allows(topic,event)&&topic.channels(event).any{it !in blocked}
    companion object { fun key(topic:PushTopic,event:PushEvent)="${topic.name}.${event.name}" }
}
/** The only optional notification sender. Never controls foreground lifetimes, MediaSession,
 * history or an executor. Existing Android channels and permission remain authoritative. */
internal class TaskPushPreferences internal constructor(private val context:Context) {
    private val ui=context.getSharedPreferences("ui",Context.MODE_PRIVATE)
    private val legacy=context.getSharedPreferences("task-center-settings",Context.MODE_PRIVATE)
    private val prefs=context.getSharedPreferences("task-push-policy-v1",Context.MODE_PRIVATE)
    private val manager=context.getSystemService(NotificationManager::class.java)
    private val mutable=MutableStateFlow(read())
    val state=mutable.asStateFlow()
    private val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_->refresh() }
    init {
        ui.registerOnSharedPreferenceChangeListener(listener)
        prefs.registerOnSharedPreferenceChangeListener(listener)
        // Remove old optional, untyped notices on first use; never cancel a service notice.
        if(!prefs.getBoolean("migrated",false)) {
            runCatching { manager.activeNotifications.filter { n ->
                val flags=n.notification.flags
                flags and Notification.FLAG_FOREGROUND_SERVICE==0 &&
                    (n.notification.channelId in setOf("download_batches","task-center-progress","task-center-completion") ||
                        (n.notification.channelId=="duplicate_scan"&&n.id==8294) ||
                        (n.notification.channelId=="visual_duplicate_scan"&&n.id==8394) ||
                        (n.notification.channelId=="media_processing"&&n.id==8491&&flags and Notification.FLAG_ONGOING_EVENT==0) ||
                        (n.notification.channelId=="instagram_automatic_share"&&n.id==18212))
            }.forEach{manager.cancel(it.tag,it.id)} }
            prefs.edit().putBoolean("migrated",true).apply()
        }
        refresh()
    }
    private fun read()=PushSettings(ui.getBoolean("notifications",true),legacy.getBoolean("notifications",false),
        prefs.all.mapNotNull{(k,v)->if(v is Boolean && '.' in k)k to v else null}.toMap())
    @Synchronized private fun refresh() {
        val next=read();mutable.value=next
        runCatching { manager.activeNotifications.forEach { n ->
            if(n.notification.flags and Notification.FLAG_FOREGROUND_SERVICE!=0)return@forEach
            val parts=n.tag?.split(':',limit=4)?:return@forEach
            if(parts.size!=4||parts[0]!="ml-push")return@forEach
            val topic=PushTopic.entries.firstOrNull{it.name==parts[1]}?:return@forEach
            val event=PushEvent.entries.firstOrNull{it.name==parts[2]}?:return@forEach
            if(!next.allows(topic,event))manager.cancel(n.tag,n.id)
        } }
    }
    @Synchronized fun setEnabled(enabled:Boolean){ui.edit().putBoolean("notifications",enabled).apply();refresh()}
    @Synchronized fun set(topic:PushTopic,event:PushEvent,allowed:Boolean){
        if(!topic.supports(event))return
        prefs.edit().putBoolean(PushSettings.key(topic,event),allowed).apply();refresh()
    }
    private fun tag(topic:PushTopic,event:PushEvent,base:String)="ml-push:${topic.name}:${event.name}:$base"
    @Synchronized fun cancel(topic:PushTopic,base:String,id:Int) {
        runCatching { PushEvent.entries.forEach{manager.cancel(tag(topic,it,base),id)} }
    }
    @android.annotation.SuppressLint("MissingPermission") // canPost and Android's channel/app permission are checked before notify.
    @Synchronized fun post(topic:PushTopic,event:PushEvent,base:String,id:Int,notice:Notification) {
        runCatching {
            if(notice.flags and Notification.FLAG_FOREGROUND_SERVICE!=0)return
            // Same logical address must not keep an older progress or result notification.
            PushEvent.entries.filter{it!=event}.forEach{manager.cancel(tag(topic,it,base),id)}
            val current=read()
            if(!current.allows(topic,event)||!TaskNotifications.canPost(context)||
                !NotificationManagerCompat.from(context).areNotificationsEnabled()||
                manager.getNotificationChannel(notice.channelId)?.importance==NotificationManager.IMPORTANCE_NONE) {
                manager.cancel(tag(topic,event,base),id);return
            }
            manager.notify(tag(topic,event,base),id,notice)
        }
    }
    companion object {
        @Volatile private var instance:TaskPushPreferences?=null
        fun get(context:Context):TaskPushPreferences=instance?:synchronized(this){
            instance?:TaskPushPreferences(context.applicationContext).also{instance=it}
        }
    }
}
