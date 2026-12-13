package com.domenota.medialoader.data.playback.alignment

import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Private opt-in research bundle. Every extracted byte is pinned; no network or arbitrary ZIP paths. */
internal class Stage13Models(context:Context) {
    private val app=context.applicationContext
    private val root=File(app.filesDir,"ai-models/lyrics-stage13-v1")
    private val staging=File(app.filesDir,"ai-models/lyrics-stage13-v1.part")
    companion object {
        const val REVISION="stage13-local-ap-fp32-v1"
        private val lock=Mutex()
        private val pins=linkedMapOf(
            "tifa.onnx" to (158875742L to "00666407a9913ee35723768e2e46ff8e06583587c475dc81ac891edd9304e83a"),
            "uvr.onnx" to (29704738L to "9d78f8566fa8198065214ab628be1de966a500c57786695aa4b13e2b27a7727d"),
            "vocabulary.json" to (875L to "038862bfb215c3795573b0a6142e97fdcf90d0e657c16cd91754860083ca7e4c"),
            "ru_dict.txt" to (20528034L to "77a21511b2412be37d80ad4aaae36e3f2b556c4caf792686c0bcdb7eb4b517c5"),
            "g2p_encoder.onnx" to (2798594L to "eb49200ae5abdd5e6410bc15d09652fced72aa1e1da14a9e15a07afaf4e80abc"),
            "g2p_decoder.onnx" to (4174294L to "86c071d174035057882f10561078c06027aaf4fb2a4d9455c3e4aa3ccf7e3f5a"),
            "g2p_char.json" to (460L to "6fa911b35f53f7f5478f69b939d64e70ef6fc873d7d5f7b9b5ea5ff307465110"),
            "g2p_phonemes.json" to (571L to "0521714ae89f83cecd73dff2a37412910c5e5bd238298e0f7eae9ad95a27d175"),
            "tifa_mel.f32" to (328000L to "179cf1b0d7f2f0d1b04d63184140f2bcc9f0698b4bacf52883fd539fb9044915")
        )
    }
    private fun permitted(){check(ExperimentalLyricsAccess.allowed(app)){"Экспериментальный режим выключен"}}
    private fun hex(d:MessageDigest)=d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    fun installed()=pins.all{(name,p)->File(root,name).let{it.isFile&&it.length()==p.first}}
    private suspend fun valid():Boolean {
        if(!installed())return false
        for((name,p) in pins){
            val digest=MessageDigest.getInstance("SHA-256")
            File(root,name).inputStream().buffered().use{input->
                val b=ByteArray(65536)
                while(true){currentCoroutineContext().ensureActive();permitted();val n=input.read(b);if(n<0)break;digest.update(b,0,n)}
            }
            if(hex(digest)!=p.second)return false
        }
        return true
    }
    suspend fun <T> withVerified(block:suspend(File)->T):T=withContext(Dispatchers.IO){
        lock.withLock{permitted();check(valid()){"Импортируйте пакет UVR + TIFA в AI-моделях"};permitted();block(root)}
    }
    suspend fun verifyInstalled()=withContext(Dispatchers.IO){lock.withLock{permitted();valid()}}
    suspend fun install(uri:Uri,progress:(Int)->Unit)=withContext(Dispatchers.IO){
        lock.withLock{
            permitted();require(uri.scheme=="content")
            if(valid()){progress(100);return@withLock}
            check(root.parentFile!!.isDirectory||root.parentFile!!.mkdirs())
            check(StatFs(root.parentFile!!.path).availableBytes>=512L*1024*1024){"Нужно 512 МБ свободного места"}
            check(!staging.exists()||staging.deleteRecursively());check(staging.mkdirs())
            try{
                val seen=HashSet<String>();val total=pins.values.sumOf{it.first};var done=0L
                val stream=checkNotNull(app.contentResolver.openInputStream(uri)){"Не удалось открыть пакет"}
                ZipInputStream(stream.buffered()).use{zip->
                    while(true){
                        currentCoroutineContext().ensureActive();permitted()
                        val entry=zip.nextEntry?:break
                        val pin=pins[entry.name]?:error("Неизвестный файл пакета")
                        check(!entry.isDirectory&&seen.add(entry.name)){"Повторный файл пакета"}
                        val digest=MessageDigest.getInstance("SHA-256");var count=0L
                        FileOutputStream(File(staging,entry.name)).use{out->
                            val buf=ByteArray(65536)
                            while(true){
                                currentCoroutineContext().ensureActive();permitted()
                                val n=zip.read(buf);if(n<0)break
                                count+=n;check(count<=pin.first){"Превышен размер файла"}
                                digest.update(buf,0,n);out.write(buf,0,n);done+=n
                                progress((done*99/total).toInt())
                            }
                            out.fd.sync()
                        }
                        check(count==pin.first&&hex(digest)==pin.second){"SHA-256 файла не совпадает"}
                        zip.closeEntry()
                    }
                }
                check(seen==pins.keys){"Неполный пакет моделей"};permitted()
                currentCoroutineContext().ensureActive()
                check(!root.exists()||root.deleteRecursively());check(staging.renameTo(root))
                progress(100)
            }finally{staging.deleteRecursively()}
        }
    }
    suspend fun uninstall()=withContext(Dispatchers.IO){lock.withLock{permitted();check(!root.exists()||root.deleteRecursively());staging.deleteRecursively();Unit}}
}
