package com.domenota.medialoader.data.playback.alignment;

/**
 * Bounded search proposals for a run of missing anchors. Proposals are not intervals
 * and must never be saved unless actual acoustic inference supplies a candidate.
 */
final class Stage13GapSearch {
    private Stage13GapSearch(){}
    static final class Plan {
        final Stage13LocalAp.Window[] windows;
        final boolean[] estimated;
        Plan(int n){windows=new Stage13LocalAp.Window[n];estimated=new boolean[n];}
    }
    static Plan plan(long[] starts,long[] ends,int[] phones,long duration){
        int n=starts.length;
        if(n==0||n>500||ends.length!=n||phones.length!=n||duration<=0||duration>600000)
            throw new IllegalArgumentException("Gap search bounds");
        Plan result=new Plan(n);
        boolean hasAnchor=false;
        for(int i=0;i<n;i++)if(starts[i]>=0){
            hasAnchor=true;
            if(phones[i]>0)result.windows[i]=Stage13LocalAp.window(starts,ends,i,duration);
        }
        // With no acoustic anchor do not pretend uniform lyric spacing is evidence.
        if(!hasAnchor)return result;
        // Independent recovery is restricted to a second acoustic pass, not uniform timing.
        for(int i=0;i<n;){
            if(starts[i]>=0){i++;continue;}
            int first=i;
            while(i<n&&starts[i]<0)i++;
            int limit=i,count=limit-first;
            long left=first>0?ends[first-1]:0,right=limit<n?starts[limit]:duration;
            long gap=right-left;
            if(gap<=1000)continue;
            if(count==1&&gap<=25000){
                if(phones[first]>0)result.windows[first]=Stage13LocalAp.window(starts,ends,first,duration);
                continue;
            }
            // Avoid repeatedly feeding the same 25-second window for every missing row.
            // Use phone weights only to propose overlapping search regions, never to assign times.
            if(gap>90000||count>50)continue;
            int total=0;
            for(int j=first;j<limit;j++)total+=Math.max(phones[j],8);
            double msPerPhone=(double)gap/total;
            if(msPerPhone<15||msPerPhone>900)continue;
            long cumulative=0;
            for(int j=first;j<limit;j++){
                int weight=Math.max(phones[j],8);
                long a=left+gap*cumulative/total;
                cumulative+=weight;
                long b=left+gap*cumulative/total;
                if(phones[j]<=0)continue;
                long pad=Math.min(3000,Math.max(1000,(b-a)/2));
                long s=Math.max(left,a-pad),e=Math.min(right,b+pad);
                if(e-s>12000){long center=s+(e-s)/2;s=center-6000;e=center+6000;}
                if(e-s<=1000)continue;
                result.windows[j]=new Stage13LocalAp.Window(s,e);
                result.estimated[j]=true;
            }
        }
        return result;
    }
    /** Entire-track proposals are allowed only for a short track with plausible phone density.
     * Each proposal still requires strong acoustic evidence and ordered selection. */
    static Plan independent(int[] phones,long duration){
        Plan p=new Plan(phones.length);
        if(phones.length==0||phones.length>100||duration<1000||duration>240000)return p;
        long total=0;for(int n:phones)total+=Math.max(n,8);
        if(total==0||duration/(double)total<25||duration/(double)total>350)return p;
        long offset=0;
        for(int i=0;i<phones.length;i++){
            long a=duration*offset/total;offset+=Math.max(phones[i],8);
            long b=duration*offset/total;
            if(phones[i]<=0)continue;
            long s=Math.max(0,a-3500),e=Math.min(duration,b+3500);
            if(e-s>12000){long center=(s+e)/2;s=center-6000;e=center+6000;}
            if(e-s>1000){p.windows[i]=new Stage13LocalAp.Window(s,e);p.estimated[i]=true;}
        }
        return p;
    }
    static boolean admissible(Stage13Fusion.Candidate c,int phones){
        if(c==null||phones<=0||!c.strong())return false;
        long duration=c.end-c.start;
        // A provisional search is held to stronger acoustic evidence and plausible phone duration.
        return duration>=Math.max(150L,phones*20L)&&duration<=Math.min(12000L,1000L+phones*500L);
    }
}
