package com.domenota.medialoader.core.logging

import org.junit.Assert.*
import org.junit.Test

class CurrentLogExplanationTest {
    private fun entry(tag: String, message: String) =
        LogDisplay.entries("2026-11-27 00:00:00 [WARN] [$tag] [thread=example] $message").single()

    @Test fun directSourceEventsHaveSafeExplanations() {
        val auth = entry("VKAuth", "Web session saved · token=secret")
        assertTrue(LogDisplay.readable(auth).contains("сохранены"))
        assertFalse(LogDisplay.readable(auth).contains("secret"))
        assertEquals("Сеанс VK", LogDisplay.groupName(auth))
        assertTrue(LogDisplay.readable(entry("RUTUBE", "Download failed: private")).contains("не выполнено"))
        val history = LogDisplay.readable(entry("History", "History-only cleanup completed"))
        assertTrue(history.contains("истории"))
        assertFalse(history.contains("файл удалён"))
        val preserved = LogDisplay.readable(entry("Trash", "Physical delete failed; entry preserved · id=secret"))
        assertTrue(preserved.contains("запись сохранена"))
        assertFalse(preserved.contains("secret"))
        assertTrue(LogDisplay.readable(entry("Library", "Phone scan failed")).contains("ошибкой"))
        assertTrue(LogDisplay.readable(entry("DuplicateScanMetrics", "gallery coverage=20 cached=10 computed=8 failed=2")).contains("В кеше: 10"))
    }

    @Test fun lyricsTimelineEventsAreExplainedWithoutExposingMediaIdentifiers() {
        val source=entry("LyricsAlignment","PCM_SOURCE · mime=audio/mpeg · sourceStartUs=26000 · id=private")
        assertEquals("Синхронизация текста",LogDisplay.groupName(source))
        assertTrue(LogDisplay.readable(source).contains("начальная временная метка"))
        val rejected=entry("LyricsAlignment","PCM_TIMELINE_REJECT · reason=DISCONTINUITY · actualUs=2000 · expectedUs=0 · id=private")
        assertTrue(LogDisplay.readable(rejected).contains("не прошла проверку"))
        assertFalse(LogDisplay.readable(rejected).contains("private"))
        assertTrue(LogDisplay.readable(entry("LyricsAlignment","PCM_START · leadingSamples=416")).contains("компенсация"))
        assertTrue(LogDisplay.readable(entry("LyricsAlignment","ALIGNMENT_FAILED · phase=Декодирование аудио")).contains("исходный текст не изменён"))
        val missing = LogDisplay.readable(entry("LyricsAlignment","STAGE13_MISSING : index=31 : reason=NO_PHONEMES : id=private"))
        assertTrue(missing.contains("отсутствия интервала"))
        assertFalse(missing.contains("private"))
        val selected = LogDisplay.readable(entry("LyricsAlignment","STAGE13_SELECTED · index=31 · id=private"))
        assertTrue(selected.contains("выбор источника"))
        assertFalse(selected.contains("private"))
        val failed = LogDisplay.readable(entry("LyricsAlignment","STAGE13_G2P_ERROR · mode=private"))
        assertTrue(failed.contains("ошибка преобразования"))
        assertFalse(failed.contains("private"))
        val cancelled = LogDisplay.readable(entry("Library","Gallery startup writer cancelled · source=PHONE · stage=PAYLOAD"))
        assertTrue(cancelled.contains("отменена"))
        val recents = LogDisplay.readable(entry("Privacy","RECENTS_POLICY reason=private"))
        assertTrue(recents.contains("политики отображения"))
        assertFalse(recents.contains("private"))
    }
    @Test fun additionalSourceFamiliesPreserveSemanticsAndNumericFields() {
        val wallpaper = entry("GalleryWallpaper", "Wallpaper prepared · source=IMAGE · bytes=2048 · id=private")
        assertTrue(LogDisplay.readable(wallpaper).contains("2048"))
        assertFalse(LogDisplay.readable(wallpaper).contains("private"))
        assertTrue(LogDisplay.readable(entry("PhotoCutout", "Cancellation requested; native task remains alive until completion")).contains("ещё выполняется"))
        val sync = entry("AudioSync", "Drift correction · projectMs=1000 · expectedSourceMs=2000 · actualSourceMs=2100")
        assertTrue(LogDisplay.readable(sync).contains("2100"))
        assertTrue(LogDisplay.readable(entry("HitMoz", "MP3 response · status=403 · id=private")).contains("403"))
        assertFalse(LogDisplay.readable(entry("Recognition", "Applied · title=private")).contains("private"))
        assertTrue(LogDisplay.readable(entry("FolderVisibility", "RESTORE_METADATA_PENDING code=SIZE_MISMATCH attempts=12 originalRetained=true")).contains("исходник сохранён"))
        assertTrue(LogDisplay.readable(entry("VideoPreview", "Player failure · positionMs=20")).contains("20"))
    }
}
