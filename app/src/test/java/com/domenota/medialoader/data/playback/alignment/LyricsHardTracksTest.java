package com.domenota.medialoader.data.playback.alignment;

import org.junit.Test;
import java.util.ArrayList;
import static org.junit.Assert.*;

public class LyricsHardTracksTest {
    private static float[][] audio(String text){
        String alphabet="▁абвгдежзийклмнопрстуфхцчшщъыьэюя";
        ArrayList<float[]> frames=new ArrayList<>();
        frames.add(peak(33));
        for(char c:text.toCharArray()){
            int k=alphabet.indexOf(c==' '?'▁':c);
            if(k<0)throw new IllegalArgumentException("Invalid fixture");
            frames.add(peak(k));frames.add(peak(33));
        }
        return frames.toArray(new float[0][]);
    }
    private static float[] peak(int k){
        float[] p=new float[34];for(int i=0;i<34;i++)p[i]=(float)Math.log(i==k?.99:.01/33);
        return p;
    }
    @Test public void russianDigitsAndMixedDimensionalAbbreviationsNormalizeOnlyForAnalysis(){
        assertEquals("дозы четыре",LyricsPhoneticText.normalize("Дозы 4!"));
        assertEquals("два дэ",LyricsPhoneticText.normalize("2D"));
        assertEquals("три дэ",LyricsPhoneticText.normalize("3д"));
        assertEquals("двадцать один",LyricsPhoneticText.normalize("21"));
        assertEquals("ноль семь",LyricsPhoneticText.normalize("07"));
        assertEquals("флекс и краш",LyricsPhoneticText.normalize("Флекс и краш"));
        assertNull(LyricsPhoneticText.normalize("Deutsch"));
        assertNull(LyricsPhoneticText.normalize("3.14"));
    }
    @Test public void unsupportedLineDoesNotDestroySupportedNeighbors(){
        String[] source={"первая","Deutsch","вторая"};
        CtcLyricsAligner.Result r=CtcLyricsAligner.alignResearchDraft(audio("первая вторая"),source,()->{},s->{});
        assertNotNull(r);
        assertTrue(r.onsetsMs[0]>=0);assertEquals(-1,r.onsetsMs[1]);
        assertTrue(r.onsetsMs[2]>=r.endsMs[0]);assertEquals("Deutsch",source[1]);
        for(boolean trusted:r.trusted)assertFalse(trusted);
    }
    @Test public void digitLineGetsAcousticTimingWithoutChangingOriginal(){
        String[] source={"4"};
        CtcLyricsAligner.Result r=CtcLyricsAligner.alignResearchDraft(audio("четыре"),source,()->{},s->{});
        assertNotNull(r);assertTrue(r.onsetsMs[0]>=0);
        assertEquals("4",source[0]);assertFalse(r.trusted[0]);
    }
    @Test public void recoveryToleratesAnInternalAcousticSubstitution(){
        CtcLyricsAligner.Result r=LyricsTranscriptRecovery.recover(audio("абвкдежз"),
            new String[]{"абвгдежз"},null,()->{},s->{});
        assertNotNull(r);assertEquals(40,r.onsetsMs[0]);assertTrue(r.endsMs[0]>r.onsetsMs[0]);
        assertFalse(r.trusted[0]);
    }
    @Test public void repeatedLinesUseDistinctStableOccurrences(){
        CtcLyricsAligner.Result r=LyricsTranscriptRecovery.recover(audio("повтор повтор"),
            new String[]{"повтор","повтор"},null,()->{},s->{});
        assertNotNull(r);assertTrue(r.onsetsMs[0]>=0);assertTrue(r.onsetsMs[1]>=r.endsMs[0]);
    }
    @Test public void ambiguousSingleOccurrenceIsNotAssignedToTwoRepeatedRows(){
        assertNull(LyricsTranscriptRecovery.recover(audio("повтор"),
            new String[]{"повтор","повтор"},null,()->{},s->{}));
    }
    @Test public void unrelatedAudioIsNotFabricated(){
        assertNull(LyricsTranscriptRecovery.recover(audio("абвгдежз"),
            new String[]{"повтор"},null,()->{},s->{}));
    }
    @Test public void wideGapUsesBoundedSearchNotSavedIntervals(){
        long[] starts={1000,-1,-1,-1,38000},ends={3000,-1,-1,-1,40000};
        Stage13GapSearch.Plan p=Stage13GapSearch.plan(starts,ends,new int[]{20,30,30,30,20},45000);
        for(int i=1;i<=3;i++){
            assertTrue(p.estimated[i]);assertNotNull(p.windows[i]);
            assertTrue(p.windows[i].startMs>=3000&&p.windows[i].endMs<=38000);
            assertTrue(p.windows[i].endMs-p.windows[i].startMs<=12000);
        }
        assertTrue(p.windows[1].startMs<p.windows[3].startMs);
        assertFalse(p.estimated[0]);assertFalse(p.estimated[4]);
    }
    @Test public void noAnchorsDoNotCreateUniformTimingAndWeakGapCandidatesAreRejected(){
        Stage13GapSearch.Plan p=Stage13GapSearch.plan(new long[]{-1,-1},new long[]{-1,-1},new int[]{20,20},30000);
        assertNull(p.windows[0]);assertNull(p.windows[1]);
        assertFalse(Stage13GapSearch.admissible(new Stage13Fusion.Candidate(1000,2000,Stage13Fusion.MIX,.7,.95,true),20));
        assertTrue(Stage13GapSearch.admissible(new Stage13Fusion.Candidate(1000,2000,Stage13Fusion.MIX,.95,.95,true),20));
    }
}
