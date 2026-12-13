package com.domenota.medialoader.data.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaCodecList
import androidx.media3.common.MediaItem
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.diagnostics.*
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.core.logging.PerformanceLog
import com.domenota.medialoader.data.editor.*
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.data.playback.*
import com.domenota.medialoader.data.playback.alignment.Stage13Models
import com.domenota.medialoader.data.tasks.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Isolated fixtures, existing model integrity checks and bounded system observations.
 * Never scan personal media, enqueue production tasks, unlock private access or start playback. */
internal object CurrentSubsystemProbes {
    private fun probe(code:String,component:DiagnosticComponent,timeout:Long=10_000,scope:DiagnosticScope=DiagnosticScope.LOCAL,
        action:suspend ()->DiagnosticOutcome):DiagnosticProbe=object:DiagnosticProbe {
        override val spec=DiagnosticCheckSpec(code,component,DiagnosticImpact.OPTIONAL,scope=scope,timeoutMillis=timeout)
        override suspend fun check()=withContext(Dispatchers.IO){action()}
    }
    private fun verified(ok:Boolean,description:String)=DiagnosticOutcome(
        if(ok)DiagnosticState.OK else DiagnosticState.ERROR,DiagnosticEvidence.VERIFIED,
        if(ok)description else "Контрольная проверка не дала ожидаемый результат.",
        if(ok)"SYNTHETIC_PROBE_OK" else "SYNTHETIC_PROBE_FAILED",
        if(ok)null else "Сохраните отчёт и проверьте соответствующую подсистему.")
    private fun model(code:String,installed:()->Boolean,verify:suspend ()->Boolean)=
        probe(code,DiagnosticComponent.AI_MODELS,120_000){
            if(!installed())DiagnosticOutcome.unchecked("Модель не установлена или имеет неполный размер.")
            else verified(verify(),"Контрольная сумма модели совпадает. Запуск вычислений не проверялся.")
        }
    fun probes(context:Context):List<DiagnosticProbe>{
        val app=context.applicationContext
        val giga=GigaAmModelStore(app);val stage=Stage13Models(app)
        val sam=MobileSamModelStore(app);val people=PersonDetectorModelStore(app)
        val glare=SpecularSrNetModelStore(app);val reflection=ReflectionDExModelStore(app)
        return listOf(
            probe("gallery.bitmap",DiagnosticComponent.GALLERY){
                val original=Bitmap.createBitmap(96,48,Bitmap.Config.ARGB_8888)
                try{
                    original.eraseColor(Color.BLUE)
                    val bytes=ByteArrayOutputStream().use{out->check(original.compress(Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}
                    val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                    try{
                        verified(decoded!=null&&decoded.width==96&&decoded.height==48&&
                            decoded.getPixel(0,0)==Color.BLUE&&PhotoFilterThumbnail.dimensions(96,48,32)==(32 to 16),
                            "Контрольное изображение декодировано; пропорции миниатюры сохранены. Скорость реального альбома не проверялась.")
                    }finally{decoded?.recycle()}
                }finally{original.recycle()}
            },
            probe("editor.filter",DiagnosticComponent.PHOTO_EDITOR){
                val original=Bitmap.createBitmap(64,32,Bitmap.Config.ARGB_8888)
                try{
                    original.eraseColor(Color.RED)
                    val rendered=PhotoFilterThumbnail.render(original,PhotoEffect.NONE,32)
                    try{verified(rendered.width==32&&rendered.height==16&&rendered.getPixel(0,0)==Color.RED,
                        "Редактор обработал контрольное изображение без изменения пропорций и цвета. Экспорт видео не проверялся.")}
                    finally{if(rendered!==original)rendered.recycle()}
                }finally{original.recycle()}
            },
            probe("music.lyrics",DiagnosticComponent.MUSIC){
                val rows=listOf(LyricTimingRow("А",100,500,LyricTimingStatus.DRAFT),
                    LyricTimingRow("Б"),LyricTimingRow("А",900,1300,LyricTimingStatus.DRAFT))
                verified(LyricTiming.valid(rows,1500)&&LyricTiming.active(rows,300,true)==0&&
                    LyricTiming.active(rows,600,true)==-1&&LyricTiming.active(rows,1000,true)==2&&
                    LyricTiming.missingIndices(rows)==listOf(1)&&LyricTiming.repairPosition(rows,1)==500L,
                    "Контрольные интервалы, пропуски и повторяющиеся строки обработаны. Акустическая точность и звук не проверялись.")
            },
            probe("video.decoder",DiagnosticComponent.VIDEO){
                val hasAvc=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any{!it.isEncoder&&
                    it.supportedTypes.any{type->type.equals("video/avc",true)}}
                if(hasAvc)DiagnosticOutcome(DiagnosticState.UNAVAILABLE,DiagnosticEvidence.OBSERVED,
                    "Система объявляет декодер H.264. Реальное воспроизведение в этой проверке не запускалось.","VIDEO_DECODER_DECLARED")
                else verified(false,"")
            },
            probe("music.codec",DiagnosticComponent.MUSIC,15_000,DiagnosticScope.FULL){
                verified(CodecDiagnosticProbe.decode(app,"audio/"),"AAC: контрольный звук декодирован в буферы. Вывод на динамик не проверялся.")
            },
            probe("video.codec",DiagnosticComponent.VIDEO,15_000,DiagnosticScope.FULL){
                verified(CodecDiagnosticProbe.decode(app,"video/"),"H.264: контрольные видеокадры декодированы. Отображение на экране не проверялось.")
            },
            model("ai.gigaam",giga::installed,giga::verifyInstalled),
            model("ai.stage13",stage::installed,stage::verifyInstalled),
            model("ai.sam",sam::installed,sam::verifyInstalled),
            model("ai.people",people::installed,people::verifyInstalled),
            model("ai.glare",glare::installed,glare::verifyInstalled),
            model("ai.reflection",reflection::installed,reflection::verifyInstalled),
            probe("ocr.synthetic",DiagnosticComponent.OCR,30_000){
                val root=File(app.filesDir,"local-text-ocr-v1/tessdata")
                if(!listOf("rus","eng").all{File(root,"$it.traineddata").isFile})
                    DiagnosticOutcome.unchecked("Локальный OCR ещё не подготовлен. Диагностика не устанавливает модели.")
                else{
                    val image=Bitmap.createBitmap(720,160,Bitmap.Config.ARGB_8888)
                    try{
                        image.eraseColor(Color.WHITE)
                        Canvas(image).drawText("ПРОВЕРКА 123",30f,105f,Paint(Paint.ANTI_ALIAS_FLAG).apply{
                            color=Color.BLACK;textSize=62f;typeface=Typeface.DEFAULT_BOLD
                        })
                        val read=LocalTextOcr.readIndexPage(app,image).text.uppercase(java.util.Locale.ROOT)
                        verified("ПРОВЕРКА" in read&&"123" in read,"OCR распознал контрольную надпись. Индекс личных фотографий не читался.")
                    }finally{image.recycle()}
                }
            },
            probe("duplicates.visual",DiagnosticComponent.DUPLICATES){
                val a=VisualFingerprint("a","probe:a",MediaType.PHOTO,100,null,"same",64,64,null,listOf(0L),true)
                val b=a.copy(id="b",uri="probe:b")
                val c=a.copy(id="c",uri="probe:c",sha="different",frames=listOf(-1L))
                val groups=VisualDuplicatePolicy.groups(listOf(a,b,c))
                verified(groups.size==1&&groups.single().reason==VisualMatch.EXACT&&
                    VisualDuplicatePolicy.selectExact(groups).size==1,"Проверена группировка точных копий и исключение несовпадающего образца.")
            },
            probe("duplicates.audio",DiagnosticComponent.DUPLICATES){
                val a=DuplicateTrack("a","Проба","Исполнитель","a.mp3","probe:a",100,null,"same","same",1000,null,null)
                val b=a.copy(id="b",uri="probe:b",filename="b.mp3")
                val groups=MusicDuplicatePolicy.groups(listOf(a,b))
                verified(groups.any{it.kind==DuplicateKind.EXACT&&it.tracks.size==2},
                    "Политика сравнения обнаружила контрольную точную копию. Анализ реального аудиосигнала не запускался.")
            },
            probe("catalog.index",DiagnosticComponent.CATALOG){
                fun row(id:String,time:Long)=LibraryMediaRef(id,setOf(id),
                    DownloadEntity(id,"probe",id,MediaType.PHOTO,DownloadState.COMPLETED,"probe:$id",100,time),id)
                val index=IncrementalMediaIndex();val a=row("a",1);val b=row("b",2)
                val full=index.update(listOf(a),emptySet(),"probe")
                val delta=index.update(listOf(a,b),emptySet(),"probe")
                val reused=index.update(listOf(a,b),emptySet(),"probe")
                val protected=index.update(listOf(a,b),setOf("b"),"probe")
                verified(full.refs.map{it.key}==listOf("a")&&delta.refs.map{it.key}==listOf("b","a")&&
                    reused.work==IncrementalMediaIndex.Work.UNCHANGED&&protected.refs.map{it.key}==listOf("a"),
                    "Контрольный индекс обновился, переиспользовал неизменённые данные и исключил защищённую запись.")
            },
            probe("privacy.access",DiagnosticComponent.PRIVACY){
                val privateItem=MediaItem.Builder().setMediaId("probe").setUri("file:///private-media/probe.mp3").build()
                val publicItem=MediaItem.Builder().setMediaId("ordinary").setUri("file:///probe.mp3").build()
                verified(PrivatePlaybackPolicy.blocked(privateItem,false,emptySet())&&
                    !PrivatePlaybackPolicy.blocked(publicItem,false,emptySet())&&
                    PrivatePlaybackPolicy.blocked(publicItem,true,setOf("ordinary")),
                    "Контрольная политика запрещает приватный трек без доступа и скрытую публичную запись. Реальные файлы не открывались.")
            },
            probe("tasks.registry",DiagnosticComponent.TASKS){
                val registry=TaskRegistry()
                val row=TaskSnapshot(taskId(TaskOwner.EXPORT,"probe"),TaskKind.EXPORT,TaskStatus.RUNNING,percent=20)
                registry.publish(TaskOwner.EXPORT,listOf(row))
                val running=registry.liveTasks.value.any{it.id==row.id&&it.active}
                registry.publish(TaskOwner.EXPORT,listOf(row.copy(status=TaskStatus.COMPLETE,percent=100)))
                verified(running&&registry.tasks.value.any{it.id==row.id&&it.status==TaskStatus.COMPLETE},
                    "Изолированный диспетчер зарегистрировал и завершил контрольную задачу; реальные задания не изменялись.")
            },
            probe("performance.frames",DiagnosticComponent.PERFORMANCE){
                val frames=PerformanceLog.recentFrames()
                if(frames==null)DiagnosticOutcome.unchecked("Нет свежего десятисекундного окна наблюдения за кадрами.")
                else if(frames.worstMs>=250||frames.slowFrames>=10)DiagnosticOutcome(DiagnosticState.WARNING,DiagnosticEvidence.OBSERVED,
                    "В свежем окне: паузы от 50 мс: ${frames.slowFrames}, максимальная: ${frames.worstMs} мс.",
                    "FRAME_GAPS_OBSERVED","Повторите действия в проблемном разделе и сохраните технический журнал.")
                else DiagnosticOutcome(DiagnosticState.OK,DiagnosticEvidence.VERIFIED,
                    "В свежем окне не обнаружено значительного количества длинных пауз. Это не тест всей галереи.","FRAME_WINDOW_OK")
            },
            probe("performance.memory",DiagnosticComponent.PERFORMANCE){
                val manager=app.getSystemService(ActivityManager::class.java)
                if(manager==null)DiagnosticOutcome.unavailable("Сведения о памяти недоступны.","MEMORY_UNAVAILABLE")
                else{
                    val info=ActivityManager.MemoryInfo();manager.getMemoryInfo(info)
                    if(info.lowMemory||info.availMem<info.threshold)
                        DiagnosticOutcome(DiagnosticState.WARNING,DiagnosticEvidence.OBSERVED,"Система сообщает о нехватке доступной памяти.",
                            "MEMORY_PRESSURE","Завершите тяжёлые задачи и повторите проверку.")
                    else DiagnosticOutcome(DiagnosticState.OK,DiagnosticEvidence.VERIFIED,
                        "Система не сообщает о нехватке памяти на момент проверки. Плавность интерфейса этим не подтверждается.","MEMORY_AVAILABLE")
                }
            }
        )
    }
}
