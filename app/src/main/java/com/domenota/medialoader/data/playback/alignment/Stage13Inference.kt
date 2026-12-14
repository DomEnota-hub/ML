package com.domenota.medialoader.data.playback.alignment

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.OrtException
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.editor.GigaAmModelStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Explicit single-track, local research pipeline. All refined intervals are drafts. */
internal object Stage13Inference {
    private val env get()=OrtEnvironment.getEnvironment()
    private fun session(file:File,optimization:OrtSession.SessionOptions.OptLevel?=null):OrtSession=OrtSession.SessionOptions().use{options->
        options.setIntraOpNumThreads(2);options.setInterOpNumThreads(1)
        options.setCPUArenaAllocator(optimization!=null);options.setMemoryPatternOptimization(false)
        if(optimization!=null)options.setOptimizationLevel(optimization)
        env.createSession(file.path,options)
    }
    private fun memory(context:Context,required:Long=900L*1024*1024) {
        val info=ActivityManager.MemoryInfo().also{context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)}
        if(info.lowMemory||info.availMem<required)throw AlignmentMemoryUnavailable()
    }
    private class Trace {
        private var previous=SystemClock.elapsedRealtime()
        private val start=previous
        fun phase(name:String,extra:String="") {
            val now=SystemClock.elapsedRealtime();val r=Runtime.getRuntime()
            AppLog.i("LyricsAlignment","STAGE13 · stage=$name · elapsedMs=${now-start} · phaseMs=${now-previous} · javaKiB=${(r.totalMemory()-r.freeMemory())/1024} · nativeKiB=${Debug.getNativeHeapAllocatedSize()/1024} · pssKiB=${Debug.getPss()}"+extra)
            previous=SystemClock.elapsedRealtime()
        }
    }
    private data class Encoded(val ids:IntArray,val groups:IntArray)
    private fun floats(result:OrtSession.Result,name:String,size:Int):FloatArray{
        val tensor=result.get(name).orElseThrow{IllegalStateException("Нет выхода модели: $name")} as OnnxTensor
        val b=tensor.floatBuffer
        require(b.remaining()==size){"Output $name: expected $size elements, got ${b.remaining()}"}
        return FloatArray(size).also{b.get(it);require(it.all{v->v.isFinite()}){"Nonfinite output $name"}}
    }
    private fun floatTensor(a:FloatArray,vararg shape:Long)=OnnxTensor.createTensor(env,FloatBuffer.wrap(a),shape)
    private fun longTensor(a:LongArray,vararg shape:Long)=OnnxTensor.createTensor(env,LongBuffer.wrap(a),shape)

    /** G2P diagnostics contain only model operation names, tensor errors and aggregate counts. */
    private class G2pTrace {
        var stage="START"
        var step=-1
        fun mark(name:String,index:Int=-1){stage=name;step=index}
        fun failed(error:Exception,mode:String,scope:String) {
            val detail=if(error is OrtException)error.message.orEmpty()
                .replace(Regex("""[/\\][^\s,;]+"""),"<path>").replace('\n',' ').replace('\r',' ').take(700)
                else if(error is IllegalArgumentException && error.message.orEmpty().startsWith("Output "))error.message.orEmpty()
                else ""
            AppLog.w("LyricsAlignment","STAGE13_G2P_ERROR · mode=$mode · scope=$scope · stage=$stage · step=$step · type=${error.javaClass.simpleName} · detail=$detail")
        }
    }
    private fun g2pWord(word:String,chars:JSONObject,reverse:Map<Int,String>,enc:OrtSession,dec:OrtSession,
        trace:G2pTrace,check:()->Unit):List<String>?{
        check();if(word.isEmpty()||word.length>80||word.any{!chars.has(it.toString())})return null
        trace.mark("ENCODER_INPUT")
        val ids=(listOf(2L)+word.map{chars.getLong(it.toString())}+3L).toLongArray()
        longTensor(ids,1,ids.size.toLong()).use{input->
            trace.mark("ENCODER_RUN")
            enc.run(mapOf("input_ids" to input)).use{result->
                trace.mark("ENCODER_OUTPUT")
                // The pinned encoder strips BOS/EOS: confirmed actual output [1, word.length, 128].
                val positions=word.length
                val output=result.get("encoder_outputs").orElseThrow{IllegalStateException("Нет выхода энкодера")} as OnnxTensor
                require(output.info.shape.contentEquals(longArrayOf(1,positions.toLong(),128))){"G2P encoder shape mismatch"}
                val encData=floats(result,"encoder_outputs",positions*128)
                var h=floats(result,"hidden",2*256);var c=floats(result,"cell",2*257)
                floatTensor(encData,1,positions.toLong(),128).use{encoded->
                    var token=2L;val out=ArrayList<String>()
                    for(step in 0 until 48){
                        check();trace.mark("DECODER_INPUT",step)
                        longTensor(longArrayOf(token),1,1).use{tin->
                            floatTensor(h,2,1,256).use{hin->
                                floatTensor(c,2,1,257).use{cin->
                                    trace.mark("DECODER_RUN",step)
                                    dec.run(mapOf("decoder_input" to tin,"hidden" to hin,"cell" to cin,"encoder_outputs" to encoded)).use{r->
                                        trace.mark("DECODER_OUTPUT",step)
                                        val logits=floats(r,"logits",49)
                                        var best=0;for(k in 1 until logits.size)if(logits[k]>logits[best])best=k
                                        token=best.toLong();h=floats(r,"hidden_out",2*256);c=floats(r,"cell_out",2*257)
                                    }
                                }
                            }
                        }
                        if(token==3L)return out.takeIf{it.isNotEmpty()}
                        if(token<=3)return null // UNK/PAD/BOS are not actual phonemes.
                        val p=reverse[token.toInt()]?:return null
                        out.add(p)
                    }
                }
            }
        }
        return null // No EOS: never use truncated or invented phonemes.
    }
    private fun g2p(root:File,words:Set<String>,known:MutableMap<String,List<String>>,check:()->Unit){
        val missing=words.filter{known[it]==null&&known[it.replace('ё','е')]==null}
        AppLog.i("LyricsAlignment","STAGE13_G2P · stage=DICTIONARY_READY · words=${words.size} · missing=${missing.size}")
        if(missing.isEmpty()){
            AppLog.i("LyricsAlignment","STAGE13_G2P · stage=NOT_NEEDED")
            return
        }
        val trace=G2pTrace()
        trace.mark("VOCABULARIES")
        val chars=JSONObject(File(root,"g2p_char.json").readText())
        val phones=JSONObject(File(root,"g2p_phonemes.json").readText())
        val reverse=phones.keys().asSequence().associateBy{phones.getInt(it)}
        val expected=listOf("ny","e","j","r","ax","sy","e","ty")
        val pending=missing.toMutableSet()
        var generated=0
        for(mode in listOf(OrtSession.SessionOptions.OptLevel.BASIC_OPT,OrtSession.SessionOptions.OptLevel.NO_OPT)){
            check()
            if(pending.isEmpty())break
            try {
                trace.mark("ENCODER_SESSION")
                AppLog.i("LyricsAlignment","STAGE13_G2P · stage=ENCODER_OPEN · mode=$mode")
                session(File(root,"g2p_encoder.onnx"),mode).use{enc->
                    trace.mark("DECODER_SESSION")
                    AppLog.i("LyricsAlignment","STAGE13_G2P · stage=DECODER_OPEN · mode=$mode")
                    session(File(root,"g2p_decoder.onnx"),mode).use{dec->
                        check()
                        require(g2pWord("нейросеть",chars,reverse,enc,dec,trace,check)==expected){"G2P reference mismatch"}
                        AppLog.i("LyricsAlignment","STAGE13_G2P · stage=PROBE_OK · mode=$mode")
                        var consecutive=0
                        for(word in pending.toList()){
                            check()
                            try {
                                val result=g2pWord(word,chars,reverse,enc,dec,trace,check)
                                if(result!=null){known[word]=result;generated++}
                                // Unsupported words are rejected, not retried as a runtime error.
                                pending.remove(word);consecutive=0
                            }catch(error:Exception){
                                if(error is CancellationException||error is AlignmentMemoryUnavailable)throw error
                                check()
                                trace.failed(error,mode.name,"WORD")
                                if(++consecutive>=3)break
                            }
                        }
                    }
                }
            }catch(error:Exception){
                if(error is CancellationException||error is AlignmentMemoryUnavailable)throw error
                check()
                trace.failed(error,mode.name,"SESSION_OR_PROBE")
            }
        }
        val unresolved=missing.count{known[it]==null}
        AppLog.i("LyricsAlignment","STAGE13_G2P · stage=COMPLETE · generated=$generated · unresolved=$unresolved · runtimePending=${pending.size}")
        if(unresolved>0)AppLog.w("LyricsAlignment","STAGE13_G2P · stage=PARTIAL · unresolved=$unresolved · affectedLinesRemainUnset=true")
    }
    private fun encode(root:File,lines:List<String>,check:()->Unit):List<List<Encoded>> {
        val normalized=lines.map{LyricsPhoneticText.alternatives(it)}
        val wordPattern=Regex("[а-яё]+")
        val alphabet="абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        val words=normalized.flatten().flatMap{wordPattern.findAll(it).map{m->m.value}.toList()}.toSet()
        require(words.size<=8000){"Слишком большой словарь текста"}
        val wanted=words+words.map{it.replace('ё','е')}
        val known=HashMap<String,List<String>>()
        File(root,"ru_dict.txt").bufferedReader().useLines{seq->
            seq.forEachIndexed{i,line->
                if(i%1024==0)check()
                val tab=line.indexOf('\t')
                if(tab>0&&tab==line.lastIndexOf('\t')){
                    val word=line.substring(0,tab)
                    if(word in wanted&&!known.containsKey(word))known[word]=line.substring(tab+1).trim().split(Regex("\\s+"))
                }
            }
        }
        g2p(root,words,known,check)
        val vocab=JSONObject(File(root,"vocabulary.json").readText()).getJSONObject("symbols")
        fun encodeLine(line:String):Encoded? {
            check()
            return if(line.any{it.isLetterOrDigit()&&it !in alphabet})null
            else{
                val ids=ArrayList<Int>();val groups=ArrayList<Int>();var supported=true
                for((index,match) in wordPattern.findAll(line).withIndex()){
                    val w=match.value;val p=known[w]?:known[w.replace('ё','е')]
                    if(p.isNullOrEmpty()){supported=false;break}
                    for(phone in p){
                        val id=vocab.optInt("ru/$phone",-1)
                        if(id !in 4..51){supported=false;break}
                        ids.add(id);groups.add(index)
                    }
                    if(!supported)break
                }
                if(supported&&ids.isNotEmpty()&&ids.size<=800)Encoded(ids.toIntArray(),groups.toIntArray())else null
            }
        }
        return normalized.mapIndexed{i,variants->
            variants.mapNotNull(::encodeLine).also{if(it.isEmpty())AppLog.i("LyricsAlignment","STAGE13_UNSUPPORTED : index=$i : reason="+(if(variants.isEmpty())LyricsPhoneticText.rejection(lines[i]) else "PHONEME_MAPPING"))}
        }
    }
    /** One session for all MIX refinements. Close it before UVR to keep native memory bounded. */
    private class TifaPass(val model:OrtSession,val mel:FloatArray)
    private fun <T> withTifa(context:Context,root:File,mode:String,block:(TifaPass)->T):T{
        val mel=FloatArray(80*1025)
        ByteBuffer.wrap(File(root,"tifa_mel.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(mel)
        memory(context)
        AppLog.i("LyricsAlignment","STAGE13_MODEL · model=TIFA · mode=$mode · stage=SESSION_OPEN")
        return session(File(root,"tifa.onnx")).use{model->
            AppLog.i("LyricsAlignment","STAGE13_MODEL · model=TIFA · mode=$mode · stage=SESSION_READY")
            block(TifaPass(model,mel))
        }
    }
    private fun refine(context:Context,pass:TifaPass,audio:Stage13Dsp.Pcm,encoded:List<Encoded?>,anchors:CtcLyricsAligner.Result,
        duration:Long,mode:String,windows:Array<Stage13LocalAp.Window?>,wanted:BooleanArray,
        check:()->Unit,progress:(Int)->Unit):Array<Stage13Fusion.Candidate?> {
        val rows=arrayOfNulls<Stage13Fusion.Candidate>(encoded.size)
        val resample=Stage13Dsp.Resample(audio,48000)
        val model=pass.model
        val mel=pass.mel
        var firstRun=true
            for(i in encoded.indices){
                check()
                try{
                    if(!wanted[i])continue
                    val text=encoded[i]?:continue
                    val w=windows[i]?:continue
                    val from=(w.startMs*48).toInt().coerceIn(0,resample.size())
                    val to=(w.endMs*48).toInt().coerceIn(from,resample.size())
                    if(to-from<=48000)continue
                    val tokens=Stage13LocalAp.addAp(text.ids,text.groups)
                    val frames=(to-from)/480
                    val joint=frames.toLong()+tokens.ids.size
                    // Joint attention may materialize [heads, joint, joint]; decline before allocation.
                    memory(context,900L*1024*1024+joint*joint*8*4*2)
                    val features=Stage13Dsp.features(resample.mono(from,to,check),mel,check)
                    val ids=tokens.ids.map{it.toLong()}.toLongArray()
                    OnnxTensor.createTensor(env,arrayOf(features)).use{f->
                        longTensor(ids,1,ids.size.toLong()).use{p->
                            model.run(mapOf("features" to f,"ids" to p)).use{r->
                                @Suppress("UNCHECKED_CAST")
                                val sim=r.get("similarity").orElseThrow{IllegalStateException("Нет выхода TIFA")}.value as Array<FloatArray>
                                val conf=floats(r,"confidence",ids.size)
                                require(sim.size==frames&&sim.all{it.size==ids.size})
                                if(firstRun){AppLog.i("LyricsAlignment","STAGE13_MODEL · model=TIFA · mode=$mode · stage=RUN_OK · frames=$frames · tokens=${ids.size}");firstRun=false}
                                val spans=Stage13LocalAp.decode(sim,tokens.groups,check)
                                val b=spans.indices.filter{tokens.real[it]&&spans[it][1]>spans[it][0]}
                                val agreement=conf.average()
                                if(b.isNotEmpty()){
                                    val s=w.startMs+spans[b.first()][0]*10L
                                    val e=w.startMs+spans[b.last()][1]*10L
                                    val edges=b.first()==tokens.real.indexOfFirst{it}&&b.last()==tokens.real.indexOfLast{it}
                                    if(s>=0&&e>s&&e<=duration&&e<=w.endMs)rows[i]=Stage13Fusion.Candidate(
                                        s,e,if(mode=="MIX")Stage13Fusion.MIX else Stage13Fusion.VOCAL,
                                        b.size.toDouble()/text.ids.size,agreement,edges)
                                }
                                AppLog.i("LyricsAlignment","STAGE13_LINE · mode=$mode · index=$i · startMs=${rows[i]?.start?:-1} · endMs=${rows[i]?.end?:-1} · phones=${text.ids.size} · emitted=${b.size} · agreement=$agreement · edges=${rows[i]?.edges?:false} · anchor=${anchors.onsetsMs[i]>=0}")
                            }
                        }
                    }
                }catch(error:OrtException){
                    check();AppLog.w("LyricsAlignment","STAGE13_LINE_ERROR · mode=$mode · index=$i · type=${error.javaClass.simpleName}")
                }catch(error:IllegalArgumentException){
                    check();AppLog.w("LyricsAlignment","STAGE13_LINE_ERROR · mode=$mode · index=$i · type=${error.javaClass.simpleName}")
                }finally{progress(i+1)}
            }
        return rows
    }
    private fun separate(context:Context,root:File,mix:Stage13Dsp.Pcm,cores:BooleanArray,check:()->Unit,progress:(Int)->Unit):Stage13Dsp.Pcm{
        val source=Stage13Dsp.Resample(mix,44100)
        val count=source.size();val vocal=Stage13Dsp.Pcm(44100,1)
        require(cores.size==(count+Stage13Dsp.CORE-1)/Stage13Dsp.CORE)
        var ran=false
        memory(context)
        AppLog.i("LyricsAlignment","STAGE13_MODEL · model=UVR · stage=SESSION_OPEN")
        session(File(root,"uvr.onnx")).use{uvr->
            AppLog.i("LyricsAlignment","STAGE13_MODEL · model=UVR · stage=SESSION_READY")
            var pos=0
            while(pos<count){
                check()
                val length=minOf(Stage13Dsp.CORE,count-pos)
                if(!cores[pos/Stage13Dsp.CORE]){
                    // Sparse zero blocks are never read by a selected TIFA window.
                    vocal.appendSilence(length,check)
                    pos+=length;progress((pos*100L/count).toInt());continue
                }
                memory(context)
                val data=Stage13Dsp.uvrInput(source,pos,check)
                floatTensor(data,1,4,2048,256).use{input->
                    uvr.run(mapOf("input" to input)).use{result->
                        val planes=floats(result,"output",data.size)
                        if(!ran){AppLog.i("LyricsAlignment","STAGE13_MODEL · model=UVR · stage=RUN_OK · elements=${planes.size}");ran=true}
                        Stage13Dsp.appendVocal(planes,vocal,minOf(Stage13Dsp.CORE,count-pos),check)
                    }
                }
                pos+=minOf(Stage13Dsp.CORE,count-pos);progress((pos*100L/count).toInt())
            }
        }
        check(vocal.size()==count){"UVR изменил длительность"}
        return vocal
    }
    suspend fun align(context:Context,uri:Uri,lines:List<String>,allowed:()->Boolean,progress:(String,Int?)->Unit,
        cachedAnchors:()->CtcLyricsAligner.Result?={null},rememberAnchors:(CtcLyricsAligner.Result)->Unit={}):CtcLyricsAligner.Result?{
        val coroutine=currentCoroutineContext()
        fun check(){coroutine.ensureActive();check(allowed()&&ExperimentalLyricsAccess.allowed(context)){"Доступ отозван"}}
        check();require(lines.size in 1..500);memory(context)
        val trace=Trace()
        progress("Проверка пакета UVR + TIFA",0)
        return Stage13Models(context).withVerified{root->
            check();trace.phase("MODELS_VERIFIED")
            progress("Подготовка фонем",1)
            val pronunciations=encode(root,lines,::check)
            val encoded=pronunciations.map{it.firstOrNull()}
            trace.phase("G2P_DONE"," · supported=${encoded.count{it!=null}} · total=${lines.size}")
            if(encoded.none{it!=null}){
                AppLog.w("LyricsAlignment","STAGE13_REJECT · reason=NO_SUPPORTED_PHONEMES")
                return@withVerified null
            }
            check()
            var decoded:Stage13Dsp.Pcm?=null
            val retry=cachedAnchors()
            val inferred=if(retry!=null && GigaAmModelStore(context).verifyInstalled()){
                check();progress("Повторное использование анализа",25)
                trace.phase("GIGAAM_REUSED"," · anchors=${retry.onsetsMs.count{it>=0}}")
                retry
            }else GigaAmInference.align(context,uri,lines,allowed,{phase,percent->
                progress(phase,percent?.let{2+it*23/100})
            },research=true,decodeAudio={
                val both=LyricsAudioDecoder.decodeBoth(context,uri,::check)
                decoded=both.native
                both.mono
            })
            val anchors=inferred?:CtcLyricsAligner.Result(LongArray(lines.size){-1},LongArray(lines.size){-1},Double.NaN,BooleanArray(lines.size))
            check();if(anchors.onsetsMs.any{it>=0})rememberAnchors(anchors)
            trace.phase("GIGAAM_DONE"," · anchors=${anchors.onsetsMs.count{it>=0}} · lines=${lines.size}")
            progress("Декодирование стерео",26)
            val reusedPcm=decoded!=null
            val mix=decoded?:LyricsAudioDecoder.decodeNative(context,uri,::check)
            decoded=null
            val duration=mix.durationMs()
            // The final CTC frame can round beyond the decoder duration. Never use an invalid anchor.
            for(i in anchors.onsetsMs.indices)if(anchors.onsetsMs[i]>=duration||anchors.endsMs[i]>duration){
                anchors.onsetsMs[i]=-1;anchors.endsMs[i]=-1
            }
            val independent=anchors.onsetsMs.none{it>=0}
            trace.phase("STEREO_READY"," · durationMs=$duration · rate=${mix.rate} · sharedDecode=$reusedPcm")
            val base=Array<Stage13Fusion.Candidate?>(lines.size){i->
                if(anchors.onsetsMs[i]>=0&&anchors.endsMs[i]>anchors.onsetsMs[i])
                    Stage13Fusion.Candidate(anchors.onsetsMs[i],anchors.endsMs[i],Stage13Fusion.GIGA,0.0,0.0,true)
                else null
            }
            val phoneCounts=IntArray(lines.size){encoded[it]?.ids?.size?:0}
            val search=if(independent)Stage13GapSearch.independent(phoneCounts,duration) else Stage13GapSearch.plan(anchors.onsetsMs,anchors.endsMs,phoneCounts,duration)
            val windows=search.windows
            val eligible=BooleanArray(lines.size){windows[it]!=null}
            if(!eligible.any{it}&&independent){mix.clear();return@withVerified null}
            AppLog.i("LyricsAlignment","STAGE13_SEARCH : independent=$independent : alternatives=${pronunciations.count{it.size>1}}")
            AppLog.i("LyricsAlignment","STAGE13_WINDOW_PLAN · eligible=${eligible.count{it}} · gapSearch=${search.estimated.count{it}} · total=${lines.size} · windowMs=${windows.filterNotNull().sumOf{it.endMs-it.startMs}}")
            fun filterSearch(rows:Array<Stage13Fusion.Candidate?>):Array<Stage13Fusion.Candidate?>{
                var rejected=0
                for(i in rows.indices)if(search.estimated[i]&&rows[i]!=null&&(!Stage13GapSearch.admissible(rows[i],phoneCounts[i])||
                    independent&&(rows[i]!!.coverage<.95||rows[i]!!.agreement<.92))){
                    rows[i]=null;rejected++
                }
                AppLog.i("LyricsAlignment","STAGE13_GAP_FILTER · rejected=$rejected")
                return rows
            }
            var vocals:Stage13Dsp.Pcm?=null
            try {
                progress("TIFA · исходное аудио",27)
                val empty=arrayOfNulls<Stage13Fusion.Candidate>(lines.size)
                val (a,first)=withTifa(context,root,"MIX"){pass->
                val a=filterSearch(refine(context,pass,mix,encoded,anchors,duration,"MIX",windows,eligible,::check){n->
                    progress("TIFA · исходное аудио",27+n*20/lines.size)
                })
                var first=Stage13Fusion.fuse(base,a,empty,duration,::check)
                // Strong original phonetic evidence is not a pronunciation problem, even when
                // the ordered fusion selected its GigaAM anchor. Retry conflicts separately.
                for(variant in 1..2){
                    val wantedAlt=BooleanArray(lines.size){i->eligible[i]&&pronunciations[i].size>variant&&
                        a[i]?.strong()!=true}
                    if(!wantedAlt.any{it}){
                        AppLog.i("LyricsAlignment","STAGE13_ALTERNATIVE : pass=$variant : requested=0 : accepted=0")
                        continue
                    }
                    val alt=pronunciations.map{it.getOrNull(variant)}
                    val candidates=refine(context,pass,mix,alt,anchors,duration,"MIX",windows,wantedAlt,::check){}
                    var accepted=0
                    for(i in candidates.indices){
                        val c=candidates[i]?:continue
                        if(!c.strong()||!c.valid(duration)||search.estimated[i]&&!Stage13GapSearch.admissible(c,alt[i]?.ids?.size?:0)||
                            independent&&(c.coverage<.95||c.agreement<.92))continue
                        val prior=a[i]
                        if(prior!=null&&c.score(base[i])<=prior.score(base[i]))continue
                        a[i]=c
                        val trial=Stage13Fusion.fuse(base,a,empty,duration,::check)
                        if(trial.matched()>=first.matched()&&trial.sources[i]==Stage13Fusion.MIX&&
                            first.sources.indices.all{first.sources[it]==Stage13Fusion.NONE||trial.sources[it]!=Stage13Fusion.NONE}){first=trial;accepted++}
                        else a[i]=prior
                    }
                    AppLog.i("LyricsAlignment","STAGE13_ALTERNATIVE : pass=$variant : requested=${wantedAlt.count{it}} : accepted=$accepted")
                }
                // Repair genuine conflicts by acoustic re-inference of the pair on narrower
                // search proposals. Never save a proposed boundary or sacrifice a covered row.
                var attempts=0
                var recovered=0
                if(!independent)for(i in a.indices){
                    if(attempts>=4)break
                    if(first.sources[i]!=Stage13Fusion.NONE||a[i]?.strong()!=true)continue
                    for(j in intArrayOf(i-1,i+1)){
                        if(attempts>=4||first.sources[i]!=Stage13Fusion.NONE)break
                        val proposed=Stage13Fusion.conflictWindows(i,j,a,first,windows)?:continue
                        attempts++
                        val wantedPair=BooleanArray(lines.size){proposed[it]!=null}
                        val retryRows=refine(context,pass,mix,encoded,anchors,duration,"MIX",proposed,wantedPair,::check){}
                        val x=retryRows[i];val y=retryRows[j]
                        AppLog.i("LyricsAlignment","STAGE13_CONFLICT_PAIR : missing=$i : neighbour=$j : acoustic=${x!=null&&y!=null}")
                        if(x==null||y==null||!Stage13GapSearch.admissible(x,phoneCounts[i])||
                            !Stage13GapSearch.admissible(y,phoneCounts[j]))continue
                        val oldX=a[i];val oldY=a[j]
                        a[i]=x;a[j]=y
                        val trial=Stage13Fusion.fuse(base,a,empty,duration,::check)
                        if(trial.matched()>first.matched()&&trial.sources[i]==Stage13Fusion.MIX&&
                            trial.sources[j]==Stage13Fusion.MIX&&first.sources.indices.all{
                                first.sources[it]==Stage13Fusion.NONE||trial.sources[it]!=Stage13Fusion.NONE
                            }){first=trial;recovered++}
                        else{a[i]=oldX;a[j]=oldY}
                    }
                }
                AppLog.i("LyricsAlignment","STAGE13_CONFLICT : attempts=$attempts : recovered=$recovered")
                a to first
                }
                trace.phase("MIX_DONE"," · candidates=${a.count{it!=null}} · matched=${first.matched()} · mix=${first.count(Stage13Fusion.MIX)} · giga=${first.count(Stage13Fusion.GIGA)} · adjusted=${first.adjusted}")
                val requested=if(independent)BooleanArray(lines.size) else Stage13Fusion.precisionVocal(base,a,first,eligible)
                val samples=Stage13Dsp.Resample(mix,44100).size()
                val vocalWindows=Stage13Fusion.vocalWindows(windows,requested,base,a,first)
                val originalCores=Stage13Fusion.vocalCores(vocalWindows,requested,samples)
                val wanted=Stage13Fusion.precisionBudgetVocal(vocalWindows,requested,base,a,first,samples)
                val cores=Stage13Fusion.vocalCores(vocalWindows,wanted,samples)
                AppLog.i("LyricsAlignment","STAGE13_UVR_PLAN · rows=${wanted.count{it}} · requestedRows=${requested.count{it}} · cores=${cores.count{it}} · requestedCores=${originalCores.count{it}} · totalCores=${cores.size} · narrowed=${windows.indices.count{windows[it]!==vocalWindows[it]}}")
                var b=empty
                if(cores.any{it}){
                    try{
                        progress("UVR · отделение вокала",50)
                        val v=separate(context,root,mix,cores,::check){p->progress("UVR · отделение вокала",50+p*25/100)}
                        vocals=v
                        mix.clear();trace.phase("UVR_DONE"," · samples=${v.size()} · cores=${cores.count{it}}")
                        progress("TIFA · вокал",75)
                        b=withTifa(context,root,"VOCAL"){pass->
                            filterSearch(refine(context,pass,v,encoded,anchors,duration,"VOCAL",vocalWindows,wanted,::check){n->
                                progress("TIFA · вокал",75+n*23/lines.size)
                            })
                        }
                    }catch(error:OrtException){
                        check();AppLog.w("LyricsAlignment","STAGE13_OPTIONAL_VOCAL_FAILED · type=${error.javaClass.simpleName}")
                    }catch(error:AlignmentMemoryUnavailable){
                        check();AppLog.w("LyricsAlignment","STAGE13_OPTIONAL_VOCAL_FAILED · type=MEMORY")
                    }
                }else trace.phase("UVR_SKIPPED"," · reason=MIX_SUFFICIENT")
                check()
                val precise=Stage13Fusion.fusePrecise(base,a,b,duration,::check)
                // Never lose a row already admitted by the initial ordered path.
                val merged=if(first.sources.indices.all{first.sources[it]==Stage13Fusion.NONE||
                        precise.sources[it]!=Stage13Fusion.NONE})precise else first
                for(i in merged.sources.indices){
                    if(merged.sources[i]==Stage13Fusion.NONE)continue
                    val m=a[i];val v=b[i];val g=base[i]
                    val selected=when(merged.sources[i]){
                        Stage13Fusion.MIX->m
                        Stage13Fusion.VOCAL->v
                        Stage13Fusion.GIGA->g
                        else->null
                    }
                    val source=when(merged.sources[i]){
                        Stage13Fusion.MIX->"MIX"
                        Stage13Fusion.VOCAL->"VOCAL"
                        Stage13Fusion.GIGA->"GIGA"
                        else->"NONE"
                    }
                    // Report selected times, model-specific disagreement and trimming, never lyrics.
                    fun delta(candidate:Stage13Fusion.Candidate?,onset:Boolean):Long? =
                        candidate?.let{if(onset)it.start-merged.starts[i] else it.end-merged.ends[i]}
                    AppLog.i("LyricsAlignment","STAGE13_SELECTED · index=$i · source=$source · startMs=${merged.starts[i]} · endMs=${merged.ends[i]}"+
                        " · gigaStartDeltaMs=${delta(g,true)} · gigaEndDeltaMs=${delta(g,false)}"+
                        " · mixStartDeltaMs=${delta(m,true)} · mixEndDeltaMs=${delta(m,false)}"+
                        " · vocalStartDeltaMs=${delta(v,true)} · vocalEndDeltaMs=${delta(v,false)}"+
                        " · coverage=${selected?.coverage} · agreement=${selected?.agreement}")
                }
                if(independent&&merged.matched()*100L<lines.size*70L){
                    AppLog.i("LyricsAlignment","STAGE13_REJECT : reason=INDEPENDENT_COVERAGE : matched=${merged.matched()}")
                    return@withVerified null
                }
                for(i in merged.sources.indices)if(merged.sources[i]==Stage13Fusion.NONE)AppLog.i("LyricsAlignment","STAGE13_MISSING : index=$i : reason="+when{encoded[i]==null->"NO_PHONEMES";!eligible[i]->"NO_SEARCH_WINDOW";a[i]==null&&b[i]==null->"NO_ACOUSTIC_CANDIDATE";else->"ORDER_OR_EVIDENCE"})
                trace.phase("DONE"," · mix=${merged.count(Stage13Fusion.MIX)} · vocal=${merged.count(Stage13Fusion.VOCAL)} · giga=${merged.count(Stage13Fusion.GIGA)} · adjusted=${merged.adjusted} · total=${lines.size} · matched=${merged.matched()} · confirmed=0")
                progress("Проверка синхронизации",99)
                // Never promote acoustic heuristics to confirmed timestamps.
                if(merged.matched()==0)null else CtcLyricsAligner.Result(merged.starts,merged.ends,anchors.globalCer,BooleanArray(lines.size))
            }finally{mix.clear();vocals?.clear()}
        }
    }
}
