package com.domenota.medialoader.data.playback

import com.domenota.medialoader.data.playback.alignment.PcmTimeline
import org.junit.Assert.*
import org.junit.Test

class LyricsPcmTimelineTest {
    @Test fun continuousPtsAllowOnlyCodecRoundingAndRejectGapsOverlapsAndRateChanges() {
        val low=PcmTimeline();low.accept(0,8000,8000);low.accept(1000000,8000,8000)
        val valid=PcmTimeline();valid.accept(0,16000,16000);valid.accept(1000100,8000,16000);valid.accept(1500000,8000,16000)
        for(next in listOf(1040000L,960000L)) {
            val timeline=PcmTimeline();timeline.accept(0,16000,16000)
            assertTrue(runCatching{timeline.accept(next,16000,16000)}.isFailure)
        }
        val changed=PcmTimeline();changed.accept(0,16000,16000)
        assertTrue(runCatching{changed.accept(1000000,44100,44100)}.isFailure)
        assertTrue(runCatching{PcmTimeline().accept(250001,16000,16000)}.isFailure)
    }
    @Test fun leadingDelayIsRepresentedOnTheModelClockWithoutAllowingLaterDrift() {
        val timeline=PcmTimeline()
        timeline.accept(100000,44100,44100)
        assertEquals(1600,PcmTimeline.leadingSamples(timeline.playbackPtsUs(100000)))
        timeline.accept(1100000,44100,44100)
        val failure=runCatching{timeline.accept(2120000,44100,44100)}.exceptionOrNull() as PcmTimeline.Failure
        assertEquals(PcmTimeline.Reason.DISCONTINUITY,failure.reason)
        assertEquals(2100000L,failure.expectedUs)
        assertEquals(2120000L,failure.actualUs)
    }
    @Test fun rawMp3OriginIsRelativeButAmbiguousContainerOffsetsAreRejected() {
        val raw=PcmTimeline(26000,true)
        raw.accept(52000,1152,44100)
        assertEquals(26000L,raw.clockOriginUs())
        assertEquals(416,PcmTimeline.leadingSamples(raw.playbackPtsUs(52000)))
        raw.accept(78122,1152,44100)
        assertEquals(PcmTimeline.Reason.SOURCE_ORIGIN,(runCatching{PcmTimeline(26000,true).accept(0,1152,44100)}.exceptionOrNull() as PcmTimeline.Failure).reason)
        for(start in listOf(26000L,250001L,-26000L)) {
            assertEquals(PcmTimeline.Reason.SOURCE_ORIGIN,(runCatching{PcmTimeline(start,false)}.exceptionOrNull() as PcmTimeline.Failure).reason)
        }
        assertTrue(runCatching{PcmTimeline(250001,true)}.isFailure)
    }
    @Test fun prerollIsClippedByFrameButStillCheckedForContinuity() {
        val timeline=PcmTimeline();timeline.accept(-26001,1152,44100)
        val skip=PcmTimeline.skipBeforeZero(-26001,1152,44100)
        assertEquals(1147,skip)
        val first=-26001+skip*1000000L/44100
        assertTrue(first>=0L)
        assertTrue(first<23L)
        assertEquals(0,PcmTimeline.leadingSamples(first))
        timeline.accept(121,1152,44100)
        assertTrue(runCatching{timeline.accept(40000,1152,44100)}.isFailure)
        assertEquals(100,PcmTimeline.skipBeforeZero(-100000,100,44100))
        assertEquals(0,PcmTimeline.skipBeforeZero(1000,100,44100))
    }
    @Test fun observedMpegInitialShortSlotIsCompensatedExactlyOnce() {
        val timeline=PcmTimeline(0,false,true)
        assertEquals(0,timeline.accept(14126,95,44100))
        assertEquals(1057,timeline.accept(40249,1152,44100))
        assertEquals(0,timeline.accept(66371,1152,44100))
        val late=runCatching{timeline.accept(116462,1152,44100)}.exceptionOrNull() as PcmTimeline.Failure
        assertEquals(PcmTimeline.Reason.DISCONTINUITY,late.reason)
    }
    @Test fun initialSlotCompensationRejectsUnprovenGeometry() {
        for (timeline in listOf(PcmTimeline(0,false,false),PcmTimeline(0,false,true))) {
            timeline.accept(14126,95,44100)
            val badPts=if(timeline.clockOriginUs()==0L)40260L else 40249L
            assertEquals(PcmTimeline.Reason.DISCONTINUITY,(runCatching{timeline.accept(badPts,1152,44100)}.exceptionOrNull() as PcmTimeline.Failure).reason)
        }
        val notMpeg=PcmTimeline(0,false,false);notMpeg.accept(14126,95,44100)
        assertTrue(runCatching{notMpeg.accept(40249,1152,44100)}.isFailure)
        val shortSecond=PcmTimeline(0,false,true);shortSecond.accept(14126,95,44100)
        assertTrue(runCatching{shortSecond.accept(40249,95,44100)}.isFailure)
        val full=PcmTimeline(0,false,true);full.accept(0,1152,44100)
        assertTrue(runCatching{full.accept(52245,1152,44100)}.isFailure)
        val overlap=PcmTimeline(0,false,true);overlap.accept(14126,95,44100)
        assertTrue(runCatching{overlap.accept(10000,1152,44100)}.isFailure)
    }
}
