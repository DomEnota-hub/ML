package com.domenota.medialoader.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.domenota.medialoader.ui.components.AppNotice
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.storage.SavedFilePresence
import com.domenota.medialoader.data.storage.SavedFileStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun DownloadEntity.mimeType(): String = when (mediaType) {
    MediaType.VIDEO -> "video/mp4"
    MediaType.AUDIO -> if (originalName.endsWith(".m4a", ignoreCase = true)) "audio/mp4" else "audio/mpeg"
    MediaType.PHOTO -> "image/jpeg"
}

/** Verify existence on IO on every user action; the screen's cached status may be stale. */
private fun withAvailableFile(
    context: Context,
    entity: DownloadEntity,
    action: String,
    block: (Uri) -> Unit,
) {
    CoroutineScope(Dispatchers.Main.immediate).launch {
        val status = withContext(Dispatchers.IO) {
            SavedFilePresence.check(context.applicationContext, entity.savedUri)
        }
        if (status != SavedFileStatus.PRESENT) {
            AppLog.w("History", "$action aborted · id=${entity.id} · status=$status")
            AppNotice.post(context,
                if (status == SavedFileStatus.MISSING) "Файл отсутствует на устройстве"
                else "Не удалось получить доступ к файлу")
            return@launch
        }
        val uri = entity.savedUri?.let(Uri::parse) ?: return@launch
        try {
            val shareUri=if(uri.scheme=="file" && com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess.granted() &&
                withContext(Dispatchers.IO) { runCatching { com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess.store().owns(java.io.File(requireNotNull(uri.path))) }.getOrDefault(false) })
                androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.photo-tools",java.io.File(requireNotNull(uri.path))) else uri
            block(shareUri)
        } catch (error: Exception) {
            AppLog.w("History",
                "$action failed · id=${entity.id} · ${error.javaClass.simpleName}: ${error.message.orEmpty().take(160)}")
            AppNotice.post(context, when (error) {
                is ActivityNotFoundException -> "Не найдено приложение для открытия файла"
                else -> "Не удалось ${if (action == "Open") "открыть" else "отправить"} файл"
            })
        }
    }
}

fun openSavedFile(context: Context, entity: DownloadEntity) {
    withAvailableFile(context, entity, "Open") { uri ->
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entity.mimeType())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}

fun shareSavedFile(context: Context, entity: DownloadEntity) {
    withAvailableFile(context, entity, "Share") { uri ->
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = entity.mimeType()
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Поделиться файлом"))
    }
}

/** One chooser and one grant set for the complete, freshly admitted selection. */
internal suspend fun shareSavedFiles(context:Context,entities:List<DownloadEntity>,allowed:suspend ()->Boolean) {
    if(entities.isEmpty() || entities.size>500) {
        AppNotice.post(context,"Выберите от 1 до 500 файлов для отправки")
        return
    }
    try {
        val streams=withContext(Dispatchers.IO) {
            entities.distinctBy{it.savedUri}.map { row ->
                check(!row.isPrivate && !row.hidden && row.state==com.domenota.medialoader.core.model.DownloadState.COMPLETED)
                check(SavedFilePresence.check(context,row.savedUri)==SavedFileStatus.PRESENT)
                val uri=Uri.parse(requireNotNull(row.savedUri))
                val outgoing=if(uri.scheme=="file") {
                    check(com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess.granted())
                    val file=java.io.File(requireNotNull(uri.path))
                    check(com.domenota.medialoader.data.catalog.visibility.FolderVisibilityStorageAccess.store().owns(file))
                    androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.photo-tools",file)
                }else {check(uri.scheme=="content");uri}
                outgoing to (context.contentResolver.getType(outgoing)?:row.mimeType())
            }
        }
        if(!allowed()) {AppNotice.post(context,"Выбранные файлы или доступ изменились");return}
        context.startActivity(Intent.createChooser(mediaShareIntent(streams),"Поделиться файлами"))
    } catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
    catch(_:Exception){AppNotice.post(context,"Не удалось отправить выбранные файлы. Проверьте доступ к ним.")}
}

internal fun mediaShareIntent(streams:List<Pair<Uri,String>>):Intent {
    require(streams.isNotEmpty())
    val types=streams.map{it.second}.toSet()
    val groups=types.map{it.substringBefore('/')}.toSet()
    val mime=types.singleOrNull() ?: groups.singleOrNull()?.let{"$it/*"} ?: "*/*"
    return Intent(if(streams.size==1)Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type=mime
        if(streams.size==1)putExtra(Intent.EXTRA_STREAM,streams.single().first)
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM,ArrayList(streams.map{it.first}))
        clipData=android.content.ClipData("Медиа",arrayOf(mime),android.content.ClipData.Item(streams.first().first)).apply {
            streams.drop(1).forEach{addItem(android.content.ClipData.Item(it.first))}
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
