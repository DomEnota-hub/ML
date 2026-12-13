package com.domenota.medialoader.data.playback.alignment;

import org.junit.Test;
import static org.junit.Assert.*;

public class Stage13LocalApTest {
    @Test public void windowUsesNeighborAnchorsAndOneSecondContext() {
        long[] starts={1000,4000,8000}, ends={3000,6000,10000};
        Stage13LocalAp.Window w=Stage13LocalAp.window(starts,ends,1,12000);
        assertEquals(3000,w.startMs);assertEquals(7000,w.endMs);
    }
    @Test public void missingAnchorUsesNeighborsButRejectsLongWindow() {
        Stage13LocalAp.Window w=Stage13LocalAp.window(new long[]{0,-1,5000},new long[]{1000,-1,6000},1,7000);
        assertEquals(1000,w.startMs);assertEquals(5000,w.endMs);
        assertNull(Stage13LocalAp.window(new long[]{-1},new long[]{-1},0,26000));
        assertNull(Stage13LocalAp.window(new long[]{-1},new long[]{-1},0,1000));
    }
    @Test public void apPreservesWordGroupsAndRealMask() {
        Stage13LocalAp.Phones p=Stage13LocalAp.addAp(new int[]{4,5,6},new int[]{0,0,1});
        assertArrayEquals(new int[]{3,4,5,3,6,3},p.ids);
        assertArrayEquals(new int[]{1,2,2,3,4,5},p.groups);
        assertArrayEquals(new boolean[]{false,true,true,false,true,false},p.real);
    }
    @Test public void decodeRetainsDistinctTokenSpans() {
        int[][] spans=Stage13LocalAp.decode(new float[][]{{1,-1},{1,-1},{-1,1},{-1,1}},new int[]{1,2},()->{});
        assertArrayEquals(new int[]{0,2},spans[0]);assertArrayEquals(new int[]{2,4},spans[1]);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsNonfiniteSimilarity() {
        Stage13LocalAp.decode(new float[][]{{Float.NaN}},new int[]{1},()->{});
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsOverlappingAnchors() {
        Stage13LocalAp.window(new long[]{0,900},new long[]{1000,2000},1,3000);
    }
    @Test(expected=IllegalStateException.class) public void decoderHonorsCancellation() {
        Stage13LocalAp.decode(new float[][]{{1}},new int[]{1},()->{throw new IllegalStateException("cancelled");});
    }
}
