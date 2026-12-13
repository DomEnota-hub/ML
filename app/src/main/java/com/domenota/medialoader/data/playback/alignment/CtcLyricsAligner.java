package com.domenota.medialoader.data.playback.alignment;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;

/** Bounded, local CTC alignment. Conservative experimental QA contract, not calibrated probability.
 * All lines pass or no timing is returned. The caller retains the unmodified original text.
 * Alpha + Viterbi backpointers use at most 120 MB; cancellation is checked every frame. */
public final class CtcLyricsAligner {
  public static final String REVISION = "gigaam-ctc-qa4";
  public static final long MAX_CELLS = 24_000_000L;
  private static final int BLANK=33;
  private static final double NEG=Double.NEGATIVE_INFINITY;
  private static final String LETTERS="▁абвгдежзийклмнопрстуфхцчшщъыьэюя";
  private CtcLyricsAligner() {}
  public static final class Result {
    public final long[] onsetsMs;
    public final double globalCer;
    public final long[] endsMs;
    public final boolean[] trusted;
    Result(long[] onsets,long[] ends,double cer,boolean[] trusted){onsetsMs=onsets;endsMs=ends;globalCer=cer;this.trusted=trusted;}
  }
  public static String normalize(String line) {
    String text=Normalizer.normalize(line,Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace('ё','е');
    StringBuilder out=new StringBuilder();
    for(int i=0;i<text.length();i++) {
      char c=text.charAt(i);int id=LETTERS.indexOf(c);
      if(id>0)out.append(c);
      else if(Character.isWhitespace(c)||Character.isSpaceChar(c)||isPunctuation(c)) {
        if(out.length()>0 && out.charAt(out.length()-1)!='▁')out.append('▁');
      } else return null;
    }
    if(out.length()>0 && out.charAt(out.length()-1)=='▁')out.setLength(out.length()-1);
    return out.toString();
  }
  private static boolean isPunctuation(char c) {
    int t=Character.getType(c);
    return t==Character.CONNECTOR_PUNCTUATION || t==Character.DASH_PUNCTUATION ||
      t==Character.START_PUNCTUATION || t==Character.END_PUNCTUATION ||
      t==Character.INITIAL_QUOTE_PUNCTUATION || t==Character.FINAL_QUOTE_PUNCTUATION ||
      t==Character.OTHER_PUNCTUATION;
  }
  private static double add(double a,double b) {
    if(a==NEG)return b;if(b==NEG)return a;
    double m=Math.max(a,b);return m+Math.log1p(Math.exp(-Math.abs(a-b)));
  }
  private static int distance(String a,String b,Runnable check) {
    int[] prev=new int[b.length()+1],cur=new int[b.length()+1];
    for(int j=0;j<prev.length;j++)prev[j]=j;
    for(int i=0;i<a.length();i++) {
      check.run();cur[0]=i+1;
      for(int j=0;j<b.length();j++)cur[j+1]=Math.min(Math.min(cur[j]+1,prev[j+1]+1),prev[j]+(a.charAt(i)==b.charAt(j)?0:1));
      int[] tmp=prev;prev=cur;cur=tmp;
    }
    return prev[b.length()];
  }
  public static Result align(float[][] p,String[] lines,Runnable check) {
    return strict(p,lines,check,s->{});
  }
  private static Result reject(Consumer<String> report,String reason){report.accept(reason);return null;}
  private static Result strict(float[][] p,String[] lines,Runnable check,Consumer<String> report) {
    return strict(p,lines,check,report,false);
  }
  private static Result strict(float[][] p,String[] lines,Runnable check,Consumer<String> report,boolean research) {
    check.run();
    if(p.length==0 || p.length>15000 || lines.length==0 || lines.length>500)return reject(report,"BOUNDS");
    ArrayList<Integer> seq=new ArrayList<>();int[] first=new int[lines.length],end=new int[lines.length];
    StringBuilder reference=new StringBuilder();
    for(int k=0;k<lines.length;k++) {
      String s=normalize(lines[k]);if(s==null||s.isEmpty())return reject(report,"UNSUPPORTED_LINE index="+k);
      if(k>0)seq.add(0);first[k]=seq.size();
      for(int i=0;i<s.length();i++)seq.add(LETTERS.indexOf(s.charAt(i)));
      end[k]=seq.size();reference.append(s.replace("▁",""));
      if(seq.size()>8000)return reject(report,"TOKEN_LIMIT");
    }
    int t=p.length,n=seq.size(),states=2*n+1;
    long cells=(long)t*states;if(cells>MAX_CELLS)return reject(report,"CELL_LIMIT cells="+cells);
    int[] tokens=new int[n],labels=new int[states];boolean[] skip=new boolean[states];
    Arrays.fill(labels,BLANK);
    for(int i=0;i<n;i++){tokens[i]=seq.get(i);labels[2*i+1]=tokens[i];}
    for(int j=2;j<states;j++)skip[j]=labels[j]!=BLANK && labels[j]!=labels[j-2];
    int required=n;for(int i=1;i<n;i++)if(tokens[i]==tokens[i-1])required++;
    if(t<required)return reject(report,"FRAME_LIMIT");
    StringBuilder decoded=new StringBuilder();int prior=-1;
    for(float[] row:p) {
      check.run();if(row.length!=34)return reject(report,"INVALID_EMISSIONS");double sum=0;int best=0;
      for(int j=0;j<34;j++) {
        if(!Float.isFinite(row[j])||row[j]>1e-5)return reject(report,"INVALID_EMISSIONS");
        sum+=Math.exp(row[j]);if(row[j]>row[best])best=j;
      }
      if(Math.abs(sum-1)>1e-4)return reject(report,"INVALID_EMISSIONS");
      if(best!=prior&&best!=BLANK&&best!=0)decoded.append(LETTERS.charAt(best));prior=best;
    }
    double cer=(double)distance(reference.toString(),decoded.toString(),check)/reference.length();
    report.accept("CER value="+cer+" frames="+t+" lines="+lines.length);
    if(cer>.35)return reject(report,"GLOBAL_CER");
    long freeHeap=Runtime.getRuntime().maxMemory()-(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory());
    long needed=cells*5L+(long)lines.length*t*8L+16L*1024*1024;
    if(freeHeap<needed)return reject(report,"HEAP_LIMIT");
    float[] alpha=new float[(int)cells];Arrays.fill(alpha,Float.NEGATIVE_INFINITY);
    byte[] back=new byte[(int)cells];
    double[] prev=new double[states],cur=new double[states];Arrays.fill(prev,NEG);
    prev[0]=alpha[0]=p[0][BLANK];prev[1]=alpha[1]=p[0][tokens[0]];
    for(int i=1;i<t;i++) {
      check.run();int base=i*states,before=base-states;
      for(int j=0;j<states;j++) {
        double a=alpha[before+j],b=j>0?alpha[before+j-1]:NEG,c=j>1&&skip[j]?alpha[before+j-2]:NEG;
        alpha[base+j]=(float)(add(add(a,b),c)+p[i][labels[j]]);
        int move=0;double best=prev[j];
        if(j>0&&prev[j-1]>best){move=1;best=prev[j-1];}
        if(j>1&&skip[j]&&prev[j-2]>best){move=2;best=prev[j-2];}
        back[base+j]=(byte)move;cur[j]=best+p[i][labels[j]];
      }
      double[] tmp=prev;prev=cur;cur=tmp;
    }
    int state=prev[states-1]>=prev[states-2]?states-1:states-2;
    if(!Double.isFinite(prev[state]))return reject(report,"NO_PATH");
    int[] starts=new int[n],ends=new int[n];Arrays.fill(starts,-1);Arrays.fill(ends,-1);double[] peak=new double[n];Arrays.fill(peak,NEG);
    // A narrow posterior is conditional on the requested text, even if that text
    // has no acoustic support. Require the first letter to beat competing letters
    // somewhere in its own aligned span. Necessary anchor, not calibrated confidence.
    boolean[] needsAnchor=new boolean[n],anchored=new boolean[n];
    for(int x:first)needsAnchor[x]=true;
    for(int i=t-1;i>=0;i--) {
      if((state&1)==1){int tok=state/2;starts[tok]=i;if(ends[tok]<0)ends[tok]=i+1;peak[tok]=Math.max(peak[tok],p[i][tokens[tok]]);
        if(needsAnchor[tok]) {
          boolean strongest=true;
          for(int v=1;v<33;v++)if(v!=tokens[tok] && p[i][v]>=p[i][tokens[tok]])strongest=false;
          anchored[tok]|=strongest;
        }}
      if(i>0)state-=back[i*states+state];
    }
    boolean[] eligible=new boolean[lines.length];Arrays.fill(eligible,true);
    for(int k=0;k<lines.length;k++) {
      double sum=0;int count=0;
      for(int j=first[k];j<end[k];j++)if(tokens[j]!=0){sum+=peak[j];count++;}
      if(count==0||sum/count< -5 || starts[first[k]]<0 || !anchored[first[k]]) {
        if(!research)return reject(report,"ACOUSTIC_LINE index="+k);
        eligible[k]=false;report.accept("ACOUSTIC_LINE index="+k);
      }
    }
    // Conditional entry posterior: acoustic agreement was checked separately above.
    double z=add(alpha[(t-1)*states+states-1],alpha[(t-1)*states+states-2]);
    if(!Double.isFinite(z))return reject(report,"POSTERIOR_INVALID");
    double[] beta=new double[states],next=new double[states];Arrays.fill(beta,NEG);beta[states-1]=beta[states-2]=0;
    double[][] mass=new double[lines.length][t];for(double[] row:mass)Arrays.fill(row,NEG);
    for(int i=t-1;i>=0;i--) {
      check.run();
      for(int k=0;k<lines.length;k++) {
        int j=2*first[k]+1;
        if(i==0)mass[k][i]=j==1?p[0][tokens[0]]+beta[1]-z:NEG;
        else {
          double source=alpha[(i-1)*states+j-1];
          if(j>=2&&skip[j])source=add(source,alpha[(i-1)*states+j-2]);
          mass[k][i]=source+p[i][labels[j]]+beta[j]-z;
        }
      }
      if(i>0) {
        for(int j=0;j<states;j++) {
          double b=j+1<states?beta[j+1]+p[i][labels[j+1]]:NEG;
          double c=j+2<states&&skip[j+2]?beta[j+2]+p[i][labels[j+2]]:NEG;
          next[j]=add(add(beta[j]+p[i][labels[j]],b),c);
        }
        double[] tmp=beta;beta=next;next=tmp;
      }
    }
    long[] times=new long[lines.length],endsMs=new long[lines.length];boolean[] trusted=new boolean[lines.length];
    if(research){Arrays.fill(times,-1);Arrays.fill(endsMs,-1);}
    int found=0;
    for(int k=0;k<lines.length;k++) {
      if(!eligible[k])continue;
      check.run();double max=NEG;for(double x:mass[k])max=Math.max(max,x);
      double sum=0;for(int i=0;i<t;i++){mass[k][i]=Math.exp(mass[k][i]-max);sum+=mass[k][i];}
      if(!Double.isFinite(sum)||sum<=0)return reject(report,"POSTERIOR_INVALID index="+k);
      double cumulative=0;int lo=-1,hi=-1;
      for(int i=0;i<t;i++){cumulative+=mass[k][i]/sum;if(lo<0&&cumulative>=.025)lo=i;if(hi<0&&cumulative>=.975)hi=i;}
      if(lo<0||hi<0||(hi-lo)*40>500 || starts[first[k]]<lo || starts[first[k]]>hi){
        if(!research)return reject(report,"ONSET_UNCERTAIN index="+k+" widthMs="+((hi-lo)*40));
        report.accept("ONSET_UNCERTAIN index="+k+" widthMs="+((hi-lo)*40));continue;
      }
      times[k]=starts[first[k]]*40L;endsMs[k]=ends[end[k]-1]*40L;trusted[k]=!research;found++;
      if(endsMs[k]<=times[k] || (k>0&&times[k]<endsMs[k-1]))return reject(report,"INVALID_INTERVAL index="+k);
    }
    report.accept(research?"RESEARCH_CONDITIONAL_DRAFT matched="+found+" total="+lines.length:"STRICT_PASS lines="+lines.length);
    return new Result(times,endsMs,cer,trusted);
  }

  /**
   * Fallback never forces missing words onto audio. Exact unique whole-line
   * matches in the greedy acoustic transcription become REVIEW drafts only.
   * Repeated or out-of-order phrases remain unset; no time interpolation.
   */
  public static Result alignPartial(float[][] p,String[] lines,Runnable check,Consumer<String> report) {
    return partial(p,lines,check,report,false);
  }
  public static Result alignResearchDraft(float[][] p,String[] lines,Runnable check,Consumer<String> report) {
    if(lines.length==0||lines.length>500)return null;
    String[] normalized=new String[lines.length];
    ArrayList<String> supported=new ArrayList<>();ArrayList<Integer> indices=new ArrayList<>();
    for(int i=0;i<lines.length;i++){
      check.run();String spoken=LyricsPhoneticText.normalize(lines[i]);
      if(spoken!=null){
        String n=normalize(spoken);
        if(n!=null&&!n.isEmpty()){normalized[i]=n;supported.add(spoken);indices.add(i);}
      }
      if(normalized[i]==null)report.accept("NORMALIZATION_UNSUPPORTED index="+i+" reason="+LyricsPhoneticText.rejection(lines[i]));
    }
    report.accept("NORMALIZATION supported="+supported.size()+" total="+lines.length);
    if(supported.isEmpty())return null;
    Result compact=partial(p,supported.toArray(new String[0]),check,report,true);
    Result seed=null;
    if(compact!=null){
      long[] start=new long[lines.length],end=new long[lines.length];Arrays.fill(start,-1);Arrays.fill(end,-1);
      int found=0;
      for(int k=0;k<indices.size();k++){
        int i=indices.get(k);start[i]=compact.onsetsMs[k];end[i]=compact.endsMs[k];if(start[i]>=0)found++;
      }
      if(found>0)seed=new Result(start,end,compact.globalCer,new boolean[lines.length]);
      if(found==supported.size())return seed;
    }
    return LyricsTranscriptRecovery.recover(p,normalized,seed,check,report);
  }
  private static Result partial(float[][] p,String[] lines,Runnable check,Consumer<String> report,boolean research) {
    Result full=strict(p,lines,check,report,research);
    if(full!=null)return full;
    if(p.length==0||p.length>15000||lines.length==0||lines.length>500)return null;
    StringBuilder decoded=new StringBuilder();ArrayList<Integer> starts=new ArrayList<>(),ends=new ArrayList<>();
    int prior=-1;
    for(int i=0;i<p.length;i++){
      check.run();float[] row=p[i];if(row.length!=34)return null;
      int best=0;double sum=0;
      for(int j=0;j<34;j++){if(!Float.isFinite(row[j])||row[j]>1e-5)return null;
        sum+=Math.exp(row[j]);if(row[j]>row[best])best=j;}
      if(Math.abs(sum-1)>1e-4)return null;
      if(best!=BLANK){
        if(best!=prior){decoded.append(LETTERS.charAt(best));starts.add(i);ends.add(i+1);}
        else if(!ends.isEmpty())ends.set(ends.size()-1,i+1);
      }
      prior=best;
    }
    long[] onset=new long[lines.length],end=new long[lines.length];Arrays.fill(onset,-1);Arrays.fill(end,-1);
    boolean[] trusted=new boolean[lines.length];String transcript=decoded.toString();
    String[] normalized=new String[lines.length];
    java.util.HashMap<String,Integer> counts=new java.util.HashMap<>();
    for(int k=0;k<lines.length;k++){normalized[k]=normalize(lines[k]);if(normalized[k]!=null)counts.merge(normalized[k],1,Integer::sum);}
    int found=0;
    for(int k=0;k<lines.length;k++){
      check.run();String s=normalized[k];
      if(s==null||s.replace("▁","").length()<8||counts.get(s)!=1)continue;
      int a=transcript.indexOf(s);
      if(a<0||transcript.indexOf(s,a+1)>=0)continue;
      int b=a+s.length();
      if((a>0&&transcript.charAt(a-1)!='▁')||(b<transcript.length()&&transcript.charAt(b)!='▁'))continue;
      onset[k]=starts.get(a)*40L;end[k]=ends.get(b-1)*40L;
    }
    // Reject both participants in contradictory source ordering/overlap, not just the later one.
    boolean[] conflict=new boolean[lines.length];
    for(int i=0;i<lines.length;i++)if(onset[i]>=0)for(int j=i+1;j<lines.length;j++)
      if(onset[j]>=0&&end[i]>onset[j]){conflict[i]=true;conflict[j]=true;}
    for(int k=0;k<lines.length;k++){
      if(conflict[k]){onset[k]=-1;end[k]=-1;}
      if(onset[k]>=0)found++;
    }
    report.accept("PARTIAL_DRAFT matched="+found+" total="+lines.length);
    return found==0?null:new Result(onset,end,Double.NaN,trusted);
  }
}
