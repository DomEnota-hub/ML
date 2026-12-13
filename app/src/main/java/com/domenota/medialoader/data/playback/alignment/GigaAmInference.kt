package com.domenota.medialoader.data.playback.alignment

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import com.domenota.medialoader.core.logging.AppLog
import android.util.Base64
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.domenota.medialoader.data.editor.GigaAmModelStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import java.security.MessageDigest

internal class AlignmentMemoryUnavailable : IllegalStateException("Недостаточно свободной памяти для GigaAM")

/** No network, native objects are scoped to a single explicit operation. */
internal object GigaAmInference {
    // Phase-boundary samples only; no media identifiers, lyrics, paths or PCM in the journal.
    // PSS and heap values are process-wide observations, not model-only or peak measurements.
    private class Probe(private val context:Context,private val engine:String) {
        private val started=SystemClock.elapsedRealtime()
        private var previous=started
        fun mark(stage:String,frames:Int?=null,lines:Int?=null) {
            val now=SystemClock.elapsedRealtime()
            val runtime=Runtime.getRuntime()
            val memory=ActivityManager.MemoryInfo().also{context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)}
            AppLog.i("LyricsAlignment","ALIGNMENT_PROBE · engine=$engine · stage=$stage · elapsedMs=${now-started} · phaseMs=${now-previous}"+
                " · javaHeapKiB=${(runtime.totalMemory()-runtime.freeMemory())/1024} · nativeHeapKiB=${Debug.getNativeHeapAllocatedSize()/1024}"+
                " · processPssKiB=${Debug.getPss()} · availableMiB=${memory.availMem/(1024*1024)} · lowMemory=${memory.lowMemory}"+
                (frames?.let{" · frames=$it"}?:"")+(lines?.let{" · lines=$it"}?:""))
            previous=SystemClock.elapsedRealtime()
        }
    }
    suspend fun align(context:Context,uri:Uri,lines:List<String>,allowed:()->Boolean,
        progress:(String,Int?)->Unit,research:Boolean=false,
        decodeAudio:(suspend ()->LyricsAudioDecoder.Pcm)?=null):CtcLyricsAligner.Result? {
        val coroutine=currentCoroutineContext()
        fun check(){coroutine.ensureActive();check(allowed()){ "Трек изменился или доступ отозван" }}
        check()
        val engine=if(research)"GIGAAM_STAGE13_ANCHORS" else "GIGAAM_QA4"
        val probe=Probe(context,engine)
        probe.mark("START",lines=lines.size)
        val memory=ActivityManager.MemoryInfo().also{context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)}
        if(memory.lowMemory || memory.availMem<900L*1024*1024)throw AlignmentMemoryUnavailable()
        progress("Проверка модели",null)
        return GigaAmModelStore(context).withModel { model->
            check();probe.mark("MODEL_VERIFIED");progress("Декодирование аудио",null)
            val pcm=decodeAudio?.invoke()?:LyricsAudioDecoder.decode(context,uri,::check)
            probe.mark("PCM_READY")
            AppLog.i("LyricsAlignment","ALIGNMENT_AUDIO · samples=${pcm.size} · durationMs=${pcm.size*1000L/16000}")
            val raw=context.assets.open("ai/gigaam_v3_filters.b64").bufferedReader().use{Base64.decode(it.readText(),Base64.DEFAULT)}
            require(raw.size==42496 && MessageDigest.getInstance("SHA-256").digest(raw).joinToString(""){"%02x".format(it.toInt() and 255)}==
                "83752fd2d47a6e0c50a2c32c27ff50c365da0f786004884cb4247d9e22d571bc"){"Фильтры GigaAM повреждены"}
            val bytes=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val window=FloatArray(320).also(bytes::get);val mel=FloatArray(161*64).also(bytes::get)
            val features=GigaAmFeatures(window,mel)
            val emissions=ArrayList<FloatArray>()
            progress("Подготовка нейросети",null)
            val environment=OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options->
                options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
                options.setCPUArenaAllocator(false);options.setMemoryPatternOptimization(false)
                environment.createSession(model.path,options).use { session->
                    probe.mark("SESSION_READY");progress("Анализ аудио",0)
                    var start=0
                    while(start<pcm.size) {
                        check();val end=minOf(start+320000,pcm.size)
                        val left=maxOf(0,start-48000);val right=minOf(pcm.size,end+48000+320)
                        if(right-left<320)break
                        val f=features.extract(pcm.slice(left,right),::check)
                        OnnxTensor.createTensor(environment,arrayOf(f)).use { input->
                            OnnxTensor.createTensor(environment,LongBuffer.wrap(longArrayOf(f[0].size.toLong())),longArrayOf(1)).use { length->
                                session.run(mapOf("features" to input,"feature_lengths" to length)).use { output->
                                    @Suppress("UNCHECKED_CAST")
                                    val rows=(output.get("log_probs").orElseThrow{IllegalStateException("Нет выхода GigaAM")}.value as Array<Array<FloatArray>>)[0]
                                    for((i,row)in rows.withIndex()){
                                        val position=left+i*640
                                        if(position>=start && position<end && position<pcm.size-160){
                                            require(position==emissions.size*640 && row.size==34){"Неверная временная шкала GigaAM"}
                                            emissions.add(row.copyOf())
                                        }
                                    }
                                }
                            }
                        }
                        progress("Анализ аудио",(end.toLong()*80/pcm.size).toInt());start=end
                    }
                }
            }
            check();probe.mark("EMISSIONS_READY",frames=emissions.size);progress("Проверка синхронизации",null)
            val report:(String)->Unit={detail->AppLog.i("LyricsAlignment","ALIGNMENT_QUALITY · $detail")}
            val result=if(research)CtcLyricsAligner.alignResearchDraft(emissions.toTypedArray(),lines.toTypedArray(),::check,report)
                else CtcLyricsAligner.alignPartial(emissions.toTypedArray(),lines.toTypedArray(),::check,report)
            check()
            probe.mark("ALIGNMENT_DONE",frames=emissions.size,lines=lines.size)
            val matched=result?.onsetsMs?.count{it>=0}?:0
            val trusted=result?.trusted?.count{it}?:0
            AppLog.i("LyricsAlignment","ALIGNMENT_RESULT · engine=$engine · total=${lines.size} · matched=$matched · trusted=$trusted · draft=${matched-trusted} · missing=${lines.size-matched} · cer=${result?.globalCer?.takeIf{it.isFinite()}?:"unknown"}")
            result
        }
    }
}
