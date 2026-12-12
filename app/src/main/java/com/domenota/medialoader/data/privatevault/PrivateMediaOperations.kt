package com.domenota.medialoader.data.privatevault

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** File/database ordering is explicit; diagnostics never grant access or publish private identity. */
class PrivateMediaOperations(
    private val requireUnlocked: () -> Unit,
    private val read: suspend (String) -> DownloadEntity?,
    private val save: suspend (DownloadEntity) -> Unit,
    private val deleteRow: suspend (String) -> Unit,
    private val importCopy: suspend (String, String) -> String,
    private val removePrivate: suspend (String) -> Boolean,
    private val removePublic: suspend (String) -> Boolean,
    private val publish: suspend (DownloadEntity) -> Pair<String, String>,
    private val requireConfigured: () -> Unit = requireUnlocked,
    private val publishedSize: suspend (String) -> Long? = { null },
    private val revokePublicDuplicates: suspend (String) -> Unit = {},
    private val restorePublicDuplicates: (String) -> Unit = {},
    private val importCopyWithProgress: (suspend (String, String, (PrivateMovePhase) -> Unit) -> String)? = null,
    private val clearPrivateSource: (suspend (DownloadEntity) -> Unit)? = null,
) {
    suspend fun move(id: String, onPhase: (PrivateMovePhase) -> Unit = {}) = diagnose("move",id) { op ->
        requireConfigured()
        val row = read(id) ?: error("Запись не найдена")
        identity(op,row)
        if (row.isPrivate) { onPhase(PrivateMovePhase.DELETE); finishMove(id); return@diagnose }
        require(!row.hidden && row.state == DownloadState.COMPLETED) { "Дождись завершения загрузки" }
        val source = requireNotNull(row.savedUri) { "Файл отсутствует" }
        val extension = row.originalName.substringAfterLast('.', "bin").takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) } ?: "bin"
        onPhase(PrivateMovePhase.COPY)
        val target = "${UUID.randomUUID()}.$extension"
        val uri = step(op,"COPY","source=$source target=$target") {
            importCopyWithProgress?.invoke(target,source) { phase ->
                privateDiagnosticSession.technical(op,"PHASE","phase=$phase")
                onPhase(phase)
            } ?: importCopy(target, source)
        }
        privateDiagnosticSession.technical(op,"COPY_TARGET","uri=$uri")
        withContext(NonCancellable) {
            val privateRow = row.copy(isPrivate = true, savedUri = uri, privateSourceUri = source)
            try {
                onPhase(PrivateMovePhase.PRIVACY)
                step(op,"PRIVACY_REVOKE"){revokePublicDuplicates(id)}
                onPhase(PrivateMovePhase.COMMIT)
                step(op,"DB_COMMIT"){save(privateRow)}
            }
            catch (error: Throwable) { runCatching { step(op,"ROLLBACK_PRIVATE_COPY"){removePrivate(uri)} }; throw error }
            onPhase(PrivateMovePhase.DELETE)
            cleanupPublicSource(privateRow,op)
        }
    }
    suspend fun finishMove(id: String) = diagnose("finish",id) { op ->
        requireUnlocked()
        val row = read(id) ?: error("Запись не найдена")
        require(row.isPrivate)
        identity(op,row)
        cleanupPublicSource(row,op)
    }
    private suspend fun cleanupPublicSource(row: DownloadEntity,op:String) {
        val source = row.privateSourceUri ?: return
        withContext(NonCancellable) {
            if (!step(op,"DELETE_PUBLIC_SOURCE","source=$source"){removePublic(source)})
                throw IOException("Приватная копия сохранена, но публичный файл не удалён. Повтори завершение переноса.")
            step(op,"DB_CLEAR_SOURCE"){
                val clear = clearPrivateSource
                if (clear != null) clear(row) else save(row.copy(privateSourceUri = null))
            }
        }
    }
    suspend fun restore(id: String) = diagnose("restore",id) { op ->
        requireUnlocked()
        val row = read(id) ?: error("Запись не найдена")
        require(row.isPrivate)
        identity(op,row)
        require(row.privateSourceUri == null) { "Сначала необходимо завершить перенос: публичная копия ещё существует" }
        withContext(NonCancellable) {
            val (name, uri) = step(op,"PUBLISH_PUBLIC"){publish(row)}
            privateDiagnosticSession.technical(op,"PUBLIC_TARGET","name=$name uri=$uri")
            try { step(op,"DB_RESTORE") {
                save(row.copy(originalName = name, savedUri = uri, isPrivate = false, privateSourceUri = null,
                    sizeBytes = publishedSize(uri) ?: row.sizeBytes))
                restorePublicDuplicates(id)
            } }
            catch (error: Throwable) { runCatching { step(op,"ROLLBACK_PUBLIC_COPY"){removePublic(uri)} }; throw error }
            if (!step(op,"DELETE_PRIVATE_COPY"){removePrivate(requireNotNull(row.savedUri))})
                throw IOException("Файл восстановлен; не удалось удалить старую приватную копию")
        }
    }
    suspend fun delete(id: String) = diagnose("delete",id) { op ->
        requireUnlocked()
        val row = read(id) ?: return@diagnose
        require(row.isPrivate)
        identity(op,row)
        require(row.privateSourceUri == null) { "Сначала необходимо завершить перенос: публичная копия ещё существует" }
        withContext(NonCancellable) {
            if (!step(op,"DELETE_PRIVATE_FILE"){removePrivate(requireNotNull(row.savedUri))})throw IOException("Не удалось удалить приватный файл")
            step(op,"DB_DELETE"){deleteRow(id)}
        }
    }
    private fun identity(op:String,row:DownloadEntity) {
        privateDiagnosticSession.technical(op,"IDENTITY","id=${row.id} name=${row.originalName} uri=${row.savedUri} publicSource=${row.privateSourceUri} bytes=${row.sizeBytes} private=${row.isPrivate} state=${row.state}")
    }
    private suspend fun diagnose(kind:String,id:String,action:suspend (String)->Unit) {
        val op=privateDiagnosticSession.newOperation(kind)
        step(op,"OPERATION","id=$id trigger=explicit_file_action"){action(op)}
    }
    private suspend fun <T> step(op:String,stage:String,details:String="",action:suspend ()->T):T =
        privateDiagnosticSession.trace(op,stage,details,action)
}
