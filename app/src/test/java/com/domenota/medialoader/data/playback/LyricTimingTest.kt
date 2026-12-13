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

    @Test fun savedAiPreviewWorksEvenWithOldManualDraftOverlay() {
        val ai=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",700,1000,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        val old=listOf(ai[0].copy(startMs=200),LyricTimingRow("Припев"),ai[2])
        val selection=LyricTiming.playback(base,old,LyricTiming.display(base,ai),10000,true)
        assertTrue(selection.experimental);assertTrue(selection.includeDrafts);assertTrue(selection.hasTiming)
        assertEquals(ai,selection.lyrics.timingRows)
        assertEquals(0,selection.lyrics.active(120,includeDrafts=selection.includeDrafts))
        assertEquals(1,selection.lyrics.active(800,includeDrafts=selection.includeDrafts))
        assertEquals(2,selection.lyrics.active(8500,includeDrafts=selection.includeDrafts))
        assertEquals(7950L,selection.lyrics.seek(2,50,10000,includeDrafts=selection.includeDrafts))
        assertEquals(-1,selection.lyrics.active(4000,includeDrafts=selection.includeDrafts))
        assertEquals(200L,old[0].startMs)
        assertTrue(selection.lyrics.timed.isEmpty())
    }

    @Test fun previewKeepsConfirmedManualAndClearedOrIncompleteEdits() {
        val manual=listOf(r("Первая строка",200,900),
            LyricTimingRow("Припев",status=LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8000,status=LyricTimingStatus.DRAFT))
        val ai=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",1000,1500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8100,9000,LyricTimingStatus.DRAFT))
        val p=LyricTiming.playback(base,manual,LyricTiming.display(base,ai),10000,true)
        assertEquals(manual,p.lyrics.timingRows)
        assertEquals(0,p.lyrics.active(250,includeDrafts=p.includeDrafts))
        assertNull(p.lyrics.seek(1,0,10000,includeDrafts=p.includeDrafts))
        assertNull(p.lyrics.seek(2,0,10000,includeDrafts=p.includeDrafts))
    }

    @Test fun previewRejectsCandidateOverlappingConfirmedManual() {
        val manual=listOf(LyricTimingRow("Первая строка"),r("Припев",700,1200),LyricTimingRow("Припев"))
        val ai=listOf(LyricTimingRow("Первая строка",100,1000,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",1100,1500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        val p=LyricTiming.playback(base,manual,LyricTiming.display(base,ai),10000,true)
        assertEquals(manual[0],p.lyrics.timingRows?.get(0))
        assertEquals(manual[1],p.lyrics.timingRows?.get(1))
        assertEquals(ai[2],p.lyrics.timingRows?.get(2))
        assertEquals(1,p.lyrics.active(800,includeDrafts=p.includeDrafts))
    }

    @Test fun disabledPreviewOrDeveloperAccessNeverActivatesDrafts() {
        val rows=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            r("Припев",700,1000),LyricTimingRow("Припев"))
        val ai=LyricTiming.display(base,listOf(rows[0],rows[1].copy(status=LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT)))
        for(p in listOf(LyricTiming.playback(base,rows,ai,10000,false),
            LyricTiming.playback(base,rows,ai,10000,true,false))){
            assertFalse(p.experimental);assertFalse(p.includeDrafts)
            assertEquals(rows,p.lyrics.timingRows)
            assertEquals(-1,p.lyrics.active(200,includeDrafts=p.includeDrafts))
            assertNull(p.lyrics.seek(0,0,10000,includeDrafts=p.includeDrafts))
            assertEquals(1,p.lyrics.active(800,includeDrafts=p.includeDrafts))
        }
    }

    @Test fun changedTextAndManualLineLayoutDoNotReceiveWrongAiOccurrence() {
        val rows=listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",700,1000,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        val ai=LyricTiming.display(base,rows)
        val changed=base.copy(plain="Другая строка\nПрипев\nПрипев")
        assertEquals(changed,LyricTiming.playback(changed,null,ai,10000,true).lyrics)
        val manual=listOf(LyricTimingRow("Первая"),LyricTimingRow("строка"),LyricTimingRow("Припев Припев"))
        assertEquals(manual,LyricTiming.playback(base,manual,ai,10000,true).lyrics.timingRows)
    }

    @Test fun originalSyncedLyricsRemainAuthoritative() {
        val original=base.copy(timed=listOf(LyricLine(100,"Первая строка"),LyricLine(1000,"Припев"),LyricLine(5000,"Припев")))
        val ai=LyricTiming.display(base,listOf(LyricTimingRow("Первая строка",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",700,1000,LyricTimingStatus.DRAFT),LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT)))
        val p=LyricTiming.playback(original,null,ai,10000,true)
        assertFalse(p.experimental);assertTrue(p.hasTiming);assertEquals(original,p.lyrics)
    }

    @Test fun missingIntervalNavigationKeepsOriginalOccurrencesAndPreviousEnd() {
        val rows=listOf(LyricTimingRow("Первая",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев"),LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT),
            LyricTimingRow("Последняя",9500,status=LyricTimingStatus.DRAFT))
        assertEquals(listOf(1,3),LyricTiming.missingIndices(rows))
        assertEquals(500L,LyricTiming.repairPosition(rows,1))
        assertEquals(9500L,LyricTiming.repairPosition(rows,3))
        assertEquals(0L,LyricTiming.repairPosition(listOf(LyricTimingRow("Первая")),0))
        assertTrue(LyricTiming.hasInterval(LyricTimingRow("LRC",100,status=LyricTimingStatus.SOURCE)))
        assertFalse(rows[0].confirmed)
    }

    @Test fun inferiorRetryPreservesExistingCoverageAndFillsCompatibleMissingRows() {
        val old=listOf(LyricTimingRow("Первая",100,500,LyricTimingStatus.DRAFT),
            LyricTimingRow("Припев",700,1000,LyricTimingStatus.DRAFT),LyricTimingRow("Припев"))
        val fresh=listOf(LyricTimingRow("Первая"),LyricTimingRow("Припев"),
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        val merged=LyricTiming.preserveAiCoverage(old,fresh,10000)
        assertEquals(old.take(2),merged.take(2))
        assertEquals(fresh[2],merged[2])
        assertEquals(3,merged.count{LyricTiming.hasInterval(it)})
    }

    @Test fun conflictingRetryCannotReplaceConfirmedAiOrReduceCoverage() {
        val old=listOf(LyricTimingRow("Первая",100,500,LyricTimingStatus.AI),
            LyricTimingRow("Припев",700,1000,LyricTimingStatus.DRAFT),LyricTimingRow("Припев"))
        val fresh=listOf(old[0].copy(startMs=200),LyricTimingRow("Припев"),
            LyricTimingRow("Припев",800,1200,LyricTimingStatus.DRAFT))
        assertEquals(old,LyricTiming.preserveAiCoverage(old,fresh,10000))
        val better=listOf(old[0].copy(status=LyricTimingStatus.DRAFT),old[1],
            LyricTimingRow("Припев",8000,9000,LyricTimingStatus.DRAFT))
        assertEquals(old[0],LyricTiming.preserveAiCoverage(old,better,10000)[0])
    }
}
