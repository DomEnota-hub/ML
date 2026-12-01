package com.domenota.medialoader.data.gapi

import android.media.MediaExtractor
import android.media.MediaFormat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.domenota.medialoader.core.model.MediaItem
import com.domenota.medialoader.core.provider.*
import com.domenota.medialoader.data.download.DownloadFailure
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** One shared pool/spacing gate, never persist the short-lived /dl URL. */
class GapiYouTubeReserve internal constructor(
    private val keys: GapiKeyStore,
    private val coordinator: GapiRequestCoordinator,
    private val networkAvailable: () -> Boolean,
    private val client: GapiYouTubeClient = GapiYouTubeClient(keys::request),
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    val enabled: Boolean get() = keys.storageAvailable && keys.youtubeReserveEnabled

    private class Unavailable(message: String) : Exception(message)
    private fun admitted() = enabled && networkAvailable()

    /** The info request needs a known balance for info + at least one subsequent file. */
    internal suspend fun analyze(url: String): List<MediaItem> = try {
        request(9) { token -> client.info(url, token) }
    } catch (e: CancellationException) { throw e }
    catch (e: Unavailable) { throw ProviderException(ProviderException.Reason.TEMPORARY_FAILURE, e.message.orEmpty(), YouTubeProvider.ID) }

    private suspend fun <T> request(required: Int, block: suspend (String) -> T): T = withContext(Dispatchers.IO) {
        coordinator.gate.withLock {
            currentCoroutineContext().ensureActive()
            if (!admitted()) throw Unavailable("Резерв YouTube отключён или нет соединения.")
            val initial = keys.eligible().filter { (it.remaining ?: -1) >= required }
            for (key in initial) {
                val delayMs = (1100L - (now() - coordinator.lastCallMillis)).coerceAtMost(1100L)
                if (delayMs > 0) wait(delayMs)
                currentCoroutineContext().ensureActive()
                if (!admitted()) throw Unavailable("Резерв YouTube отключён или нет соединения.")
                val live = keys.eligible().firstOrNull {
                    it.id == key.id && it.token == key.token && (it.remaining ?: -1) >= required
                } ?: continue
                coordinator.lastCallMillis = now()
                try {
                    val value = block(live.token)
                    keys.markSuccess(live.id)
                    return@withLock value
                } catch (e: CancellationException) { throw e }
                catch (e: GapiException) {
                    // Only a definitive key rejection permits moving to the next credential.
                    when (e.kind) {
                        GapiFailureKind.INVALID_KEY -> { keys.markInvalid(live.id); continue }
                        GapiFailureKind.QUOTA_EXHAUSTED -> keys.markExhausted(live.id)
                        GapiFailureKind.RATE_LIMITED -> keys.pause(live.id, now() + (e.retryAfterMillis ?: 2000L).coerceIn(1100L, 3_600_000L))
                        else -> Unit
                    }
                    val message = when (e.kind) {
                        GapiFailureKind.NOT_FOUND -> "GAPI: видео не найдено или недоступно."
                        GapiFailureKind.UNSUPPORTED -> "GAPI не вернул выбранный формат."
                        GapiFailureKind.RATE_LIMITED -> "GAPI: ограничение запросов."
                        GapiFailureKind.QUOTA_EXHAUSTED -> "Лимит GAPI исчерпан."
                        else -> "Резерв YouTube не ответил. Повторный платный запрос автоматически не выполняется."
                    }
                    throw Unavailable(message)
                }
            }
            throw Unavailable("Нет ключа GAPI с подтверждённым остатком не менее $required токенов.")
        }
    }

    suspend fun fetch(item: MediaItem, directory: File, progress: suspend (Long, Long?) -> Unit): File = withContext(Dispatchers.IO) {
        val format = GapiYouTubeFormats.selected(item)
            ?: throw DownloadFailure("Выбранное качество не поддерживается резервом YouTube. Повтори анализ и выбери формат до 1080p.")
        if (directory.usableSpace < 32L * 1024 * 1024) throw DownloadFailure("Недостаточно места на устройстве.")
        val raw = File(directory, if (format == "mp3") "gapi-source.mp3" else "gapi-video.mp4")
        try {
            val url = request(8) { token -> client.downloadLink(item.downloadUrl, format, token) }
            currentCoroutineContext().ensureActive()
            // The grant is approximately 75 s, non-resumable. No auth header/cookies and no Range.
            transfer(url, raw, progress)
            verify(raw, format)
            if (format == "mp3") {
                val audio = File(directory, "gapi-output.mp3")
                encodeMp3(raw, audio)
                verify(audio, format)
                audio
            } else raw
        } catch (e: CancellationException) { throw e }
        catch (e: Unavailable) { throw DownloadFailure(e.message.orEmpty()) }
        catch (e: DownloadFailure) { throw e }
        catch (_: Exception) { throw DownloadFailure("Резерв YouTube не завершил загрузку. Новый платный запрос автоматически не выполняется.") }
    }

    private suspend fun transfer(url: String, file: File, progress: suspend (Long, Long?) -> Unit) {
        var current = url
        repeat(3) {
            currentCoroutineContext().ensureActive()
            if (!admitted()) throw DownloadFailure("Резерв YouTube отключён или нет соединения.")
            if (!GapiYouTubeFormats.safeTransferUrl(current)) throw DownloadFailure("Недопустимый адрес резервного файла.")
            val connection = URL(current).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 30_000
                val status = connection.responseCode
                if (status in 300..399) {
                    current = URL(URL(current), connection.getHeaderField("Location")
                        ?: throw DownloadFailure("Резервная ссылка недоступна.")).toString()
                    return@repeat
                }
                if (status == 410) throw DownloadFailure("Резервная ссылка истекла. Автоматический платный повтор отключён.")
                if (status != 200) throw DownloadFailure("Резервный файл недоступен.")
                val length = connection.contentLengthLong.takeIf { it > 0 }
                val margin = 32L * 1024 * 1024
                if (length != null && length > (file.parentFile?.usableSpace ?: 0L) - margin)
                    throw DownloadFailure("Недостаточно места на устройстве.")
                var received = 0L
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if ((file.parentFile?.usableSpace ?: 0L) < margin) throw DownloadFailure("Недостаточно места на устройстве.")
                            output.write(buffer, 0, count)
                            received += count
                            progress(received, length)
                        }
                    }
                }
                if (received == 0L || (length != null && received != length)) throw DownloadFailure("Резервная загрузка прервана.")
                return
            } finally { connection.disconnect() }
        }
        throw DownloadFailure("Слишком много перенаправлений резервного файла.")
    }

    private fun verify(file: File, format: String) {
        if (file.length() <= 0L) throw DownloadFailure("Резервный файл пуст.")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val tracks = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val valid = if (format == "mp3") tracks.any { it.getString(MediaFormat.KEY_MIME) == "audio/mpeg" }
            else tracks.any {
                it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true &&
                    it.containsKey(MediaFormat.KEY_WIDTH) && it.containsKey(MediaFormat.KEY_HEIGHT) &&
                    minOf(it.getInteger(MediaFormat.KEY_WIDTH), it.getInteger(MediaFormat.KEY_HEIGHT)) == format.toInt()
            }
            if (!valid) throw DownloadFailure("Резервный файл не соответствует выбранному формату или качеству.")
        } finally { extractor.release() }
    }

    private suspend fun encodeMp3(input: File, output: File) {
        fun quote(file: File) = "\"" + file.absolutePath.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val command = "-nostdin -hide_banner -loglevel error -y -i ${quote(input)} " +
            "-map 0:a:0 -vn -map_metadata 0 -c:a libmp3lame -b:a 192k -id3v2_version 3 ${quote(output)}"
        val ok = suspendCancellableCoroutine<Boolean> { continuation ->
            val session = FFmpegKit.executeAsync(command) { completed ->
                if (continuation.isActive) continuation.resume(ReturnCode.isSuccess(completed.returnCode))
            }
            continuation.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
        }
        if (!ok || output.length() == 0L) throw DownloadFailure("Не удалось преобразовать резервный файл в MP3 192 кбит/с.")
    }
}
