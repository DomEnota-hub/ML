package com.domenota.medialoader.data.tasks

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class TaskNotificationsTest {
    private fun row(status:TaskStatus=TaskStatus.RUNNING,wait:TaskWait?=null)=TaskSnapshot(
        taskId(TaskOwner.WAVEFORM,"fixture"),TaskKind.WAVEFORM,status,files=TaskProgress(7,10),wait=wait)
    @Test fun realCountersDistinguishCacheSkipsErrorsAndPausedWaitingStates() {
        val partial=row(TaskStatus.PARTIAL).copy(errors=1,details=TaskDetails(outcomes=TaskOutcomes(5,1,0,1),failure=TaskFailure.IO))
        val message=TaskNotifications.message(partial)
        assertTrue(message.text.contains("Из кеша: 5 · Создано: 1"))
        assertTrue(message.text.contains("Ошибок: 1"))
        assertFalse(message.text.contains("Пропущено: 0"))
        assertEquals("Скачан 1 файл",TaskNoticeText.result(1,1))
        assertEquals("Скачано 2 файла",TaskNoticeText.result(2,2))
        assertEquals("Скачано 5 файлов",TaskNoticeText.result(5,5))
        assertEquals("Скачано: 8 из 10 файлов · Ошибок: 2",TaskNoticeText.result(8,10,2))
        assertEquals("Отменено: 2",TaskNoticeText.result(0,2,cancelled=2))
        assertEquals("Нет обработанных файлов",TaskNoticeText.result(0,0))
        val expected=mapOf(0 to "файлов",1 to "файл",2 to "файла",4 to "файла",5 to "файлов",10 to "файлов",11 to "файлов",12 to "файлов",14 to "файлов",15 to "файлов",20 to "файлов",21 to "файл",22 to "файла",24 to "файла",25 to "файлов",100 to "файлов",101 to "файл",111 to "файлов",112 to "файлов",114 to "файлов",121 to "файл")
        expected.forEach{(n,form)->
            assertEquals("$n $form",RussianQuantity.FILE.count(n))
            assertEquals("$n $form",com.domenota.medialoader.core.model.RussianCounts.files(n))
        }
        assertEquals("Обработана 21 ссылка",RussianQuantity.LINK.action(21,"Обработана","Обработано"))
        assertEquals("Обработано 111 ссылок",RussianQuantity.LINK.action(111,"Обработана","Обработано"))
        assertEquals("1 из 21 папки",RussianQuantity.FOLDER.ratio(1,21))
        assertEquals("1 из 22 папок",RussianQuantity.FOLDER.ratio(1,22))
        assertEquals("21 публикации",RussianQuantity.PUBLICATION.genitive(21))
        assertEquals("1 объекта",RussianQuantity.OBJECT.genitive(1))
        assertEquals("21 объекта",RussianQuantity.OBJECT.genitive(21))
        assertEquals("22 объектов",RussianQuantity.OBJECT.genitive(22))
        assertEquals("111 объектов",RussianQuantity.OBJECT.genitive(111))
        assertEquals("22 объекта",RussianQuantity.OBJECT.count(22))
        assertEquals("111 публикаций",RussianQuantity.PUBLICATION.genitive(111))
        assertEquals("Найдена 1 группа",RussianQuantity.GROUP.action(1,"Найдена","Найдено"))
        assertEquals("Разрешена 21 категория",RussianQuantity.CATEGORY.action(21,"Разрешена","Разрешено"))
        assertEquals("Нет треков для обработки",TaskNotifications.message(row(TaskStatus.COMPLETE).copy(
            files=countProgress(0,0),details=TaskDetails(outcomes=TaskOutcomes()))).text)
        assertFalse(TaskNotifications.message(row(TaskStatus.CANCELLED).copy(files=countProgress(0,0))).text.contains("0 треков"))
        val lyrics=TaskNotifications.message(row(TaskStatus.COMPLETE).copy(kind=TaskKind.LYRICS,
            files=countProgress(3,3),details=TaskDetails(outcomes=TaskOutcomes(1,2,0,0))))
        assertTrue(lyrics.text.contains("Уже доступны: 1"))
        assertTrue(lyrics.text.contains("Получено: 2"))
        assertFalse(lyrics.text.contains("Из кеша"))
        assertEquals("Скачан 21 файл",TaskNoticeText.result(21,21))
        assertEquals("1 из 21 файла",RussianQuantity.FILE.ratio(1,21))
        assertEquals("Дубликаты не найдены",TaskNoticeText.duplicates(0,0))
        assertNull(message.percent)
        assertEquals(70,TaskNotifications.message(row()).percent)
        assertTrue(TaskNotifications.message(row(TaskStatus.WAITING,TaskWait.CHARGING)).title.contains("Зарядка"))
        assertTrue(TaskNotifications.message(row(TaskStatus.PAUSED)).title.contains("Пауза"))
        assertTrue(TaskNotifications.message(row(TaskStatus.PARTIAL)).title.contains("пропусками"))
        assertFalse(TaskNotifications.message(row(TaskStatus.COMPLETE)).title.contains("ошиб"))
    }
    @Test fun repeatedWaveformResultsReplaceNoticeButOtherJobsStayDistinct() {
        val first=row().copy(kind=TaskKind.WAVEFORM)
        val second=first.copy(id="b".repeat(64))
        assertEquals(TaskNotifications.completionAddress(first),TaskNotifications.completionAddress(second))
        assertNotEquals(TaskNotifications.completionAddress(first.copy(kind=TaskKind.MODEL)),
            TaskNotifications.completionAddress(second.copy(kind=TaskKind.MODEL)))
    }
    @Test fun iconsAreDistinctAndCompletionHasOnlyOneOwner() {
        assertEquals(TaskKind.entries.size,TaskKind.entries.map(TaskNotifications::icon).toSet().size)
        assertFalse(TaskNotifications.completionOwned(TaskKind.EXPORT))
        assertFalse(TaskNotifications.completionOwned(TaskKind.BATCH_EDIT))
        assertTrue(TaskNotifications.completionOwned(TaskKind.OCR))
        assertEquals(TaskKind.entries.toSet(),PushTopic.entries.mapNotNull{topic->TaskKind.entries.firstOrNull{it.name==topic.name}}.toSet())
        val old=PushSettings(enabled=true,legacyTasks=false)
        assertTrue(old.allows(PushTopic.DOWNLOAD,PushEvent.SUCCESS))
        assertTrue(old.allows(PushTopic.AUDIO_DUPLICATES,PushEvent.SUCCESS))
        assertFalse(old.allows(PushTopic.WAVEFORM,PushEvent.ERROR))
        val changed=old.copy(overrides=mapOf(PushSettings.key(PushTopic.WAVEFORM,PushEvent.ERROR) to true,
            PushSettings.key(PushTopic.DOWNLOAD,PushEvent.SUCCESS) to false))
        assertTrue(changed.allows(PushTopic.WAVEFORM,PushEvent.ERROR))
        assertFalse(changed.allows(PushTopic.WAVEFORM,PushEvent.SUCCESS))
        assertFalse(changed.allows(PushTopic.DOWNLOAD,PushEvent.SUCCESS))
        assertFalse(changed.copy(enabled=false).allows(PushTopic.WAVEFORM,PushEvent.ERROR))
        assertTrue(changed.available(PushTopic.WAVEFORM,PushEvent.ERROR,true,emptySet()))
        assertFalse(changed.available(PushTopic.WAVEFORM,PushEvent.ERROR,false,emptySet()))
        assertFalse(changed.available(PushTopic.WAVEFORM,PushEvent.ERROR,true,setOf("task-center-completion")))
        assertFalse(changed.copy(enabled=false).available(PushTopic.WAVEFORM,PushEvent.ERROR,true,emptySet()))
        assertEquals(TaskNoticeText.result(10,10),TaskNotifications.sample(PushTopic.DOWNLOAD,PushEvent.SUCCESS).text)
        PushTopic.entries.forEach{topic->PushEvent.entries.filter(topic::supports).forEach{event->assertTrue(TaskNotifications.sample(topic,event).title.isNotBlank())}}
        assertTrue(changed.copy(enabled=false).configured(PushTopic.WAVEFORM,PushEvent.ERROR))
        assertFalse(changed.allows(PushTopic.EXPORT,PushEvent.PROGRESS))
        assertEquals(PushEvent.ERROR,PushEvent.from(TaskStatus.PARTIAL))
        assertEquals(PushEvent.CANCEL,PushEvent.from(TaskStatus.CANCELLED))
        assertEquals(PushTopic.BULK,PushTopic.fromBatch("12345678-1234-1234-1234-123456789abc:https://example.org"))
        assertEquals(PushTopic.IG_SHARE,PushTopic.fromBatch("instagram_share_1"))
        assertEquals(PushTopic.PROFILE,PushTopic.fromBatch("instagram-profile-1"))
        assertEquals(PushTopic.DOWNLOAD,PushTopic.fromBatch("12345678-1234-1234-1234-123456789abc"))
    }
    @Test fun optionalPolicyRevokesExistingNoticesWithoutCancellingServiceNamespace() {
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager=context.getSystemService(android.app.NotificationManager::class.java)
        val channel="task-policy-test"
        manager.createNotificationChannel(android.app.NotificationChannel(channel,"Test",android.app.NotificationManager.IMPORTANCE_LOW))
        val notice=android.app.Notification.Builder(context,channel).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Test").build()
        val policy=TaskPushPreferences(context)
        policy.setEnabled(true)
        policy.set(PushTopic.WAVEFORM,PushEvent.ERROR,true)
        policy.set(PushTopic.WAVEFORM,PushEvent.SUCCESS,false)
        manager.notify(777,notice)
        policy.post(PushTopic.WAVEFORM,PushEvent.ERROR,"result",42,notice)
        assertTrue(manager.activeNotifications.any{it.tag?.startsWith("ml-push:WAVEFORM:ERROR:")==true})
        policy.set(PushTopic.WAVEFORM,PushEvent.ERROR,false)
        assertFalse(manager.activeNotifications.any{it.tag?.startsWith("ml-push:WAVEFORM:")==true})
        assertTrue(manager.activeNotifications.any{it.id==777&&it.tag==null})
        policy.post(PushTopic.WAVEFORM,PushEvent.SUCCESS,"result",42,notice)
        assertFalse(manager.activeNotifications.any{it.tag?.startsWith("ml-push:WAVEFORM:")==true})
        policy.set(PushTopic.WAVEFORM,PushEvent.ERROR,true)
        policy.post(PushTopic.WAVEFORM,PushEvent.ERROR,"result",42,notice)
        policy.setEnabled(false)
        assertFalse(manager.activeNotifications.any{it.tag?.startsWith("ml-push:")==true})
        assertTrue(manager.activeNotifications.any{it.id==777&&it.tag==null})
        assertTrue(TaskPushPreferences(context).state.value.configured(PushTopic.WAVEFORM,PushEvent.ERROR))
        policy.setEnabled(true)
        manager.cancel(777)
    }
    @Test fun notificationOnlyAcceptsOpaqueTaskIdsAndConsumptionIsRequestBound() {
        assertFalse(TaskNotificationNavigation.accept(Intent("other")))
        assertFalse(TaskNotificationNavigation.accept(Intent(TaskNotifications.OPEN_TASK).putExtra(TaskNotifications.EXTRA_TASK,"content://private")))
        assertTrue(TaskNotificationNavigation.accept(Intent(TaskNotifications.OPEN_TASK).putExtra(TaskNotifications.EXTRA_TASK,row().id)))
        val first=requireNotNull(TaskNotificationNavigation.request.value)
        assertTrue(TaskNotificationNavigation.accept(Intent(TaskNotifications.OPEN_TASK)))
        val second=requireNotNull(TaskNotificationNavigation.request.value)
        TaskNotificationNavigation.consume(first)
        assertEquals(second,TaskNotificationNavigation.request.value)
        TaskNotificationNavigation.consume(second)
        assertNull(TaskNotificationNavigation.request.value)
    }
    @Test fun staleOperationCannotCancelANewerRunWithTheSameTaskId() {
        val registry=TaskRegistry()
        val old=TaskCorrelation.create()
        val current=TaskCorrelation.create()
        var calls=0
        val task=row().copy(commands=setOf(TaskCommand.CANCEL),details=TaskDetails(correlation=current))
        registry.record(TaskOwner.WAVEFORM,task){calls++}
        assertFalse(registry.dispatchNotification(task.id,TaskCommand.CANCEL,old))
        assertEquals(0,calls)
        assertTrue(registry.dispatchNotification(task.id,TaskCommand.CANCEL,current))
        assertEquals(1,calls)
    }

}
