package com.domenota.medialoader.data.playback.alignment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

/** Bounded monotone edit alignment against actual greedy acoustic emissions.
 * Two opposite traceback directions reject unstable repeated occurrences.
 * Never interpolates a time or changes a previously admitted anchor. */
final class LyricsTranscriptRecovery {
    private static final String LETTERS="▁абвгдежзийклмнопрстуфхцчшщъыьэюя";
    private static final int BLANK=33;
    private static final long MAX_CELLS=12_000_000L;
    private LyricsTranscriptRecovery(){}
    private static final class Path {
        final int[] positions;final int distance;
        Path(int[] p,int d){positions=p;distance=d;}
    }
    private static Path path(String reference,String transcript,boolean reverse,Runnable check){
        int n=reference.length(),m=transcript.length(),stride=m+1;
        byte[] back=new byte[(n+1)*stride];
        int[] previous=new int[stride],next=new int[stride];
        for(int j=0;j<=m;j++)previous[j]=j;
        for(int i=1;i<=n;i++){
            check.run();next[0]=i;back[i*stride]=1;
            char a=reference.charAt(reverse?n-i:i-1);
            for(int j=1;j<=m;j++){
                char b=transcript.charAt(reverse?m-j:j-1);
                int diag=previous[j-1]+(a==b?0:1),del=previous[j]+1,ins=next[j-1]+1;
                int best=diag;byte move=0;
                if(del<best){best=del;move=1;}
                if(ins<best){best=ins;move=2;}
                next[j]=best;back[i*stride+j]=move;
            }
            int[] tmp=previous;previous=next;next=tmp;
        }
        int[] positions=new int[n];Arrays.fill(positions,-1);
        for(int i=n,j=m;i>0||j>0;){
            if(i==0){j--;continue;}if(j==0){i--;continue;}
            byte move=back[i*stride+j];
            if(move==0){
                int a=reverse?n-i:i-1,b=reverse?m-j:j-1;
                if(reference.charAt(a)==transcript.charAt(b))positions[a]=b;
                i--;j--;
            }else if(move==1)i--;else j--;
        }
        return new Path(positions,previous[m]);
    }

    static CtcLyricsAligner.Result recover(float[][] p,String[] normalized,CtcLyricsAligner.Result seed,
            Runnable check,Consumer<String> report){
        if(p.length==0||p.length>15000||normalized.length==0||normalized.length>500)return seed;
        StringBuilder ref=new StringBuilder(),heard=new StringBuilder();
        int[] first=new int[normalized.length],last=new int[normalized.length];
        for(int i=0;i<normalized.length;i++){
            first[i]=ref.length();
            if(normalized[i]!=null)ref.append(normalized[i].replace("▁",""));
            last[i]=ref.length();
            if(ref.length()>8000)return seed;
        }
        ArrayList<Integer> starts=new ArrayList<>(),ends=new ArrayList<>();
        int prior=-1;
        for(int i=0;i<p.length;i++){
            check.run();float[] row=p[i];if(row.length!=34)return seed;
            int best=0;double sum=0;
            for(int j=0;j<34;j++){
                if(!Float.isFinite(row[j])||row[j]>1e-5)return seed;
                sum+=Math.exp(row[j]);if(row[j]>row[best])best=j;
            }
            if(Math.abs(sum-1)>1e-4)return seed;
            if(best!=BLANK&&best!=0){
                if(best!=prior){heard.append(LETTERS.charAt(best));starts.add(i);ends.add(i+1);}
                else if(!ends.isEmpty())ends.set(ends.size()-1,i+1);
            }
            prior=best;
        }
        int n=ref.length(),m=heard.length();
        if(n==0||m==0||(long)(n+1)*(m+1)>MAX_CELLS)return seed;
        long free=Runtime.getRuntime().maxMemory()-(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory());
        if(free<2L*(n+1)*(m+1)+16L*1024*1024)return seed;
        Path forward=path(ref.toString(),heard.toString(),false,check);
        double cer=(double)forward.distance/n;
        report.accept("RECOVERY_CER value="+cer+" reference="+n+" decoded="+m);
        if(cer>.55)return seed;
        Path reverse=path(ref.toString(),heard.toString(),true,check);
        long[] onset=new long[normalized.length],end=new long[normalized.length];
        Arrays.fill(onset,-1);Arrays.fill(end,-1);
        if(seed!=null){System.arraycopy(seed.onsetsMs,0,onset,0,onset.length);System.arraycopy(seed.endsMs,0,end,0,end.length);}
        int recovered=0;
        for(int i=0;i<normalized.length;i++){
            check.run();int a=first[i],b=last[i],len=b-a;
            if(onset[i]>=0||len<6)continue;
            int f=forward.positions[a],l=forward.positions[b-1],rf=reverse.positions[a],rl=reverse.positions[b-1];
            if(f<0||l<f||rf<0||rl<rf)continue;
            if(Math.abs(starts.get(f)-starts.get(rf))>5||Math.abs(ends.get(l)-ends.get(rl))>5)continue;
            int exact=0,stable=0;
            for(int k=a;k<b;k++){
                if(forward.positions[k]>=0)exact++;
                if(forward.positions[k]>=0&&reverse.positions[k]>=0&&
                    Math.abs(starts.get(forward.positions[k])-starts.get(reverse.positions[k]))<=5)stable++;
            }
            if(exact*5<len*4||stable*5<len*4||l-f+1>len*1.25)continue;
            long s=starts.get(f)*40L,e=ends.get(l)*40L;
            if(e<=s||e-s>Math.min(25000L,1000L+len*400L))continue;
            boolean compatible=true;
            for(int j=0;j<onset.length;j++)if(onset[j]>=0&&((j<i&&end[j]>s)||(j>i&&onset[j]<e))){compatible=false;break;}
            if(!compatible)continue;
            onset[i]=s;end[i]=e;recovered++;
        }
        report.accept("RECOVERY_DRAFT added="+recovered+" total="+normalized.length);
        if(recovered==0)return seed;
        return new CtcLyricsAligner.Result(onset,end,seed!=null&&Double.isFinite(seed.globalCer)?seed.globalCer:cer,new boolean[normalized.length]);
    }
}
