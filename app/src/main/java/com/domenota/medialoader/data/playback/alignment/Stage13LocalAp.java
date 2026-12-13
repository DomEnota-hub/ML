package com.domenota.medialoader.data.playback.alignment;

import java.util.Arrays;

/**
 * Stage 13 frozen local-AP comparator: window selection and TIFA gap/token DP.
 * All outputs are research drafts, not proof of correct acoustic timing.
 * Based on predict.py local() and engine/run_tifa.py decode() from the
 * SHA-256-pinned stage13 handoff. No audio, model or Android dependencies.
 */
public final class Stage13LocalAp {
    private Stage13LocalAp() {}
    public static final int AP = 3;
    private static final long MAX_CELLS = 4_000_000L;
    public static final class Window {
        public final long startMs, endMs;
        Window(long start, long end) { startMs = start; endMs = end; }
    }

    /** -1 denotes a missing anchor; duration is the real audio playback duration. */
    public static Window window(long[] starts, long[] ends, int index, long durationMs) {
        if (starts.length != ends.length || index < 0 || index >= starts.length ||
                durationMs <= 0 || durationMs > 600_000) throw new IllegalArgumentException("Invalid window input");
        long previous = 0;
        for (int i = 0; i < starts.length; i++) {
            if (starts[i] == -1 && ends[i] == -1) continue;
            if (starts[i] < previous || ends[i] <= starts[i] || ends[i] > durationMs)
                throw new IllegalArgumentException("Invalid or overlapping anchors");
            previous = ends[i];
        }
        long left = 0, right = durationMs;
        for (int i = index - 1; i >= 0; i--) {
            if (ends[i] >= 0) { left = ends[i]; break; }
        }
        for (int i = index + 1; i < starts.length; i++) {
            if (starts[i] >= 0) { right = starts[i]; break; }
        }
        long start = starts[index] >= 0 ? Math.max(left, starts[index] - 1000) : left;
        long end = ends[index] >= 0 ? Math.min(right, ends[index] + 1000) : right;
        if (end - start <= 1000 || end - start > 25000) return null;
        return new Window(start, end);
    }

    public static final class Phones {
        public final int[] ids, groups;
        public final boolean[] real;
        Phones(int[] ids, int[] groups, boolean[] real) {
            this.ids = ids; this.groups = groups; this.real = real;
        }
    }

    /** Insert AP at the edges and before each new word, preserving phone order. */
    public static Phones addAp(int[] ids, int[] groups) {
        if (ids.length != groups.length || ids.length == 0 || ids.length > 800)
            throw new IllegalArgumentException("Invalid phone count");
        int[] out = new int[2 * ids.length + 1], g = new int[out.length];
        boolean[] real = new boolean[out.length];
        int n = 0, group = 0;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] <= AP || ids[i] >= 256 || (i > 0 && groups[i] < groups[i - 1]))
                throw new IllegalArgumentException("Invalid phoneme or word group");
            if (i == 0 || groups[i] != groups[i - 1]) {
                out[n] = AP; g[n++] = ++group; ++group;
            }
            out[n] = ids[i]; g[n] = group; real[n++] = true;
        }
        out[n] = AP; g[n++] = group + 1;
        return new Phones(Arrays.copyOf(out,n),Arrays.copyOf(g,n),Arrays.copyOf(real,n));
    }

    /** Literal float32 recurrence and tie order from the reference decoder. */
    public static int[][] decode(float[][] sim, int[] groups, Runnable check) {
        int tCount = sim.length, n = groups.length;
        if (tCount < 1 || tCount > 2500 || n < 1 || (long)(tCount+1)*(n+1) > MAX_CELLS)
            throw new IllegalArgumentException("Decoder budget");
        boolean[] allowed = new boolean[n+1];
        Arrays.fill(allowed,true);
        for (int i=1;i<n;i++) allowed[i]=groups[i-1]!=groups[i];
        float[] gap = new float[n+1], tok = new float[n], ng = new float[n+1], nt = new float[n];
        Arrays.fill(gap,Float.NEGATIVE_INFINITY); Arrays.fill(tok,Float.NEGATIVE_INFINITY);
        byte[] gb = new byte[(tCount+1)*(n+1)], tb = new byte[(tCount+1)*n];
        gap[0]=0;
        for(int i=0;i<n;i++){gap[i+1]=gap[i]-.5f;gb[i+1]=2;}
        for(int t=1;t<=tCount;t++){
            check.run();
            float[] row=sim[t-1];
            if(row.length!=n) throw new IllegalArgumentException("Invalid similarity shape");
            Arrays.fill(ng,Float.NEGATIVE_INFINITY);
            for(int i=0;i<n;i++){
                if(!Float.isFinite(row[i])) throw new IllegalArgumentException("Nonfinite similarity");
                float best=tok[i];
                if(gap[i]>best){best=gap[i];tb[t*n+i]=1;}
                nt[i]=best+row[i];
            }
            for(int i=0;i<=n;i++)if(allowed[i])ng[i]=gap[i];
            for(int i=0;i<n;i++){
                if(nt[i]>ng[i+1]){ng[i+1]=nt[i];gb[t*(n+1)+i+1]=1;}
                if(ng[i]-.5f>ng[i+1]){ng[i+1]=ng[i]-.5f;gb[t*(n+1)+i+1]=2;}
            }
            float[] tmp=gap;gap=ng;ng=tmp;tmp=tok;tok=nt;nt=tmp;
        }
        if(!Float.isFinite(gap[n])) throw new IllegalArgumentException("No finite path");
        int[][] spans = new int[n][2];
        for(int[] span:spans)Arrays.fill(span,-1);
        int t=tCount,i=n;boolean inside=false;
        while(t>0||i>0||inside){
            check.run();
            if(inside){
                if(t<=0||i<0||i>=n)throw new IllegalStateException("Invalid traceback");
                if(spans[i][1]<0)spans[i][1]=t;
                spans[i][0]=t-1;
                byte entered=tb[t*n+i];--t;
                if(entered==1)inside=false;
            }else{
                byte s=gb[t*(n+1)+i];
                if(s==0){if(t<=0)throw new IllegalStateException("Invalid gap");--t;}
                else if(s==1){if(i<=0)throw new IllegalStateException("Invalid token");--i;inside=true;}
                else{if(i<=0)throw new IllegalStateException("Invalid skip");--i;spans[i][0]=t;spans[i][1]=t;}
            }
        }
        return spans;
    }
}
