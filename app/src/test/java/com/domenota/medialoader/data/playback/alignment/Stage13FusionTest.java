package com.domenota.medialoader.data.playback.alignment;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.domenota.medialoader.data.playback.alignment.Stage13Fusion.*;

public class Stage13FusionTest {
    private static Candidate c(long s,long e,int source){return new Candidate(s,e,source,1,.95,true);}
    private static Candidate[] empty(int n){return new Candidate[n];}
    @Test public void smallOverlapKeepsBothAcousticLines(){
        Candidate[] mix={c(13440,16190,MIX),c(16120,17560,MIX)};
        Result r=fuse(empty(2),mix,empty(2),20000,()->{});
        assertEquals(2,r.matched());assertEquals(1,r.adjusted);
        assertArrayEquals(new long[]{13440,16155},r.starts);
        assertArrayEquals(new long[]{16155,17560},r.ends);
    }
    @Test public void largeOverlapUsesAlternateModelRatherThanDiscardingBoth(){
        Candidate[] mix={c(1000,4000,MIX),c(3000,5000,MIX)};
        Candidate[] anchors={c(1000,2900,GIGA),c(3000,4900,GIGA)};
        Candidate[] vocal={c(1000,2950,VOCAL),null};
        Result r=fuse(anchors,mix,vocal,6000,()->{});
        assertEquals(2,r.matched());
        assertArrayEquals(new int[]{VOCAL,MIX},r.sources);
        assertTrue(r.ends[0]<=r.starts[1]);
    }
    @Test public void missingEvidenceStaysMissing(){
        Candidate[] mix={c(1000,2000,MIX),null,c(4000,5000,MIX)};
        Result r=fuse(empty(3),mix,empty(3),6000,()->{});
        assertArrayEquals(new long[]{1000,-1,4000},r.starts);
        assertArrayEquals(new long[]{2000,-1,5000},r.ends);
        assertEquals(NONE,r.sources[1]);
    }
    @Test public void qualifiedAnchorRemainsDraftFallback(){
        Candidate[] a={c(1000,2000,GIGA),c(3000,4000,GIGA)};
        Candidate[] mix={new Candidate(1000,2000,MIX,.2,.99,true),c(3000,4000,MIX)};
        Result r=fuse(a,mix,empty(2),5000,()->{});
        assertArrayEquals(new int[]{GIGA,MIX},r.sources);
        assertArrayEquals(new boolean[]{true,false},needsVocal(a,mix,r,new boolean[]{true,true}));
    }
    @Test public void strongMixDoesNotRequireVocalPass(){
        Candidate[] mix={c(1000,2000,MIX),c(2300,3000,MIX)};
        Candidate[] a={c(1010,1990,GIGA),c(2320,3030,GIGA)};
        Result r=fuse(a,mix,empty(2),4000,()->{});
        assertArrayEquals(new boolean[]{false,false},needsVocal(a,mix,r,new boolean[]{true,true}));
    }
    @Test public void duplicateOccurrenceIsNotAssignedTwice(){
        Candidate[] mix={c(1000,2000,MIX),c(1000,2000,MIX),c(3000,4000,MIX)};
        Result r=fuse(empty(3),mix,empty(3),5000,()->{});
        assertEquals(2,r.matched());
        assertTrue(r.starts[0]==-1||r.starts[1]==-1);
    }
    @Test public void invalidEvidenceAndDurationAreRejected(){
        Candidate[] mix={new Candidate(0,1000,MIX,1,.95,false),c(2000,6000,MIX),
            new Candidate(3000,4000,MIX,1,Double.NaN,true),new Candidate(4100,4500,MIX,1,.1,true)};
        Result r=fuse(empty(4),mix,empty(4),5000,()->{});
        assertEquals(0,r.matched());
    }
    @Test public void doubleTrimPreservesMiddleRow(){
        Candidate[] mix={c(0,1100,MIX),c(1000,2100,MIX),c(2000,3000,MIX)};
        Result r=fuse(empty(3),mix,empty(3),3000,()->{});
        assertEquals(3,r.matched());assertEquals(2,r.adjusted);
        assertEquals(1050,r.starts[1]);assertEquals(2050,r.ends[1]);
    }
    @Test public void vocalCorePlanIncludesBoundaryAndSkipsUnusedAreas(){
        Stage13LocalAp.Window[] w={new Stage13LocalAp.Window(5820,5850),new Stage13LocalAp.Window(16000,17000)};
        boolean[] cores=vocalCores(w,new boolean[]{true,false},Stage13Dsp.CORE*4);
        assertArrayEquals(new boolean[]{true,true,false,false},cores);
        assertArrayEquals(new boolean[4],vocalCores(w,new boolean[2],Stage13Dsp.CORE*4));
    }
    @Test public void sparsePcmPreservesClockAcrossBlockBoundaries(){
        Stage13Dsp.Pcm pcm=new Stage13Dsp.Pcm(44100,1);
        pcm.add(.2f,.2f);pcm.appendSilence(131072,()->{});pcm.add(.5f,.5f);
        assertEquals(131074,pcm.size());
        assertEquals(.2f,pcm.get(0,0),0f);assertEquals(0f,pcm.get(65536,0),0f);
        assertEquals(0f,pcm.get(131072,1),0f);assertEquals(.5f,pcm.get(131073,0),0f);
        pcm.clear();pcm.appendSilence(65536,()->{});pcm.add(.7f,.7f);
        assertEquals(0f,pcm.get(65535,0),0f);assertEquals(.7f,pcm.get(65536,0),0f);
    }
    @Test(expected=IllegalStateException.class) public void fusionChecksCancellation(){
        fuse(empty(1),empty(1),empty(1),1000,()->{throw new IllegalStateException("cancelled");});
    }

    @Test public void conflictRepairProposesSearchWindowsButDoesNotChangeRetainedIntervals(){
        Candidate[] mix={c(1000,3100,MIX),c(2200,4300,MIX)};
        Result first=fuse(empty(2),mix,empty(2),6000,()->{});
        assertEquals(1,first.matched());
        int missing=first.sources[0]==NONE?0:1;
        Stage13LocalAp.Window[] original={new Stage13LocalAp.Window(0,4000),new Stage13LocalAp.Window(1000,5000)};
        Stage13LocalAp.Window[] plan=conflictWindows(missing,1-missing,mix,first,original);
        assertNotNull(plan);
        assertTrue(plan[0].endMs-plan[1].startMs<=200);
        assertEquals(-1,first.starts[missing]);
        assertEquals(1,first.matched());
        assertNull(conflictWindows(1-missing,missing,mix,first,original));
        Candidate[] retried={c(1000,2600,MIX),c(2700,4300,MIX)};
        assertEquals(2,fuse(empty(2),retried,empty(2),6000,()->{}).matched());
    }

    @Test public void vocalBudgetPreservesMandatoryGapsAndOnlyAdmitsWholeWindows(){
        int n=25;
        Stage13LocalAp.Window[] windows=new Stage13LocalAp.Window[n];
        Candidate[] mix=new Candidate[n];
        long[] start=new long[n],end=new long[n];
        int[] sources=new int[n];
        boolean[] wanted=new boolean[n];
        java.util.Arrays.fill(wanted,true);
        for(int i=0;i<n;i++){
            long s=(long)i*Stage13Dsp.CORE*1000/44100+500;
            windows[i]=new Stage13LocalAp.Window(s,s+1500);
            start[i]=s;end[i]=s+1000;sources[i]=MIX;
            mix[i]=c(s,s+1000,MIX);
        }
        sources[12]=NONE;start[12]=-1;end[12]=-1;mix[12]=null;
        Result high=new Result(start,end,sources,0);
        boolean[] admitted=budgetVocal(windows,wanted,mix,high,Stage13Dsp.CORE*n);
        assertTrue(admitted[12]);
        boolean[] cores=vocalCores(windows,admitted,Stage13Dsp.CORE*n);
        int count=0;for(boolean core:cores)if(core)count++;
        assertTrue(count<=1+n/3);assertTrue(count<n);
        for(int i=0;i<n;i++)if(admitted[i]){
            boolean[] single=new boolean[n];single[i]=true;
            boolean[] needed=vocalCores(windows,single,Stage13Dsp.CORE*n);
            for(int j=0;j<n;j++)if(needed[j])assertTrue(cores[j]);
        }
        sources[11]=NONE;
        assertArrayEquals(wanted,budgetVocal(windows,wanted,mix,new Result(start,end,sources,0),Stage13Dsp.CORE*n));
    }

    @Test public void precisionRefinementPrioritizesDisagreementEvenAtFullCoverage(){
        int n=25;
        Candidate[] anchors=new Candidate[n],mix=new Candidate[n];
        Stage13LocalAp.Window[] windows=new Stage13LocalAp.Window[n];
        boolean[] eligible=new boolean[n];java.util.Arrays.fill(eligible,true);
        for(int i=0;i<n;i++){
            long start=(long)i*Stage13Dsp.CORE*1000/44100+1000;
            anchors[i]=c(start,start+1000,GIGA);
            mix[i]=c(start,start+1000,MIX);
            windows[i]=new Stage13LocalAp.Window(start-500,start+2000);
        }
        long s=anchors[12].start;
        mix[12]=c(s+500,s+1500,MIX);
        Result first=fuse(anchors,mix,empty(n),146000,()->{});
        assertEquals(n,first.matched());
        boolean[] wanted=precisionVocal(anchors,mix,first,eligible);
        assertTrue(wanted[12]);assertFalse(wanted[0]);
        boolean[] selected=precisionBudgetVocal(windows,wanted,anchors,mix,first,Stage13Dsp.CORE*n);
        assertTrue(selected[12]);
        assertFalse(selected[0]);
    }

    @Test public void preciseFusionPrefersCorroboratedBoundaryWithoutChangingCoverage(){
        Candidate[] anchors={c(1000,2000,GIGA)};
        Candidate[] mix={c(1030,2030,MIX)};
        Candidate[] vocal={c(1500,2500,VOCAL)};
        Result r=fusePrecise(anchors,mix,vocal,4000,()->{});
        assertEquals(1,r.matched());assertEquals(MIX,r.sources[0]);
        assertEquals(1030,r.starts[0]);assertEquals(2030,r.ends[0]);
        // Agreement cannot make duplicate occurrences or invalid edges admissible.
        Candidate[] twice={c(1000,2000,MIX),c(1000,2000,MIX)};
        assertEquals(1,fusePrecise(empty(2),twice,empty(2),4000,()->{}).matched());
        assertEquals(0,fusePrecise(empty(1),new Candidate[]{new Candidate(1000,2000,MIX,1,.95,false)},empty(1),4000,()->{}).matched());
    }
}
