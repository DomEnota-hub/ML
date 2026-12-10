package com.domenota.medialoader.core.logging

import org.junit.Assert.*
import org.junit.Test

class StructuredLogExplanationTest {
    private fun entry(tag: String, message: String, level: String = "INFO") =
        LogDisplay.entries("2026-11-27 09:11:18.000 [$level] [$tag] [thread=worker] $message").single()

    @Test fun mediaMemoryCountersAreSpecificAndDoNotExposeArbitraryFields() {
        val result = LogDisplay.readable(entry("Perf", "MEDIA_MEMORY nativeHeapBytes=4096 localThumbnailBytes=2048 remoteThumbnailBytes=1024 editorThumbnailBytes=512 viewerPosterBytes=256 galleryPlayers=1 posterDecodes=2 ocrBitmapBytes=128 id=secret"))
        assertTrue(result.contains("Нативная память процесса: 4096 байт"))
        assertTrue(result.contains("Плееров галереи: 1"))
        assertTrue(result.contains("Изображения OCR: 128 байт"))
        assertFalse(result.contains("secret"))
        assertFalse(LogDisplay.readable(entry("Perf", "MEDIA_MEMORY nativeHeapBytes=3 nativeHeapBytes=4 ocrBitmapBytes=-1")).contains("байт"))
        assertNull(StructuredLogExplanation.readable(entry("Perf", "MEDIA_MEMORY_UNKNOWN nativeHeapBytes=3")))
    }
    @Test fun threadIsSeparateAndOriginalIsPreserved() {
        val e = entry("HitMoz", "MP3 stream verified · bytes=100")
        assertEquals("worker", e.thread)
        assertEquals("MP3 stream verified", e.event)
        assertEquals("bytes=100", e.metadata)
        assertEquals(LogTone.OK, e.tone)
        assertTrue(e.original.contains("[thread=worker]"))
    }
    @Test fun numericFieldsFromInlineAndSeparatedRecords() {
        val scan = LogDisplay.readable(entry("Library", "Phone scan finished · mode=MUSIC · count=1194 · ms=242"))
        assertTrue(scan.contains("1194")); assertTrue(scan.contains("242")); assertTrue(scan.contains("Музыка"))
        val ocr = LogDisplay.readable(entry("OCR", "OCR_RUN session=private phase=RUNNING indexed=25 total=10883 failed=7 unverified=0 ms=83390", "DEBUG"))
        assertTrue(ocr.contains("25 из 10883")); assertTrue(ocr.contains("Не обработано: 7")); assertFalse(ocr.contains("private"))
        val download = LogDisplay.readable(entry("DownloadProgress", "id=private · bytes=655360 · total=7320129", "DEBUG"))
        assertTrue(download.contains("655360 из 7320129")); assertFalse(download.contains("private"))
    }
    @Test fun unknownOrInvalidFieldsDoNotInventValues() {
        val unknown = entry("OCR", "OCR_RUN session=hidden phase=UNKNOWN indexed=20 total=10 failed=-1")
        val s = LogDisplay.readable(unknown)
        assertTrue(s.contains("20")); assertFalse(s.contains("из 10")); assertFalse(s.contains("Не обработано"))
        assertFalse(s.contains("UNKNOWN")); assertFalse(s.contains("hidden"))
        val duplicate = entry("Library", "Phone scan finished · count=1 · count=2")
        assertFalse(LogDisplay.readable(duplicate).contains("Найдено файлов"))
        assertNull(StructuredLogExplanation.readable(entry("Library", "Future event · count=99")))
    }
    @Test fun privacyAndNonTerminalState() {
        val selected = entry("Viewer", "VISUAL_SELECTED session=secret type=VIDEO")
        assertEquals("Выбран медиафайл для просмотра.", LogDisplay.readable(selected))
        assertEquals("Просмотр медиа", LogDisplay.groupName(selected))
        assertEquals("Выбран медиафайл для просмотра.", LogDisplay.readable(entry("Viewer", "VISUAL_SELECTED session=")))
        assertFalse(LogDisplay.readable(selected).contains("secret"))
        assertNull(StructuredLogExplanation.readable(entry("Viewer", "VISUAL_SELECTED_UNKNOWN session=secret")))
        val pendingVideo = LogDisplay.readable(entry("Viewer", "QUEUE_PENDING retainedVideo=true id=secret"))
        assertTrue(pendingVideo.contains("Текущее видео сохранено"));assertFalse(pendingVideo.contains("secret"))
        assertTrue(LogDisplay.readable(entry("Viewer", "QUEUE_PENDING retainedVideo=false")).contains("Текущее видео не сохранено"))
        assertEquals("Обновление очереди просмотрщика", LogDisplay.readable(entry("Viewer", "QUEUE_PENDING retainedVideo=unknown id=secret")))
        assertEquals("Обновление очереди просмотрщика", LogDisplay.readable(entry("Viewer", "QUEUE_PENDING retainedVideo=true retainedVideo=false")))
        assertNull(StructuredLogExplanation.readable(entry("Viewer", "QUEUE_PENDING_UNKNOWN retainedVideo=true")))
        val guard = LogDisplay.readable(entry("Perf", "READ_MODEL_GUARD kind=AUDIO_SESSION reason=DISABLED retained=false repeatedSuppressed=53 windowMs=1000"))
        assertTrue(guard.contains("Аудиосессия")); assertTrue(guard.contains("53")); assertFalse(guard.contains("ошибка", true))
        val exit = LogDisplay.readable(entry("ProcessExit", "Previous process exit · type=LOW_MEMORY · pssKiB=264159 · atLocal=private", "WARN"))
        assertTrue(exit.contains("Нехватка памяти")); assertTrue(exit.contains("264159")); assertFalse(exit.contains("private"))
        assertEquals("Другие события", LogDisplay.groupName(entry("PRIVATE_TAG", "x")))
        val capture = entry("Privacy", "CAPTURE_POLICY allowed=true secure=false dialogFocus=true locked=false id=private")
        val captureText = LogDisplay.readable(capture)
        assertEquals("Защита данных", LogDisplay.groupName(capture))
        assertTrue(captureText.contains("Захват разрешён политикой"))
        assertTrue(captureText.contains("Диалог в фокусе"))
        assertFalse(captureText.contains("private"))
        assertTrue(LogDisplay.readable(entry("Privacy", "CAPTURE_POLICY allowed=false secure=true locked=true")).contains("Захват запрещён политикой"))
        assertEquals("Проверка условий захвата экрана в Личном", LogDisplay.readable(entry("Privacy", "CAPTURE_POLICY allowed=unknown id=private")))
        val pending = LogDisplay.readable(entry("Download", "Retry queued · name=private"))
        assertTrue(pending.contains("очередь")); assertFalse(pending.contains("private"))
    }
    @Test fun threadedThumbnailCompactionStillMatches() {
        val a = entry("Thumbnail", "Fetch · host=private · status=403", "DEBUG")
        assertEquals(2, LogDisplay.compact(listOf(a,a)).single().repeats)
    }

    @Test fun additionalCurrentSourceStatesStayDistinct() {
        val request = LogDisplay.readable(entry("Navigation", "BOTTOM_TAB_REQUEST op=secret from=private target=settings mode=MUSIC focused=false privateMoveBusy=true"))
        assertTrue(request.contains("Окно вне фокуса"))
        assertTrue(request.contains("Перенос выполняется"))
        assertTrue(request.contains("Музыка"))
        assertFalse(request.contains("secret"))
        assertFalse(request.contains("private"))
        assertEquals("Навигация", LogDisplay.groupName(entry("Navigation", "BOTTOM_TAB_RESULT op=secret actual=settings")))
        val result = LogDisplay.readable(entry("Navigation", "BOTTOM_TAB_RESULT op=secret actual=settings"))
        val mismatch = LogDisplay.readable(entry("Navigation", "BOTTOM_TAB_MISMATCH op=secret target=settings actual=private", "WARN"))
        assertTrue(result.contains("Подтверждён")); assertTrue(mismatch.contains("отличается"))
        assertFalse(mismatch.contains("private")); assertFalse(result.contains("secret"))
        assertTrue(LogDisplay.readable(entry("Navigation", "PRIVATE_MOVE_SHIELD mounted=true")).contains("установлен"))
        assertTrue(LogDisplay.readable(entry("Navigation", "PRIVATE_MOVE_SHIELD mounted=false")).contains("снят"))
        assertFalse(LogDisplay.readable(entry("Navigation", "PRIVATE_MOVE_SHIELD mounted=unknown")).contains("снят"))
        assertTrue(LogDisplay.readable(entry("Navigation", "JOURNAL_SURFACE open=true")).contains("Открыта"))
        assertTrue(LogDisplay.readable(entry("Navigation", "JOURNAL_SURFACE open=false")).contains("Закрыта"))
        val order = LogDisplay.readable(entry("Audio", "SOURCE_ORDER · count=665 · elapsedMs=18 · id=secret"))
        assertTrue(order.contains("Треков: 665")); assertTrue(order.contains("18 мс"))
        assertFalse(order.contains("secret")); assertFalse(order.contains("воспроизведение", true))
        val waiting = LogDisplay.readable(entry("OCR", "OCR_RUN phase=WAITING_CHARGE indexed=5 total=20"))
        assertTrue(waiting.contains("Ожидание зарядки"))
        val exit = LogDisplay.readable(entry("ProcessExit", "Previous process exit · type=JAVA_CRASH", "WARN"))
        assertTrue(exit.contains("Аварийное завершение"))
        val folder = LogDisplay.readable(entry("FolderVisibility", "STOP id=private confirmed=2 total=3", "WARN"))
        assertTrue(folder.contains("2 из 3")); assertFalse(folder.contains("private"))
        val counters = LogDisplay.readable(entry("Perf", "LIBRARY_WORK · COMPOSITION=3 MEDIASTORE_SCAN=8 MEDIASTORE_QUERY=9 THUMBNAIL_DECODE=2 LIBRARY_INDEX_BUILD=1"))
        assertTrue(counters.contains("Сканирований: 8")); assertTrue(counters.contains("Запросов: 9"))
        val projection = LogDisplay.readable(entry("Perf", "LIBRARY_PROJECTIONS · MUSIC_BROWSE[initial=1,input=2,access=0,done=3,aborted=1,reuse=5,totalMs=25,maxMs=10]"))
        assertTrue(projection.contains("завершено 3")); assertTrue(projection.contains("повторно использовано 5"))
    }
    @Test fun waveformDurationReadFailureAndMissingAreDistinct() {
        val failure = entry("AudioWaveform", "WAVEFORM_DURATION_READ_FAILED", "DEBUG")
        val missing = entry("AudioWaveform", "WAVEFORM_DURATION_MISSING versionProven=true", "DEBUG")
        assertTrue(LogDisplay.readable(failure).contains("Ошибка чтения длительности"))
        assertTrue(LogDisplay.readable(missing).contains("трек пропущен"))
        assertTrue(LogDisplay.readable(missing).contains("Версия источника подтверждена"))
        assertTrue(LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_DURATION_MISSING versionProven=false")).contains("Версия источника не подтверждена"))
        assertFalse(LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_DURATION_MISSING")).contains("Версия источника"))
        assertEquals("Звуковые волны", LogDisplay.groupName(failure))
        assertEquals(LogTone.DEBUG, failure.tone)
        val item = entry("AudioWaveform", "WAVEFORM_ITEM outcome=GENERATED durationMs=60000 elapsedMs=18 id=private", "DEBUG")
        val text = LogDisplay.readable(item)
        assertTrue(text.contains("Волна создана")); assertTrue(text.contains("Длительность аудио: 60000 мс"))
        assertTrue(text.contains("Время обработки: 18 мс")); assertFalse(text.contains("private"))
        assertTrue(LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_ITEM outcome=CACHED")).contains("Использован кеш"))
        assertTrue(LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_ITEM outcome=SKIPPED")).contains("Трек пропущен"))
        assertTrue(LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_ITEM outcome=FAILED")).contains("Не удалось создать волну"))
        assertEquals("Подготовка звуковой волны отдельного трека", LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_ITEM outcome=UNKNOWN durationMs=-1 id=private")))
        assertEquals("Подготовка звуковой волны отдельного трека", LogDisplay.readable(entry("AudioWaveform", "WAVEFORM_ITEM outcome=FAILED outcome=GENERATED")))
        assertNull(StructuredLogExplanation.readable(entry("AudioWaveform", "WAVEFORM_ITEM_UNKNOWN outcome=GENERATED")))
    }
    @Test fun unknownTagsAndDownloadNamesNeverBecomeFalseSuccess() {
        val unknown = entry("FuturePrivateTag", "MP3 stream verified · name=private")
        assertFalse(LogDisplay.readable(unknown).contains("проверку"))
        val started = entry("Download", "Started · name=Completed.mp3")
        assertTrue(LogDisplay.readable(started).contains("ещё не подтверждено"))
        val attempt = entry("HitMoz", "MP3 HTTP attempt 2/3", "DEBUG")
        assertTrue(LogDisplay.readable(attempt).contains("2 из 3"))
    }
}
