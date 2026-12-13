package com.domenota.medialoader.data.playback.alignment;

import org.junit.Test;
import static org.junit.Assert.*;

public class Stage13DspTest {
    @Test public void reflectMatchesNumpyWithoutRepeatingEdge(){
        assertEquals(2,Stage13Dsp.reflect(-2,5));assertEquals(1,Stage13Dsp.reflect(-1,5));
        assertEquals(3,Stage13Dsp.reflect(5,5));assertEquals(0,Stage13Dsp.reflect(8,5));
    }
    @Test public void fftRoundtripPreservesSamples(){
        double[] re=new double[2048],im=new double[2048];
        for(int i=0;i<re.length;i++)re[i]=Math.sin(i*.17)+.25*Math.cos(i*.21);
        double[] expected=re.clone();
        Stage13Dsp.fft(re,im,false);Stage13Dsp.fft(re,im,true);
        assertArrayEquals(expected,re,1e-10);
        assertArrayEquals(new double[2048],im,1e-10);
    }
    @Test public void nativeClockAndResampleKeepDurationAndChannels(){
        Stage13Dsp.Pcm pcm=new Stage13Dsp.Pcm(48000,2);
        for(int i=0;i<48000;i++)pcm.add(.2f,-.1f);
        Stage13Dsp.Resample src=new Stage13Dsp.Resample(pcm,44100);
        assertEquals(44100,src.size());assertEquals(1000,pcm.durationMs());
        assertEquals(.2f,src.at(20000,0),1e-5f);assertEquals(-.1f,src.at(20000,1),1e-5f);
        assertEquals(0f,src.at(-1,0),0f);assertEquals(0f,src.at(src.size(),1),0f);
    }
    @Test public void uvrIdentityPlanesRestoreStereoMeanWithoutChangingLength(){
        Stage13Dsp.Pcm pcm=new Stage13Dsp.Pcm(44100,2);
        int n=8192;
        for(int i=0;i<n;i++){float v=(float)Math.sin(2*Math.PI*i/64);pcm.add(v*.2f,v*.1f);}
        float[] planes=Stage13Dsp.uvrInput(new Stage13Dsp.Resample(pcm,44100),0,()->{});
        assertEquals(4*2048*256,planes.length);
        Stage13Dsp.Pcm vocal=new Stage13Dsp.Pcm(44100,1);
        Stage13Dsp.appendVocal(planes,vocal,n,()->{});
        assertEquals(n,vocal.size());
        for(int i=0;i<n;i++)assertEquals((pcm.get(i,0)+pcm.get(i,1))*.5f,vocal.get(i,0),.001f);
    }
    @Test public void tifaMagnitudeReflectAndLogMatchNumpyGolden(){
        float[] pcm=new float[4800],mel=new float[80*1025];
        for(int i=0;i<pcm.length;i++)pcm[i]=(float)(.2*Math.sin(2*Math.PI*750*i/48000)+.1*Math.cos(2*Math.PI*1500*i/48000));
        mel[32]=1;mel[1025+64]=1;mel[2050+100]=1;
        float[][] f=Stage13Dsp.features(pcm,mel,()->{});
        assertEquals(10,f.length);assertEquals(80,f[0].length);
        float[][] expected={{3.8265364f,3.9123075f,-.8973056f},{4.6288867f,3.9357395f,-11.512925f},{3.8468332f,3.942485f,-.64062685f}};
        int[] frames={0,3,9};
        for(int i=0;i<3;i++)for(int m=0;m<3;m++)assertEquals(expected[i][m],f[frames[i]][m],.0002f);
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsNonfiniteNativePcm(){
        new Stage13Dsp.Pcm(44100,2).add(Float.NaN,0);
    }
    @Test(expected=IllegalStateException.class) public void fftPipelineHonorsCancellation(){
        Stage13Dsp.Pcm pcm=new Stage13Dsp.Pcm(44100,2);pcm.add(0,0);
        Stage13Dsp.uvrInput(new Stage13Dsp.Resample(pcm,44100),0,()->{throw new IllegalStateException("cancelled");});
    }
}
