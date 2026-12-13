package com.domenota.medialoader.data.playback.alignment

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.domenota.medialoader.core.logging.AppLog
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import java.nio.ByteOrder

/** Bounded in-memory PCM, never written to disk. Platform resampling needs device QA. */
internal object LyricsAudioDecoder {
    class Pcm {
        private val blocks=ArrayList<FloatArray>()
        var size=0;private set
        fun add(value:Float) {
            require(value.isFinite() && size<16000*600){"Композиция слишком длинная или PCM повреждён"}
            if(size%320000==0)blocks.add(FloatArray(320000))
            blocks[size/320000][size%320000]=value;size++
        }
        fun slice(start:Int,end:Int)=FloatArray(end-start){index->val p=start+index;blocks[p/320000][p%320000]}
    }
    suspend fun decode(context:Context,uri:Uri,check:()->Unit):Pcm {
        val pcm=Pcm()
        val ok=decodePcm(context,uri,check){sample->
            if(pcm.size%4096==0)check();pcm.add(sample)
        }
        check();require(ok && pcm.size>=320){"Не удалось декодировать аудио"};return pcm
    }
    internal data class Both(val mono:Pcm,val native:Stage13Dsp.Pcm)
    /** One MediaCodec pass, same native clock and exact pinned GigaAM resampler as the independent routes. */
    suspend fun decodeBoth(context:Context,uri:Uri,check:()->Unit):Both {
        val mono=Pcm()
        var native:Stage13Dsp.Pcm?=null
        val ok=decodePcm(context,uri,check,nativeOutput={rate,left,right->
            val p=native?:Stage13Dsp.Pcm(rate,2).also{native=it}
            require(p.rate==rate){"Частота PCM изменилась"}
            if(p.size()%4096==0)check()
            p.add(left,right)
        },monoOutput=true){sample->
            if(mono.size%4096==0)check()
            mono.add(sample)
        }
        check()
        val p=requireNotNull(native)
        require(ok&&p.size()>=2048&&mono.size>=320){"Не удалось декодировать аудио"}
        AppLog.i("LyricsAlignment","PCM_SHARED · nativeSamples=${p.size()} · monoSamples=${mono.size} · nativeRate=${p.rate}")
        return Both(mono,p)
    }
    /** Same admitted playback timeline, native stereo only for the explicit stage13 pilot. */
    suspend fun decodeNative(context:Context,uri:Uri,check:()->Unit):Stage13Dsp.Pcm {
        var pcm:Stage13Dsp.Pcm?=null
        val ok=decodePcm(context,uri,check,nativeOutput={rate,left,right->
            val p=pcm?:Stage13Dsp.Pcm(rate,2).also{pcm=it}
            require(p.rate==rate){"Частота PCM изменилась"}
            if(p.size()%4096==0)check()
            p.add(left,right)
        }){}
        check()
        return requireNotNull(pcm).also{require(ok&&it.size()>=2048){"Не удалось декодировать стерео PCM"}}
    }
    /** Track MIME alone does not distinguish raw MP3 from MPEG audio in a
     * container with an independent presentation timeline. Only a confirmed
     * MPEG audio container is admitted for a nonzero compressed-stream origin. */
    private fun rawMpegAudio(context:Context,uri:Uri):Boolean {
        return runCatching {
            val metadata=MediaMetadataRetriever()
            try {
                metadata.setDataSource(context,uri)
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)=="audio/mpeg"
            } finally { metadata.release() }
        }.getOrDefault(false)
    }
    private suspend fun decodePcm(context:Context,uri:Uri,checkWork:()->Unit,nativeOutput:((Int,Float,Float)->Unit)?=null,monoOutput:Boolean=nativeOutput==null,accept:(Float)->Unit):Boolean {
        val active = coroutineContext
        val previousPriority = android.os.Process.getThreadPriority(android.os.Process.myTid())
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var resampler:LyricsAudioResampler?=null
        try {
            extractor.setDataSource(context,uri,null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val mime=requireNotNull(format.getString(MediaFormat.KEY_MIME))
            val sourceStartUs=extractor.sampleTime
            if(sourceStartUs == -1L && extractor.sampleTrackIndex < 0)return false
            val safeMime=mime.takeIf{it in setOf("audio/mpeg","audio/mp4a-latm","audio/flac","audio/opus","audio/vorbis","audio/raw","audio/3gpp","audio/amr-wb","audio/alac")} ?: "other"
            val rawMp3=sourceStartUs>PcmTimeline.ROUNDING_US && sourceStartUs<=PcmTimeline.MAX_START_OFFSET_US &&
                mime=="audio/mpeg" && rawMpegAudio(context,uri)
            checkWork()
            AppLog.i("LyricsAlignment","PCM_SOURCE · mime=$safeMime · sourceStartUs=$sourceStartUs · rawMp3=$rawMp3 · rate=${format.getInteger(MediaFormat.KEY_SAMPLE_RATE)} · channels=${format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)}")
            // The zero-origin MPEG audio case is also eligible; the timeline itself
            // requires the exact first short slot and subsequent full slot cadence.
            val timeline=PcmTimeline(sourceStartUs,rawMp3,mime=="audio/mpeg")
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format,null,null,0); codec.start()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            require(LyricsAudioResampler.supports(rate) && channels in 1..16){"Неподдерживаемая частота или число каналов аудио"}
            if(nativeOutput!=null)require(rate in 8000..48000 && channels in 1..2){"Stage13 поддерживает моно и стерео до 48 кГц"}
            var inputDone = false
            var emptyPolls = 0
            val info = MediaCodec.BufferInfo()
            var started=false;var accepted=0L;var outputBuffers=0
            AppLog.i("LyricsAlignment","PCM_CODEC · name=${codec.name.takeIf{it.matches(Regex("[A-Za-z0-9._-]{1,100}"))} ?: "other"} · encoderDelay=${if(format.containsKey(MediaFormat.KEY_ENCODER_DELAY))format.getInteger(MediaFormat.KEY_ENCODER_DELAY) else -1} · encoderPadding=${if(format.containsKey(MediaFormat.KEY_ENCODER_PADDING))format.getInteger(MediaFormat.KEY_ENCODER_PADDING) else -1}")
            while (true) {
                active.ensureActive()
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10000)
                    if (index >= 0) {
                        val buffer = requireNotNull(codec.getInputBuffer(index)); buffer.clear()
                        val size = extractor.readSampleData(buffer,0)
                        if (size < 0) { codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(index,0,size,extractor.sampleTime,0); extractor.advance() }
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info,10000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val output = codec.outputFormat
                        val nextRate=output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val nextChannels=output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val nextEncoding=if(output.containsKey(MediaFormat.KEY_PCM_ENCODING))output.getInteger(MediaFormat.KEY_PCM_ENCODING)else AudioFormat.ENCODING_PCM_16BIT
                        require(!started || (nextRate==rate && nextChannels==channels && nextEncoding==encoding)){"Формат PCM изменился"}
                        rate=nextRate;channels=nextChannels;encoding=nextEncoding
                        require(LyricsAudioResampler.supports(rate) && channels in 1..16){"Неподдерживаемая частота или число каналов аудио"}
                        if(nativeOutput!=null)require(rate in 8000..48000&&channels in 1..2){"Stage13: неподдерживаемый PCM"}
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> { check(++emptyPolls < 1000) { "Декодер аудио не отвечает" } }
                    else -> if (index >= 0) {
                        emptyPolls = 0
                        try {
                            val buffer = requireNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset); buffer.limit(info.offset+info.size)
                            val sampleBytes = when (encoding) { AudioFormat.ENCODING_PCM_16BIT -> 2; AudioFormat.ENCODING_PCM_FLOAT -> 4; else -> error("Неподдерживаемый формат PCM") }
                            val frameBytes=sampleBytes*channels
                            require(buffer.remaining()%frameBytes==0){"Неполный аудиокадр PCM"}
                            val frames=buffer.remaining()/frameBytes
                            // Validate every real buffer, including preroll, on the raw clock.
                            // Zero-length EOS/configuration buffers have no meaningful timestamp.
                            if(frames>0 && outputBuffers++<3)
                                AppLog.i("LyricsAlignment","PCM_BUFFER · index=$outputBuffers · ptsUs=${info.presentationTimeUs} · frames=$frames · rate=$rate · flags=${info.flags}")
                            val initialGap=timeline.accept(info.presentationTimeUs,frames,rate)
                            if(initialGap>0){
                                AppLog.i("LyricsAlignment","PCM_INITIAL_SLOT · paddedFrames=$initialGap · rate=$rate · ptsUs=${info.presentationTimeUs}")
                                if(nativeOutput!=null)repeat(initialGap){nativeOutput(rate,0f,0f);accepted++}
                                if(monoOutput){val converter=requireNotNull(resampler){"Начальный кадр PCM не сохранён"};repeat(initialGap){converter.accept(0f)}}
                            }
                            val mapped=if(frames>0)timeline.playbackPtsUs(info.presentationTimeUs) else 0L
                            val skip=PcmTimeline.skipBeforeZero(mapped,frames,rate)
                            buffer.position(buffer.position()+skip*frameBytes)
                            if(!started&&frames>skip){
                                val firstUs=mapped+skip*1_000_000L/rate
                                val padding=PcmTimeline.leadingSamples(firstUs)
                                AppLog.i("LyricsAlignment","PCM_START · ptsUs=${info.presentationTimeUs} · originUs=${timeline.clockOriginUs()} · mappedUs=$firstUs · skippedFrames=$skip · leadingSamples=$padding · rate=$rate · channels=$channels · encoding=$encoding")
                                if(nativeOutput!=null)repeat(((firstUs*rate+500000L)/1000000L).toInt()){nativeOutput(rate,0f,0f);accepted++}
                                if(monoOutput)repeat(padding){accept(0f)}
                                started=true
                            }
                            repeat((frames-skip).coerceAtLeast(0)) {
                                if(nativeOutput!=null){
                                    val left=if(sampleBytes==2)buffer.short/32768f else buffer.float
                                    val right=if(channels==1)left else if(sampleBytes==2)buffer.short/32768f else buffer.float
                                    nativeOutput(rate,left,right);accepted++
                                    if(monoOutput){
                                        val converter=resampler?:LyricsAudioResampler.create(context,rate,
                                            {value->accept(value);accepted++},{active.ensureActive();checkWork()}).also{resampler=it}
                                        converter.accept(((left.toDouble()+right.toDouble())/2.0).toFloat())
                                    }
                                }else{
                                    var mono=0.0
                                    repeat(channels){mono+=if(sampleBytes==2)buffer.short/32768.0 else buffer.float.toDouble()}
                                    val converter=resampler?:LyricsAudioResampler.create(context,rate,
                                        {value->accept(value);accepted++},{active.ensureActive();checkWork()}).also{resampler=it}
                                    converter.accept((mono/channels).toFloat())
                                }
                            }
                        } finally { codec.releaseOutputBuffer(index,false) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            resampler?.finish()
            return accepted>0
        } catch(error:PcmTimeline.Failure){
            AppLog.w("LyricsAlignment","PCM_TIMELINE_REJECT · reason=${error.reason.name} · actualUs=${error.actualUs} · expectedUs=${error.expectedUs}")
            throw error
        } finally {
            runCatching{resampler?.close()}
            decoder?.let { runCatching { it.stop() }; runCatching { it.release() } }; extractor.release()
            android.os.Process.setThreadPriority(previousPriority)
        }
    }
}
