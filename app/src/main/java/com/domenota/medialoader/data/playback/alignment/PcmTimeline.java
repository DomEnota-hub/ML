package com.domenota.medialoader.data.playback.alignment;

/** Continuous decoded sample clock, explicitly mapped to playback zero.
 * Raw MP3 has no container edit list: its first compressed frame is the
 * relative stream origin. For other containers do not guess a nonzero origin.
 * A small leading delay is represented in PCM, not hidden by relaxing drift.
 * Android decoder/player correspondence still requires real-device QA. */
public final class PcmTimeline {
  public static final long ROUNDING_US = 2000L;
  public static final long MAX_START_OFFSET_US = 250000L;
  public enum Reason {
    SOURCE_ORIGIN("Не удалось определить начало временной шкалы аудио"),
    RANGE("Неподдерживаемая временная шкала аудио"),
    START_OFFSET("Слишком большое начальное смещение аудио"),
    RATE_CHANGED("Частота PCM изменилась во время декодирования"),
    DISCONTINUITY("Обнаружен разрыв временной шкалы аудио");
    final String message;
    Reason(String message){this.message=message;}
  }
  public static final class Failure extends IllegalArgumentException {
    public final Reason reason;
    public final long actualUs, expectedUs;
    Failure(Reason reason,long actualUs,long expectedUs){
      super(reason.message);this.reason=reason;this.actualUs=actualUs;this.expectedUs=expectedUs;
    }
  }
  private long frames=0,originUs=0;
  private int rate=0;
  private final long clockOriginUs;
  public PcmTimeline(){this(0L,false);}
  public PcmTimeline(long firstSourcePtsUs,boolean rawMp3) {
    if(firstSourcePtsUs>=-ROUNDING_US && firstSourcePtsUs<=ROUNDING_US)clockOriginUs=0L;
    else if(rawMp3 && firstSourcePtsUs>0L && firstSourcePtsUs<=MAX_START_OFFSET_US)clockOriginUs=firstSourcePtsUs;
    else throw new Failure(Reason.SOURCE_ORIGIN,firstSourcePtsUs,0L);
  }
  public long clockOriginUs(){return clockOriginUs;}
  public long playbackPtsUs(long ptsUs){
    if(ptsUs< -1000000L || ptsUs>601000000L)throw new Failure(Reason.RANGE,ptsUs,0L);
    return ptsUs-clockOriginUs;
  }
  public void accept(long ptsUs,int count,int sampleRate) {
    if(count<=0)return;
    if(sampleRate<8000 || sampleRate>384000)throw new Failure(Reason.RANGE,ptsUs,0L);
    long mapped=playbackPtsUs(ptsUs);
    if(rate==0) {
      if(Math.abs(mapped)>MAX_START_OFFSET_US)throw new Failure(Reason.START_OFFSET,ptsUs,clockOriginUs);
      if(clockOriginUs!=0L && mapped< -ROUNDING_US)throw new Failure(Reason.SOURCE_ORIGIN,ptsUs,clockOriginUs);
      rate=sampleRate;originUs=ptsUs;
    }
    if(rate!=sampleRate)throw new Failure(Reason.RATE_CHANGED,ptsUs,originUs+frames*1000000L/rate);
    long expected=originUs+frames*1000000L/rate;
    if(Math.abs(ptsUs-expected)>ROUNDING_US)throw new Failure(Reason.DISCONTINUITY,ptsUs,expected);
    frames+=count;
  }
  /** Drop preroll before playback zero, including fractional-frame rounding. */
  public static int skipBeforeZero(long mappedPtsUs,int count,int sampleRate) {
    if(count<=0 || mappedPtsUs>=0)return 0;
    return (int)Math.min(count,((-mappedPtsUs)*sampleRate+999999L)/1000000L);
  }
  /** Represent measured leading silence on the actual 16kHz model clock. */
  public static int leadingSamples(long firstRetainedUs) {
    if(firstRetainedUs<0 || firstRetainedUs>MAX_START_OFFSET_US)
      throw new Failure(Reason.START_OFFSET,firstRetainedUs,0L);
    return (int)((firstRetainedUs*16000L+500000L)/1000000L);
  }
}
