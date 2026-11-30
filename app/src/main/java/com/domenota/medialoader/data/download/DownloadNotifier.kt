package com.domenota.medialoader.data.download

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.data.tasks.*

/** One quiet progress notification per queue batch, independent of file names. */
class DownloadNotifier(private val context: Context) {
    fun update(batchId: String, items: List<DownloadEntity>) {
        val topic=PushTopic.fromBatch(batchId)
        val policy=TaskPushPreferences.get(context)
        if (items.isEmpty()) { policy.cancel(topic,"batch",batchId.hashCode());return }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val system = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) system.createNotificationChannel(NotificationChannel(
            CHANNEL, "Загрузки", NotificationManager.IMPORTANCE_LOW))
        val completed = items.count { it.state == DownloadState.COMPLETED }
        val active = items.any { it.state == DownloadState.QUEUED || it.state == DownloadState.RUNNING }
        val waiting = items.count { it.networkWait != null }
        val onlyWaiting = waiting > 0 && items.none { it.state == DownloadState.RUNNING ||
            (it.state == DownloadState.QUEUED && it.networkWait == null) }
        // The foreground owner already shows active queue progress. Keep only the distinct terminal batch result.
        if(active && ForegroundServiceObservation.isForegroundObserved()){
            policy.cancel(topic,"batch",batchId.hashCode());return
        }
        val failed=items.count{it.state==DownloadState.FAILED}
        val cancelled=items.count{it.state==DownloadState.CANCELLED}
        val rows=com.domenota.medialoader.data.tasks.DownloadTaskFeed.groups(items)
        val row=rows.singleOrNull()
        val title=when{
            onlyWaiting->"Загрузка · ожидание сети"
            active->"Загрузка файлов"
            failed>0&&completed==0->"Не удалось загрузить"
            cancelled>0&&completed==0->"Загрузка отменена"
            failed>0||cancelled>0->"Загрузка частично завершена"
            else->"Загрузка завершена"
        }
        val text=TaskNoticeText.result(completed,items.size,failed,cancelled,waiting,empty=if(active)"Загрузка файлов" else "Нет скачанных файлов")
        val builder=com.domenota.medialoader.data.tasks.TaskNotifications.decorate(
            NotificationCompat.Builder(context,CHANNEL),com.domenota.medialoader.data.tasks.TaskKind.DOWNLOAD,title,text)
            .setOnlyAlertOnce(true).setOngoing(active).setAutoCancel(!active)
            .setContentIntent(com.domenota.medialoader.data.tasks.TaskNotifications.open(context,row?.id))
        val notice=builder.build()
        val event=when{active->PushEvent.PROGRESS;failed>0->PushEvent.ERROR;cancelled>0&&completed==0->PushEvent.CANCEL;cancelled>0->PushEvent.ERROR;else->PushEvent.SUCCESS}
        policy.post(topic,event,"batch",batchId.hashCode(),notice)
    }

    private companion object { const val CHANNEL = "download_batches" }
}
