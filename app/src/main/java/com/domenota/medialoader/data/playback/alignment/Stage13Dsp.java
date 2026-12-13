package com.domenota.medialoader.data.playback.alignment;

/** Bounded DSP for the stage13 pilot. No disk PCM, no Android dependency. */
public final class Stage13Dsp {
    private Stage13Dsp() {}
    public static final int FFT_UVR=4096, HOP_UVR=1024, FRAMES_UVR=256, FREQ_UVR=2048;
    public static final int TRIM=2048, CHUNK=261120, CORE=257024;
    private static final int BLOCK=65536;
    public static final class Pcm {
        private final java.util.ArrayList<float[]> blocks=new java.util.ArrayList<>();
        private final int channels;
        private int size;
        public final int rate;
        public Pcm(int rate,int channels){
            if(rate<8000||rate>48000||(channels!=1&&channels!=2))throw new IllegalArgumentException("Unsupported PCM");
            this.rate=rate;this.channels=channels;
        }
        public int size(){return size;}
        public void add(float left,float right){
            if(size>=rate*600||!Float.isFinite(left)||!Float.isFinite(right))throw new IllegalArgumentException("PCM limit");
            if(size%BLOCK==0)blocks.add(null);
            float[] b=blocks.get(size/BLOCK);
            if(b==null){
                long used=Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory();
                if(Runtime.getRuntime().maxMemory()-used<48L*1024*1024)throw new IllegalStateException("PCM heap budget");
                b=new float[BLOCK*channels];blocks.set(size/BLOCK,b);
            }
            int i=size%BLOCK*channels;
            b[i]=left;if(channels==2)b[i+1]=right;size++;
        }
        /** Timeline placeholder for unrequested UVR cores; no allocation for whole unused blocks. */
        public void appendSilence(int count,Runnable check){
            if(count<0||count>rate*600-size)throw new IllegalArgumentException("PCM limit");
            while(count>0){
                check.run();
                if(size%BLOCK==0)blocks.add(null);
                int n=Math.min(count,BLOCK-size%BLOCK);
                size+=n;count-=n;
            }
        }
        public float get(int i,int channel){
            if(i<0||i>=size)return 0;
            float[] b=blocks.get(i/BLOCK);
            return b==null?0:b[i%BLOCK*channels+Math.min(channel,channels-1)];
        }
        public long durationMs(){return Math.round(size*1000.0/rate);}
        public void clear(){blocks.clear();size=0;}
    }
    /** Deterministic band-limited sample conversion. Not FFmpeg bitwise parity. */
    public static final class Resample {
        private final Pcm source;private final int outputRate, outputSize;
        private final float[][] kernels=new float[1024][32];
        public Resample(Pcm source,int rate){
            this.source=source;outputRate=rate;outputSize=(int)Math.round(source.size()*(double)rate/source.rate);
            if(rate!=44100&&rate!=48000)throw new IllegalArgumentException("Output rate");
            double cutoff=Math.min(1.0,(double)rate/source.rate)*.94;
            for(int p=0;p<1024;p++){
                double fraction=p/1024.0,sum=0;
                for(int k=0;k<32;k++){
                    double x=k-15-fraction, v=x*cutoff;
                    double w=(Math.abs(v)<1e-12?1:Math.sin(Math.PI*v)/(Math.PI*v))*cutoff*(.5+.5*Math.cos(Math.PI*x/16));
                    kernels[p][k]=(float)w;sum+=w;
                }
                for(int k=0;k<32;k++)kernels[p][k]/=(float)sum;
            }
        }
        public int size(){return outputSize;}
        public float at(int index,int channel){
            if(index<0||index>=size())return 0;
            if(outputRate==source.rate)return source.get(index,channel);
            double x=index*(double)source.rate/outputRate;int i=(int)x,p=(int)((x-i)*1024);
            double sum=0;float[] k=kernels[p];
            for(int j=0;j<32;j++)sum+=source.get(i+j-15,channel)*k[j];
            return (float)sum;
        }
        public float[] mono(int start,int end,Runnable check){
            if(start<0||end>size()||end<=start||end-start>1200000)throw new IllegalArgumentException("Window");
            float[] result=new float[end-start];
            for(int i=0;i<result.length;i++){if((i&4095)==0)check.run();result[i]=(at(start+i,0)+at(start+i,1))*.5f;}
            return result;
        }
    }
    public static int reflect(int i,int length){
        if(length<2)throw new IllegalArgumentException("Reflect length");
        int p=2*(length-1);i=Math.floorMod(i,p);return i<length?i:p-i;
    }
    public static void fft(double[] re,double[] im,boolean inverse){
        int n=re.length;if(n<2||im.length!=n||(n&(n-1))!=0)throw new IllegalArgumentException("FFT size");
        for(int i=1,j=0;i<n;i++){
            int b=n>>1;while((j&b)!=0){j^=b;b>>=1;}j^=b;
            if(i<j){double t=re[i];re[i]=re[j];re[j]=t;t=im[i];im[i]=im[j];im[j]=t;}
        }
        for(int len=2;len<=n;len<<=1){
            double theta=(inverse?2:-2)*Math.PI/len, wr=Math.cos(theta),wi=Math.sin(theta);
            for(int i=0;i<n;i+=len){
                double a=1,b=0;
                for(int j=0;j<len/2;j++){
                    int u=i+j,v=u+len/2;double r=re[v]*a-im[v]*b,m=re[v]*b+im[v]*a;
                    re[v]=re[u]-r;im[v]=im[u]-m;re[u]+=r;im[u]+=m;
                    double next=a*wr-b*wi;b=a*wi+b*wr;a=next;
                }
            }
        }
        if(inverse)for(int i=0;i<n;i++){re[i]/=n;im[i]/=n;}
    }
    private static double hann(int i,int n){return .5-.5*Math.cos(2*Math.PI*i/n);}
    /** UVR layout [1,4,2048,256], channel-real/imag, zero-padded outer core. */
    public static float[] uvrInput(Resample source,int coreStart,Runnable check){
        float[] out=new float[4*FREQ_UVR*FRAMES_UVR];double[] re=new double[FFT_UVR],im=new double[FFT_UVR];
        double[] window=new double[FFT_UVR];for(int j=0;j<window.length;j++)window[j]=hann(j,FFT_UVR);
        float[] raw=new float[CHUNK];
        for(int c=0;c<2;c++){
          for(int i=0;i<raw.length;i++){if((i&4095)==0)check.run();raw[i]=source.at(coreStart-TRIM+i,c);}
          for(int t=0;t<FRAMES_UVR;t++){
            check.run();
            for(int j=0;j<FFT_UVR;j++){re[j]=raw[reflect(t*HOP_UVR+j-TRIM,CHUNK)]*window[j];im[j]=0;}
            fft(re,im,false);
            for(int f=0;f<FREQ_UVR;f++){out[((c*2)*FREQ_UVR+f)*FRAMES_UVR+t]=(float)re[f];out[((c*2+1)*FREQ_UVR+f)*FRAMES_UVR+t]=(float)im[f];}
          }
        }
        return out;
    }
    /** Match reference zero Nyquist and normalized overlap-add, retain only the central core. */
    public static void appendVocal(float[] planes,Pcm out,int count,Runnable check){
        if(planes.length!=4*FREQ_UVR*FRAMES_UVR||count<0||count>CORE)throw new IllegalArgumentException("UVR shape");
        float[] mono=new float[CHUNK+FFT_UVR],norm=new float[mono.length];
        double[] re=new double[FFT_UVR],im=new double[FFT_UVR];
        double[] window=new double[FFT_UVR];for(int j=0;j<window.length;j++)window[j]=hann(j,FFT_UVR);
        for(int c=0;c<2;c++)for(int t=0;t<FRAMES_UVR;t++){
            check.run();
            for(int f=0;f<FREQ_UVR;f++){
                float r=planes[((c*2)*FREQ_UVR+f)*FRAMES_UVR+t],m=planes[((c*2+1)*FREQ_UVR+f)*FRAMES_UVR+t];
                if(!Float.isFinite(r)||!Float.isFinite(m))throw new IllegalArgumentException("UVR nonfinite");
                re[f]=r;im[f]=m;if(f>0){re[FFT_UVR-f]=r;im[FFT_UVR-f]=-m;}
            }
            re[FREQ_UVR]=0;im[FREQ_UVR]=0;fft(re,im,true);
            for(int j=0;j<FFT_UVR;j++){int i=t*HOP_UVR+j;double w=window[j];mono[i]+=(float)(re[j]*w*.5);if(c==0)norm[i]+=(float)(w*w);}
        }
        for(int j=0;j<count;j++){if((j&4095)==0)check.run();int i=j+2*TRIM;float x=mono[i]/Math.max(norm[i],1e-10f);out.add(x,x);}
    }
    /** TIFA [frames,80] magnitude mel, reflect pad 784, no centered STFT. */
    public static float[][] features(float[] pcm,float[] mel,Runnable check){
        if(pcm.length<=1000||pcm.length>1200000||mel.length!=80*1025)throw new IllegalArgumentException("TIFA feature shape");
        int frames=pcm.length/480;float[][] out=new float[frames][80];
        double[] re=new double[2048],im=new double[2048],mag=new double[1025];
        double[] window=new double[2048];for(int i=0;i<window.length;i++)window[i]=hann(i,2048);
        // Mel triangles are sparse. Preserve nonzero multiplication and summation order.
        int[] first=new int[80],last=new int[80];
        for(int m=0;m<80;m++){
            first[m]=1025;last[m]=0;
            for(int f=0;f<1025;f++){
                float value=mel[m*1025+f];
                if(!Float.isFinite(value))throw new IllegalArgumentException("Nonfinite mel");
                if(value!=0){first[m]=Math.min(first[m],f);last[m]=f+1;}
            }
        }
        for(int t=0;t<frames;t++){
            check.run();
            for(int i=0;i<2048;i++){re[i]=pcm[reflect(t*480+i-784,pcm.length)]*window[i];im[i]=0;}
            fft(re,im,false);for(int f=0;f<1025;f++)mag[f]=Math.hypot(re[f],im[f]);
            for(int m=0;m<80;m++){double sum=0;for(int f=first[m];f<last[m];f++)sum+=mel[m*1025+f]*mag[f];out[t][m]=(float)Math.log(Math.max(1e-5,sum));}
        }
        return out;
    }
}
