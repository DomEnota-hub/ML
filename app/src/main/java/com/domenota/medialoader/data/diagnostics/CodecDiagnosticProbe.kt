package com.domenota.medialoader.data.diagnostics

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Short synthetic MP4 fixture: no user files, audio focus, player surface or playback.
 * Generated blue 64x64 frames and silent mono AAC. Each codec is released on every exit. */
internal object CodecDiagnosticProbe {
    suspend fun decode(context:Context,prefix:String):Boolean{
        val bytes=context.assets.open("diagnostics/codec_probe.b64").bufferedReader().use{
            Base64.decode(it.readText(),Base64.DEFAULT)
        }
        require(bytes.size in 1..8192)
        val source=object:MediaDataSource(){
            override fun getSize()=bytes.size.toLong()
            override fun readAt(position:Long,buffer:ByteArray,offset:Int,size:Int):Int{
                if(position<0||position>=bytes.size)return -1
                val count=minOf(size,bytes.size-position.toInt())
                bytes.copyInto(buffer,offset,position.toInt(),position.toInt()+count)
                return count
            }
            override fun close(){}
        }
        val extractor=MediaExtractor()
        try{
            extractor.setDataSource(source)
            val index=(0 until extractor.trackCount).firstOrNull{
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix)==true
            }?:return false
            val format=extractor.getTrackFormat(index)
            val mime=format.getString(MediaFormat.KEY_MIME)?:return false
            extractor.selectTrack(index)
            val codec=MediaCodec.createDecoderByType(mime)
            var started=false
            try{
                codec.configure(format,null,null,0)
                codec.start();started=true
                val info=MediaCodec.BufferInfo()
                var inputEnded=false
                var samples=0
                var outputEnded=false
                val deadline=SystemClock.elapsedRealtime()+5000L
                while(!outputEnded&&SystemClock.elapsedRealtime()<deadline){
                    currentCoroutineContext().ensureActive()
                    if(!inputEnded){
                        val input=codec.dequeueInputBuffer(5000)
                        if(input>=0){
                            val buffer=requireNotNull(codec.getInputBuffer(input));buffer.clear()
                            val size=extractor.readSampleData(buffer,0)
                            if(size<0){
                                codec.queueInputBuffer(input,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded=true
                            }else{
                                codec.queueInputBuffer(input,0,size,extractor.sampleTime,0)
                                extractor.advance()
                            }
                        }
                    }
                    val output=codec.dequeueOutputBuffer(info,5000)
                    if(output>=0){
                        if(info.size>0&&info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0)samples++
                        outputEnded=info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0
                        codec.releaseOutputBuffer(output,false)
                    }
                }
                return outputEnded&&samples>0
            }finally{
                if(started)runCatching{codec.stop()}
                codec.release()
            }
        }finally{
            extractor.release();source.close()
        }
    }
}
