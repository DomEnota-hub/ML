package com.domenota.medialoader.data.playback

import org.junit.Assert.*
import org.junit.Test

class LyricTimingTest {
    private val base=TrackLyrics("Первая строка\nПрипев\nПрипев",emptyList(),LyricsOrigin.LRCLIB)
    private fun r(text:String,s:Long,e:Long)=LyricTimingRow(text,s,e,LyricTimingStatus.MANUAL)
    @Test fun gapsAndRepeatedOccurrencesHaveIndependentBounds() {
        val rows=listOf(r("Первая строка",100,500),r("Припев",700,1000),r("Припев",8000,9000))
        assertTrue(LyricTiming.valid(rows,10000))
        val display=LyricTiming.display(base,rows)
        assertEquals(1,display.active(800));assertEquals(-1,display.active(1000));assertEquals(-1,display.active(4000))
        assertEquals(2,display.active(8000));assertEquals(-1,display.active(9000))
        assertEquals(8000L,display.seek(2,0,10000))
    }
    @Test fun partialRowsStayVisibleAndNeverInventTiming() {
        val rows=listOf(LyricTimingRow("Первая строка"),r("Припев",700,1000),LyricTimingRow("Припев",8000,status=LyricTimingStatus.SOURCE))
        assertTrue(LyricTiming.valid(rows,10000))
        val display=LyricTiming.display(base,rows)
        assertEquals(3,display.timingRows?.size);assertNull(display.seek(0,0,10000));assertEquals(2,display.active(8500))
    }
    @Test fun shiftsPreserveLengthAndRejectOverlapOrOutOfRange() {
        val rows=listOf(r("Первая строка",100,500),r("Припев",700,1000))
        val shifted=requireNotNull(LyricTiming.shift(rows,1..1,200,2000))
        assertEquals(900L,shifted[1].startMs);assertEquals(1200L,shifted[1].endMs)
        assertNull(LyricTiming.shift(rows,1..1,-300,2000))
        assertNull(LyricTiming.shift(rows,0..1,-200,2000))
    }
    @Test fun splitMergePreservesWordsAndInvalidIntervalsCannotBeSaved() {
        val rows=listOf(LyricTimingRow("Первая"),LyricTimingRow("строка"),LyricTimingRow("Припев Припев"))
        assertTrue(LyricTiming.sameWords(base,rows))
        assertFalse(LyricTiming.sameWords(base,rows.dropLast(1)))
        assertFalse(LyricTiming.valid(listOf(r("Первая",200,100)),1000))
        assertFalse(LyricTiming.valid(listOf(r("Первая",100,400),r("строка",300,500)),1000))
    }

    @Test fun mergeKeepsClearedManualRowsAndDoesNotOverlapConfirmedIntervals() {
        val manual=listOf(r("Первая строка",100,900),LyricTimingRow("Припев",status=LyricTimingStatus.DRAFT),LyricTimingRow("Припев"))
        val ai=listOf(r("Первая строка",200,500),r("Припев",1000,1500),r("Припев",800,1200))
        assertEquals(manual,LyricTiming.merge(manual,ai,10000))
        val good=ai.toMutableList().apply{this[2]=r("Припев",5000,6000)}
        val merged=LyricTiming.merge(manual,good,10000)
        assertEquals(manual.take(2),merged.take(2));assertEquals(LyricTimingStatus.DRAFT,merged[2].status)
    }
    @Test fun draftHighlightAndSeekRequireExplicitPreview() {
        val rows=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев"),LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        val data=LyricTiming.display(base,rows)
        assertTrue(data.timed.isEmpty())
        assertEquals(-1,data.active(200));assertNull(data.seek(0,0,10000))
        assertEquals(0,data.active(200,includeDrafts=true))
        assertEquals(-1,data.active(500,includeDrafts=true))
        assertEquals(-1,data.active(4000,includeDrafts=true))
        assertEquals(2,data.active(8500,includeDrafts=true))
        assertEquals(8000L,data.seek(2,0,10000,includeDrafts=true))
        assertNull(data.seek(1,0,10000,includeDrafts=true))
    }
    @Test fun ambiguousDraftOverlapDoesNotHighlightEitherLine() {
        val rows=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",300,900,LyricTimingStatus.DRAFT))
        assertEquals(-1,LyricTiming.active(rows,400,true))
    }
}
