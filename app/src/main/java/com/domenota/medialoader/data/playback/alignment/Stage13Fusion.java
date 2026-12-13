package com.domenota.medialoader.data.playback.alignment;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Experimental draft fusion. Scores are heuristic, NOT calibrated confidence.
 * No generated/interpolated intervals: every candidate comes from an acoustic model.
 */
public final class Stage13Fusion {
    private Stage13Fusion() {}
    public static final int NONE=0, GIGA=1, MIX=2, VOCAL=3;
    private static final long MAX_OVERLAP=200;

    public static final class Candidate {
        public final long start,end;
        public final int source;
        public final double coverage,agreement;
        public final boolean edges;
        public Candidate(long start,long end,int source,double coverage,double agreement,boolean edges){
            this.start=start;this.end=end;this.source=source;
            this.coverage=coverage;this.agreement=agreement;this.edges=edges;
        }
        boolean valid(long duration){
            return start>=0 && end>start && end<=duration &&
                (source==GIGA || ((source==MIX||source==VOCAL) && edges &&
                Double.isFinite(coverage)&&coverage>=.70&&coverage<=1 &&
                Double.isFinite(agreement)&&agreement>=.55&&agreement<=1));
        }
        public boolean strong(){
            return source!=GIGA&&edges&&coverage>=.90&&agreement>=.80;
        }
        double score(Candidate anchor){
            if(source==GIGA)return .30;
            double drift=anchor==null?0:Math.min(1.0,(Math.abs(start-anchor.start)+Math.abs(end-anchor.end))/2000.0);
            return .45+.30*coverage+.20*agreement-.15*drift;
        }
    }

    /** At most 200 ms and a quarter of either candidate. Never reorder or merge repeated lyrics. */
    static boolean compatible(Candidate a,Candidate b){
        if(b.start<=a.start||b.end<=a.end)return false;
        long overlap=a.end-b.start;
        return overlap<=0 || overlap<=Math.min(MAX_OVERLAP,Math.min((a.end-a.start)/4,(b.end-b.start)/4));
    }
    public static final class Result {
        public final long[] starts,ends;
        public final int[] sources;
        public final int adjusted;
        Result(long[] starts,long[] ends,int[] sources,int adjusted){
            this.starts=starts;this.ends=ends;this.sources=sources;this.adjusted=adjusted;
        }
        public int count(int source){int n=0;for(int s:sources)if(s==source)n++;return n;}
        public int matched(){return sources.length-count(NONE);}
    }
    private static final class Node {
        final Candidate candidate; final int line; final double weight;
        int count=1,previous=-1;double score;
        Node(Candidate candidate,int line,double weight){this.candidate=candidate;this.line=line;this.weight=weight;score=weight;}
    }
    /** Longest compatible ordered path: maximize admitted lines, then acoustic evidence, then minimal trimming.
     * Each edge only trims within the original intervals; even two edges cannot collapse a row.
     */
    public static Result fuse(Candidate[] anchors,Candidate[] mix,Candidate[] vocal,long duration,Runnable check){
        int n=anchors.length;
        if(n<1||n>500||mix.length!=n||vocal.length!=n||duration<=0||duration>600000)
            throw new IllegalArgumentException("Fusion bounds");
        ArrayList<Node> nodes=new ArrayList<>(n*3);
        int best=-1;
        for(int i=0;i<n;i++){
            check.run();
            Candidate anchor=anchors[i];
            if(anchor!=null&&(!anchor.valid(duration)||anchor.source!=GIGA))anchor=null;
            for(Candidate c:new Candidate[]{mix[i],vocal[i],anchor}){
                if(c==null||!c.valid(duration))continue;
                Node node=new Node(c,i,c.score(anchor));
                for(int j=0;j<nodes.size();j++){
                    if((j&127)==0)check.run();
                    Node prev=nodes.get(j);
                    if(prev.line>=i||!compatible(prev.candidate,c))continue;
                    double penalty=Math.max(0,prev.candidate.end-c.start)/1000.0;
                    double score=prev.score+node.weight-penalty;
                    if(prev.count+1>node.count||(prev.count+1==node.count&&score>node.score+1e-9)){
                        node.count=prev.count+1;node.score=score;node.previous=j;
                    }
                }
                nodes.add(node);
                if(best<0||node.count>nodes.get(best).count||
                    (node.count==nodes.get(best).count&&node.score>nodes.get(best).score+1e-9))best=nodes.size()-1;
            }
        }
        long[] start=new long[n],end=new long[n];int[] source=new int[n];
        Arrays.fill(start,-1);Arrays.fill(end,-1);
        for(int k=best;k>=0;k=nodes.get(k).previous){
            Node node=nodes.get(k);
            start[node.line]=node.candidate.start;end[node.line]=node.candidate.end;source[node.line]=node.candidate.source;
        }
        int previous=-1,adjusted=0;
        for(int i=0;i<n;i++)if(source[i]!=NONE){
            check.run();
            if(previous>=0&&end[previous]>start[i]){
                long boundary=start[i]+(end[previous]-start[i])/2;
                end[previous]=boundary;start[i]=boundary;adjusted++;
            }
            previous=i;
        }
        return new Result(start,end,source,adjusted);
    }

    /** Only lines without convincing MIX evidence, or whose MIX candidate lost the ordered selection.
     * Keep the whole-track clock; no reference lyrics timestamps enter this decision.
     */
    public static boolean[] needsVocal(Candidate[] anchors,Candidate[] mix,Result result,boolean[] eligible){
        int n=mix.length;
        if(anchors.length!=n||result.sources.length!=n||eligible.length!=n)throw new IllegalArgumentException("Selection size");
        boolean[] wanted=new boolean[n];
        for(int i=0;i<n;i++){
            Candidate a=anchors[i],m=mix[i];
            boolean drift=a!=null&&m!=null&&(Math.abs(a.start-m.start)>800||Math.abs(a.end-m.end)>800);
            wanted[i]=eligible[i]&&(m==null||!m.strong()||result.sources[i]!=MIX||drift);
        }
        return wanted;
    }

    /** Skip expensive refinement of already strong, ordered lines when coverage is nearly complete.
     * Missing or weak rows are always kept eligible. No quality threshold is relaxed. */
    public static boolean[] prioritizeVocal(Candidate[] anchors,Candidate[] mix,Result result,boolean[] eligible){
        boolean[] wanted=needsVocal(anchors,mix,result,eligible);
        int n=mix.length;
        if(result.matched()*100L<n*95L)return wanted;
        for(int i=0;i<n;i++){
            Candidate a=anchors[i],m=mix[i];
            if(wanted[i]&&m!=null&&m.strong()&&a!=null){
                long drift=Math.max(Math.abs(a.start-m.start),Math.abs(a.end-m.end));
                if((result.sources[i]==MIX&&drift<=1200)||
                    (result.sources[i]==GIGA&&drift<=400))wanted[i]=false;
            }
        }
        return wanted;
    }

    /** Narrow only already covered rows with mutually consistent acoustic evidence.
     * Missing or uncertain rows keep their full search windows. */
    public static Stage13LocalAp.Window[] vocalWindows(Stage13LocalAp.Window[] windows,
            boolean[] wanted,Candidate[] anchors,Candidate[] mix,Result result){
        Stage13LocalAp.Window[] out=windows.clone();
        if(result.matched()*100L<windows.length*95L)return out;
        for(int i=0;i<out.length;i++){
            Candidate a=anchors[i],m=mix[i];Stage13LocalAp.Window w=out[i];
            if(!wanted[i]||w==null||result.sources[i]==NONE||a==null||m==null||!m.strong())continue;
            if(Math.abs(a.start-m.start)>1500||Math.abs(a.end-m.end)>1500)continue;
            long s=Math.max(w.startMs,Math.min(a.start,m.start)-750);
            long e=Math.min(w.endMs,Math.max(a.end,m.end)+750);
            if(e-s>1000&&e-s<w.endMs-w.startMs)out[i]=new Stage13LocalAp.Window(s,e);
        }
        return out;
    }

    /** UVR works on its original 44.1 kHz fixed grid. Include margin for resampling/filter context.
     * Every requested window is covered, unused cores are not fed to the neural network.
     */
    public static boolean[] vocalCores(Stage13LocalAp.Window[] windows,boolean[] wanted,int samples){
        if(windows.length!=wanted.length||samples<=0||samples>44100*600)throw new IllegalArgumentException("Core plan");
        boolean[] cores=new boolean[(samples+Stage13Dsp.CORE-1)/Stage13Dsp.CORE];
        for(int i=0;i<windows.length;i++)if(wanted[i]&&windows[i]!=null){
            Stage13LocalAp.Window w=windows[i];
            long from=Math.max(0,w.startMs*44100/1000-4410);
            long to=Math.min(samples,(w.endMs*44100+999)/1000+4410);
            for(int j=(int)(from/Stage13Dsp.CORE);j<cores.length&&(long)j*Stage13Dsp.CORE<to;j++)cores[j]=true;
        }
        return cores;
    }
}
