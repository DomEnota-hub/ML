package com.domenota.medialoader.data.playback

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.ui.components.readWaveformSourceVersion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal enum class LyricsPresence { NONE, PLAIN, TIMED }

/** Version-bound local/imported and downloaded lyrics, no writes to media or sidecars. */
internal class LocalTrackLyrics(private val context:Context) {
    private val root=directory(context)
    private fun key(uri:Uri):String? {
        if(uri.scheme !in setOf("file","content")) return null
        val v=readWaveformSourceVersion(context,uri)
        if(!v.proven) return null
        return hash(listOf(uri.toString(),v.size.toString(),v.modified.toString()).joinToString("|"))
    }
    private fun file(key:String)=File(root,key+".json")
    private fun source(access:AudioBookmarkAdmission):Uri=Uri.parse(requireNotNull(access.ref.item.savedUri))
    private fun admitted(access:AudioBookmarkAdmission,allowed:()->Boolean):Boolean =
        allowed() && runCatching { access.requireCurrent(context) }.isSuccess
    private fun aliases(access:AudioBookmarkAdmission):Set<String> {
        val ref=access.ref
        return (ref.aliases + ref.key + ref.item.id + listOfNotNull(ref.appDownloadId) +
            PublicMediaIdentity.uriKeys(source(access).toString())).mapTo(linkedSetOf(),::hash)
    }
    private fun load(key:String,access:AudioBookmarkAdmission,o:JSONObject?=readRecord(file(key))):TrackLyrics?=runCatching {
        if(o==null || o.optBoolean("alignmentOnly",false))return@runCatching null
        if(o.getInt("schema")!=2 || o.getString("key")!=key || recordAliases(o).none(aliases(access)::contains)) return@runCatching null
        val rows=o.getJSONArray("timed")
        if(rows.length()>LyricsParser.MAX_LINES) return@runCatching null
        val timed=(0 until rows.length()).map{ i->rows.getJSONArray(i).let{LyricLine(it.getLong(0),it.getString(1))}}
        if(timed.sumOf{it.text.length.toLong()}>LyricsParser.MAX_TEXT) return@runCatching null
        val origin=when(o.optString("origin","IMPORTED")){
            "IMPORTED"->LyricsOrigin.IMPORTED
            "LRCLIB"->LyricsOrigin.LRCLIB
            else->return@runCatching null
        }
        TrackLyrics(o.getString("plain"),timed,origin)
    }.getOrNull()
    private fun readable(uri:Uri):Boolean=runCatching {
        context.contentResolver.openInputStream(uri)?.use{it.read()>=0}==true
    }.getOrDefault(false)
    private fun sidecar(access:AudioBookmarkAdmission,uri:Uri):TrackLyrics?=runCatching {
        val audio=if(uri.scheme=="file") File(requireNotNull(uri.path)).canonicalFile else {
            val physical=access.ref.aliases.filter{it.startsWith("file-stat:")}.toSet()
            if(physical.isEmpty()) return@runCatching null
            access.ref.aliases.filter{it.startsWith("file:")}.map{File(it.removePrefix("file:")).canonicalFile}
                .filter{it.isFile && PublicMediaIdentity.pathKeys(it.path).any(physical::contains)}
                .distinct().singleOrNull() ?: return@runCatching null
        }
        val sibling=File(audio.parentFile,audio.nameWithoutExtension+".lrc")
        if(!sibling.isFile || sibling.canonicalFile!=sibling.absoluteFile || sibling.length()>LyricsParser.MAX_BYTES) null
        else sibling.inputStream().use(LyricsParser::read)?.let{LyricsParser.parse(it,LyricsOrigin.SIDECAR)}
    }.getOrNull()
    fun read(access:AudioBookmarkAdmission,allowed:()->Boolean):TrackLyrics? = readInternal(access,false,allowed)
    /** Visible rows only: no network or inference; bounded IO and version-bound playback status. */
    suspend fun presence(access:AudioBookmarkAdmission,accessEpoch:Long,scanEpoch:Int,allowed:()->Boolean):LyricsPresence? =
        withContext(Dispatchers.IO) {
            presenceSlots.withPermit {
                if(!admitted(access,allowed))return@withPermit null
                val uri=source(access)
                val version=key(uri) ?: return@withPermit null
                val address=PresenceKey(version,access.privacyEpoch,accessEpoch,scanEpoch)
                val revision=presenceRevision.value
                val cached=synchronized(presenceLock){presenceCache[address]}
                if(cached!=null) return@withPermit cached.takeIf{
                    admitted(access,allowed)&&revision==presenceRevision.value&&key(uri)==version&&readable(uri)
                }
                val lyrics=read(access,allowed)
                if(!admitted(access,allowed)||key(uri)!=version||!readable(uri))return@withPermit null
                val value=if(lyrics==null)LyricsPresence.NONE else {
                    val manual=readManualTiming(access,lyrics,allowed)
                    val aligned=if(lyrics.timed.isEmpty())synchronized(DuplicatePrivacyGuard.lock){
                        if(admitted(access,allowed))readAlignment(version,access,lyrics) else null
                    } else null
                    val effective=LyricTiming.playback(lyrics,manual,aligned,86400000,true)
                    if(effective.hasTiming)LyricsPresence.TIMED else LyricsPresence.PLAIN
                }
                synchronized(presenceLock) {
                    if(revision==presenceRevision.value)presenceCache[address]=value
                }
                value.takeIf{revision==presenceRevision.value&&admitted(access,allowed)}
            }
        }
    /** Read saved AI overlay independently from the original text. */
    internal fun readWithExperimentalAlignment(access:AudioBookmarkAdmission,allowed:()->Boolean):TrackLyrics? =
        readInternal(access,true,allowed)
    private fun readInternal(access:AudioBookmarkAdmission,experimental:Boolean,allowed:()->Boolean, corrections:Boolean=true):TrackLyrics? {
        if(!admitted(access,allowed)) return null
        val uri=source(access)
        val version=key(uri) ?: return null
        if(!readable(uri)) return null
        val record=synchronized(DuplicatePrivacyGuard.lock) {
            if(admitted(access,allowed)){
                val json=readRecord(file(version))
                Triple(load(version,access,json),json?.optBoolean("preferred",false)==true,json)
            }else null
        }
        if(!admitted(access,allowed)) return null
        val cached=record?.first
        val preferred=cached?.takeIf{it.origin==LyricsOrigin.IMPORTED || record?.second==true}
        val imported=preferred
        val embedded=if(imported==null) runCatching {
            context.contentResolver.openInputStream(uri)?.use(EmbeddedLyrics::read)
        }.getOrNull() else null
        val sibling=if(imported==null && embedded?.timed?.isNotEmpty()!=true) sidecar(access,uri) else null
        val result=imported ?: embedded?.takeIf{it.timed.isNotEmpty()} ?: sibling ?: embedded ?: cached
        return result?.let { original->
            val base=if(corrections) synchronized(DuplicatePrivacyGuard.lock){
                if(!admitted(access,allowed))null else corrected(version,access,original,record?.third) ?: original
            } else original
            if(base==null || !experimental || base.timed.isNotEmpty())base else synchronized(DuplicatePrivacyGuard.lock){
                if(!admitted(access,allowed))null else readAlignment(version,access,base) ?: base
            }
        }?.takeIf{admitted(access,allowed) && key(uri)==version && readable(uri)}
    }
    fun readOriginal(access:AudioBookmarkAdmission,allowed:()->Boolean):TrackLyrics? =
        readInternal(access,false,allowed,corrections=false)

    private fun fingerprint(base:TrackLyrics):String = hash(JSONArray().put(base.origin.name).put(base.plain)
        .put(JSONArray().apply{base.timed.forEach{put(JSONArray().put(it.atMs).put(it.text))}}).toString())
    private fun correctionRows(version:String,access:AudioBookmarkAdmission,base:TrackLyrics,o:JSONObject?=readRecord(file(version))):Map<Int,String>?=runCatching {
        if(o==null || !o.has("corrections"))return@runCatching null
        if(o.getInt("schema")!=2 || o.getString("key")!=version || recordAliases(o).none(aliases(access)::contains))return@runCatching null
        val patch=o.getJSONObject("corrections")
        if(patch.getString("base")!=fingerprint(base))return@runCatching null
        val rows=patch.getJSONArray("rows");require(rows.length()<=LyricsParser.MAX_LINES)
        val map=linkedMapOf<Int,String>()
        for(i in 0 until rows.length()){val row=rows.getJSONArray(i);require(map.put(row.getInt(0),row.getString(1))==null)}
        map.takeIf{LyricsTextEdits.apply(base,it)!=null}
    }.getOrNull()
    private fun corrected(version:String,access:AudioBookmarkAdmission,base:TrackLyrics,record:JSONObject?):TrackLyrics? =
        correctionRows(version,access,base,record)?.let{LyricsTextEdits.apply(base,it)}

    /** Atomic compare-and-save. Null edits explicitly restore the original; no source file writes. */
    fun editText(access:AudioBookmarkAdmission,version:String,expected:TrackLyrics,edits:Map<Int,String>?,allowed:()->Boolean):TrackLyrics? {
        if(!admitted(access,allowed)||versionKey(access,allowed)!=version)return null
        val result=synchronized(DuplicatePrivacyGuard.lock){
            if(!admitted(access,allowed)||versionKey(access,allowed)!=version)return@synchronized null
            val original=readOriginal(access,allowed)?:return@synchronized null
            val existing=correctionRows(version,access,original).orEmpty()
            val current=LyricsTextEdits.apply(original,existing)?:return@synchronized null
            if(current!=expected)return@synchronized null
            val originalRows=LyricsTextEdits.rows(original)
            val next=if(edits==null)emptyMap() else (existing+edits).filter{(index,text)->originalRows.getOrNull(index)!=text}
            val corrected=LyricsTextEdits.apply(original,next)?:return@synchronized null
            val o=readRecord(file(version))?.takeIf{runCatching{it.getInt("schema")==2 && it.getString("key")==version && recordAliases(it).any(aliases(access)::contains)}.getOrDefault(false)}
                ?:JSONObject().put("schema",2).put("key",version).put("origin","LRCLIB").put("preferred",false)
                    .put("plain","").put("timed",JSONArray()).put("alignmentOnly",true)
            if(next.isEmpty())o.remove("corrections") else o.put("corrections",JSONObject().put("base",fingerprint(original))
                .put("rows",JSONArray().apply{next.forEach{(i,text)->put(JSONArray().put(i).put(text))}}))
            // Old AI timing cannot silently attach to edited words, even on restore.
            if(edits!=null && current!=corrected && o.has("manualTiming"))return@synchronized null
            if(edits==null)o.remove("manualTiming")
            if(current!=corrected)o.remove("aiIntervals")
            if(current!=corrected)o.remove("alignment")
            val keys=aliases(access);if(keys.size !in 1..256)return@synchronized null
            o.put("aliases",JSONArray(keys.sorted()))
            val bytes=o.toString().toByteArray(Charsets.UTF_8)
            if(bytes.size>2*LyricsParser.MAX_BYTES)return@synchronized null
            check(root.isDirectory||root.mkdirs());val atomic=AtomicFile(file(version));val out=atomic.startWrite()
            try{out.write(bytes);check(admitted(access,allowed)&&key(source(access))==version);atomic.finishWrite(out)}
            catch(t:Throwable){atomic.failWrite(out);throw t}
            corrected
        }
        if(result!=null)invalidatePresence(version)
        return result?.takeIf{admitted(access,allowed)&&versionKey(access,allowed)==version&&readable(source(access))}
    }
    private fun manualRows(version:String,access:AudioBookmarkAdmission,base:TrackLyrics,o:JSONObject?=readRecord(file(version))):List<LyricTimingRow>? {
        if(o==null || !o.has("manualTiming"))return null
        require(o.getInt("schema")==2 && o.getString("key")==version && recordAliases(o).any(aliases(access)::contains))
        val patch=o.getJSONObject("manualTiming")
        require(patch.getString("base")==fingerprint(base))
        val rows=patch.getJSONArray("rows");require(rows.length() in 1..LyricsParser.MAX_LINES)
        val result=(0 until rows.length()).map{i->rows.getJSONArray(i).let{r->
            LyricTimingRow(r.getString(0),if(r.isNull(1))null else r.getLong(1),if(r.isNull(2))null else r.getLong(2),
                LyricTimingStatus.valueOf(r.getString(3))) }}
        require(LyricTiming.valid(result,patch.getLong("duration")) && LyricTiming.sameWords(base,result))
        return result
    }
    fun readManualTiming(access:AudioBookmarkAdmission,base:TrackLyrics,allowed:()->Boolean):List<LyricTimingRow>? {
        val version=versionKey(access,allowed)?:return null
        val result=synchronized(DuplicatePrivacyGuard.lock){
            if(!admitted(access,allowed)||read(access,allowed)!=base)null
            else runCatching{manualRows(version,access,base)}.getOrNull()
        }
        return result?.takeIf{admitted(access,allowed)&&versionKey(access,allowed)==version&&readable(source(access))}
    }
    /** Manual timing is a separate atomic overlay. The original, corrections and AI records are never replaced. */
    fun saveManualTiming(access:AudioBookmarkAdmission,version:String,base:TrackLyrics,expected:List<LyricTimingRow>?,
        rows:List<LyricTimingRow>?,duration:Long,allowed:()->Boolean):Boolean {
        if(rows!=null && (!LyricTiming.valid(rows,duration)||!LyricTiming.sameWords(base,rows)))return false
        if(!admitted(access,allowed)||versionKey(access,allowed)!=version)return false
        val saved=synchronized(DuplicatePrivacyGuard.lock){
            if(!admitted(access,allowed)||versionKey(access,allowed)!=version||read(access,allowed)!=base)return@synchronized false
            val existing=readRecord(file(version))
            if(existing==null && (file(version).exists()||File(file(version).path+".bak").exists()))return@synchronized false
            val current=runCatching{manualRows(version,access,base,existing)}.getOrElse{return@synchronized false}
            if(current!=expected)return@synchronized false
            if(existing!=null && !runCatching{existing.getInt("schema")==2 && existing.getString("key")==version &&
                recordAliases(existing).any(aliases(access)::contains)}.getOrDefault(false))return@synchronized false
            val o=existing?:JSONObject().put("schema",2).put("key",version).put("origin","LRCLIB").put("preferred",false)
                .put("plain","").put("timed",JSONArray()).put("alignmentOnly",true)
            if(rows==null)o.remove("manualTiming") else o.put("manualTiming",JSONObject().put("base",fingerprint(base))
                .put("duration",duration).put("rows",JSONArray().apply{rows.forEach{r->put(JSONArray().put(r.text)
                    .put(r.startMs?:JSONObject.NULL).put(r.endMs?:JSONObject.NULL)
                    .put(if(r.status==LyricTimingStatus.AI)LyricTimingStatus.MANUAL.name else r.status.name))}}))
            val keys=aliases(access);if(keys.size !in 1..256)return@synchronized false
            o.put("aliases",JSONArray(keys.sorted()))
            val bytes=o.toString().toByteArray(Charsets.UTF_8);if(bytes.size>2*LyricsParser.MAX_BYTES)return@synchronized false
            check(root.isDirectory||root.mkdirs());val atomic=AtomicFile(file(version));val out=atomic.startWrite()
            try{out.write(bytes);check(admitted(access,allowed)&&key(source(access))==version);atomic.finishWrite(out)}
            catch(t:Throwable){atomic.failWrite(out);throw t}
            true
        }
        if(saved)invalidatePresence(version)
        return saved&&admitted(access,allowed)&&versionKey(access,allowed)==version
    }
    fun importDocument(access:AudioBookmarkAdmission,document:Uri,allowed:()->Boolean):TrackLyrics? {
        if(!admitted(access,allowed) || document.scheme!="content") return null
        val uri=source(access)
        val version=key(uri) ?: return null
        if(!readable(uri)) return null
        val lyrics=runCatching{context.contentResolver.openInputStream(document)?.use(LyricsParser::read)}
            .getOrNull()?.let{LyricsParser.parse(it,LyricsOrigin.IMPORTED)} ?: return null
        return persist(access,version,lyrics,allowed,preferred=true)
    }
    fun versionKey(access:AudioBookmarkAdmission,allowed:()->Boolean):String? {
        if(!admitted(access,allowed))return null
        return key(source(access))?.takeIf{admitted(access,allowed)}
    }
    private fun readAiRows(version:String,access:AudioBookmarkAdmission,base:TrackLyrics):List<LyricTimingRow>?=runCatching {
        val o=readRecord(file(version))?:return@runCatching null
        require(o.getInt("schema")==2&&o.getString("key")==version&&recordAliases(o).any(aliases(access)::contains))
        val patch=o.getJSONObject("aiIntervals")
        require(patch.getString("base")==fingerprint(base)&&patch.getString("model")==com.domenota.medialoader.data.editor.GigaAmModelStore.SHA256)
        require(patch.getString("revision")==com.domenota.medialoader.data.playback.alignment.Stage13Models.REVISION)
        val data=patch.getJSONArray("rows");require(data.length() in 1..500)
        val rows=(0 until data.length()).map{i->data.getJSONArray(i).let{r->
            LyricTimingRow(r.getString(0),if(r.isNull(1))null else r.getLong(1),if(r.isNull(2))null else r.getLong(2),
                LyricTimingStatus.valueOf(r.getString(3))) }}
        rows.takeIf{it.map{r->r.text}==LyricTiming.seed(base).map{r->r.text}&&LyricTiming.valid(it,86400000)&&
            it.all{r->r.status in setOf(LyricTimingStatus.UNSET,LyricTimingStatus.AI,LyricTimingStatus.DRAFT)}}
    }.getOrNull()
    fun saveAiIntervals(access:AudioBookmarkAdmission,version:String,base:TrackLyrics,rows:List<LyricTimingRow>,allowed:()->Boolean):Boolean {
        if(base.timed.isNotEmpty()||rows.size>500||rows.map{it.text}!=LyricTiming.seed(base).map{it.text}||
            !LyricTiming.valid(rows,86400000)||rows.none{it.startMs!=null}||
            rows.any{it.status !in setOf(LyricTimingStatus.UNSET,LyricTimingStatus.AI,LyricTimingStatus.DRAFT)})return false
        if(!admitted(access,allowed)||versionKey(access,allowed)!=version)return false
        val saved=synchronized(DuplicatePrivacyGuard.lock){
            if(!admitted(access,allowed)||versionKey(access,allowed)!=version||read(access,allowed)!=base)return@synchronized false
            val previous=readRecord(file(version))
            if(previous==null && (file(version).exists()||File(file(version).path+".bak").exists()))return@synchronized false
            if(previous!=null && !runCatching{previous.getInt("schema")==2&&previous.getString("key")==version&&
                recordAliases(previous).any(aliases(access)::contains)}.getOrDefault(false))return@synchronized false
            val o=previous?:JSONObject().put("schema",2).put("key",version).put("origin","LRCLIB").put("preferred",false)
                .put("plain","").put("timed",JSONArray()).put("alignmentOnly",true)
            val keys=aliases(access);if(keys.size !in 1..256)return@synchronized false
            o.put("aliases",JSONArray(keys.sorted())).put("aiIntervals",JSONObject().put("base",fingerprint(base))
                .put("model",com.domenota.medialoader.data.editor.GigaAmModelStore.SHA256).put("revision",com.domenota.medialoader.data.playback.alignment.Stage13Models.REVISION)
                .put("rows",JSONArray().apply{rows.forEach{r->put(JSONArray().put(r.text).put(r.startMs?:JSONObject.NULL)
                    .put(r.endMs?:JSONObject.NULL).put(r.status.name))}}))
            val bytes=o.toString().toByteArray(Charsets.UTF_8);if(bytes.size>2*LyricsParser.MAX_BYTES)return@synchronized false
            check(root.isDirectory||root.mkdirs());val atomic=AtomicFile(file(version));val out=atomic.startWrite()
            try{out.write(bytes);check(admitted(access,allowed)&&key(source(access))==version);atomic.finishWrite(out)}
            catch(t:Throwable){atomic.failWrite(out);throw t}
            true
        }
        if(saved)invalidatePresence(version)
        return saved
    }
    private fun readAlignment(version:String,access:AudioBookmarkAdmission,base:TrackLyrics):TrackLyrics?=runCatching {
        readAiRows(version,access,base)?.let{return@runCatching LyricTiming.display(base,it)}
        val o=readRecord(file(version)) ?: return@runCatching null
        if(o.getInt("schema")!=2 || o.getString("key")!=version || recordAliases(o).none(aliases(access)::contains))return@runCatching null
        val alignment=o.getJSONObject("alignment")
        if(alignment.getString("text")!=hash(base.plain) ||
            alignment.getString("model")!=com.domenota.medialoader.data.editor.GigaAmModelStore.SHA256 ||
            alignment.getString("algorithm")!=com.domenota.medialoader.data.playback.alignment.CtcLyricsAligner.REVISION)return@runCatching null
        val rows=alignment.getJSONArray("timed");if(rows.length() !in 1..500)return@runCatching null
        val timed=(0 until rows.length()).map{rows.getJSONArray(it).let{r->LyricLine(r.getLong(0),r.getString(1))}}
        if(timed.map{it.text}!=base.plain.lines().filter{it.isNotBlank()} || timed.zipWithNext().any{(a,b)->a.atMs>=b.atMs})return@runCatching null
        base.copy(timed=timed)
    }.getOrNull()
    /** Compare-and-save against the currently selected original text. Existing LRC always wins. */
    fun saveAlignment(access:AudioBookmarkAdmission,version:String,base:TrackLyrics,timed:List<LyricLine>,allowed:()->Boolean):TrackLyrics? {
        if(base.timed.isNotEmpty() || timed.isEmpty() || timed.size>500 || timed.any{it.atMs<0} ||
            timed.map{it.text}!=base.plain.lines().filter{it.isNotBlank()} || timed.zipWithNext().any{(a,b)->a.atMs>=b.atMs})return null
        if(!admitted(access,allowed) || versionKey(access,allowed)!=version)return null
        return synchronized(DuplicatePrivacyGuard.lock) {
            if(!admitted(access,allowed) || versionKey(access,allowed)!=version)return@synchronized null
            val current=read(access,allowed) ?: return@synchronized null
            if(current.plain!=base.plain || current.origin!=base.origin)return@synchronized null
            if(current.timed.isNotEmpty())return@synchronized current
            val o=readRecord(file(version))?.takeIf{runCatching{it.getInt("schema")==2 && it.getString("key")==version && recordAliases(it).any(aliases(access)::contains)}.getOrDefault(false)} ?: JSONObject().put("schema",2).put("key",version)
                .put("origin","LRCLIB").put("preferred",false).put("plain","").put("timed",JSONArray())
                .put("alignmentOnly",true)
            o.put("aliases",JSONArray(aliases(access).sorted())).put("alignment",JSONObject()
                .put("text",hash(base.plain)).put("model",com.domenota.medialoader.data.editor.GigaAmModelStore.SHA256)
                .put("algorithm",com.domenota.medialoader.data.playback.alignment.CtcLyricsAligner.REVISION)
                .put("timed",JSONArray().apply{timed.forEach{put(JSONArray().put(it.atMs).put(it.text))}}))
            val bytes=o.toString().toByteArray(Charsets.UTF_8)
            if(bytes.size>2*LyricsParser.MAX_BYTES)return@synchronized null
            check(root.isDirectory||root.mkdirs());val atomic=AtomicFile(file(version));val out=atomic.startWrite()
            try{out.write(bytes);check(admitted(access,allowed)&&key(source(access))==version);atomic.finishWrite(out)}
            catch(t:Throwable){atomic.failWrite(out);throw t}
            current.copy(timed=timed).takeIf{admitted(access,allowed)&&key(source(access))==version}
        }
    }
    /** Extract only tag/recognition metadata from an admitted public source; never a filename or URI. */
    fun networkTarget(access:AudioBookmarkAdmission,manual:Pair<String,String>?=null,allowed:()->Boolean):NetworkLyricsTarget? =
        networkMetadata(access,manual,allowed)?.takeIf{it.signature.eligible}
    fun networkMetadata(access:AudioBookmarkAdmission,manual:Pair<String,String>?=null,allowed:()->Boolean):NetworkLyricsTarget? {
        if(!admitted(access,allowed)) return null
        val uri=source(access)
        val version=key(uri) ?: return null
        if(!readable(uri)) return null
        val row=access.ref.item
        val metadata=runCatching {
            val retriever=android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context,uri)
                LyricsTrackSignature(
                    row.recognizedTitle?.takeIf{it.isNotBlank()} ?: retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf{it.isNotBlank()} ?: row.sourceAudioTitle?.takeUnless{it.equals(row.originalName,true)||it.equals(row.originalName.substringBeforeLast('.'),true)}.orEmpty(),
                    row.recognizedArtist?.takeIf{it.isNotBlank()} ?: retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf{it.isNotBlank()&&it!="<unknown>"} ?: row.sourceAudioArtist.orEmpty(),
                    row.recognizedAlbum ?: retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
            } finally { retriever.release() }
        }.getOrNull() ?: return null
        val signature=manual?.let{metadata.copy(title=it.first.trim(),artist=it.second.trim(),album=null)} ?: metadata
        return NetworkLyricsTarget(version,signature).takeIf {
            networkCurrent(access,it,allowed)
        }
    }
    fun networkCurrent(access:AudioBookmarkAdmission,target:NetworkLyricsTarget,allowed:()->Boolean):Boolean {
        if(!admitted(access,allowed)) return false
        val uri=source(access)
        return key(uri)==target.version && readable(uri) && admitted(access,allowed)
    }
    fun saveNetwork(access:AudioBookmarkAdmission,target:NetworkLyricsTarget,lyrics:TrackLyrics,allowed:()->Boolean):TrackLyrics? {
        if(lyrics.origin!=LyricsOrigin.LRCLIB || !networkCurrent(access,target,allowed)) return null
        return persist(access,target.version,lyrics,allowed)
    }
    /** Explicit user selection may replace an imported/default version; background search cannot. */
    fun replaceNetwork(access:AudioBookmarkAdmission,target:NetworkLyricsTarget,lyrics:TrackLyrics,allowed:()->Boolean):TrackLyrics? {
        if(lyrics.origin!=LyricsOrigin.LRCLIB || !networkCurrent(access,target,allowed))return null
        return persist(access,target.version,lyrics,allowed,preferred=true)
    }
    /** Insert literal plain text only into a still-empty, exact public source. No LRC parsing. */
    fun savePlainText(access:AudioBookmarkAdmission,version:String,raw:String,allowed:()->Boolean):TrackLyrics? {
        if(raw.length>LyricsParser.MAX_TEXT || raw.isBlank() || '\u0000' in raw)return null
        val plain=raw.replace("\r\n","\n").replace('\r','\n')
        if(plain.lineSequence().take(LyricsParser.MAX_LINES+1).count()>LyricsParser.MAX_LINES)return null
        return persist(access,version,TrackLyrics(plain,emptyList(),LyricsOrigin.IMPORTED),allowed,preferred=true,requireAbsent=true)
    }
    private fun persist(access:AudioBookmarkAdmission,version:String,lyrics:TrackLyrics,allowed:()->Boolean,preferred:Boolean=false,requireAbsent:Boolean=false):TrackLyrics? {
        if(!admitted(access,allowed)) return null
        val uri=source(access)
        if(key(uri)!=version) return null
        val addressAliases=aliases(access)
        if(addressAliases.size !in 1..256) return null
        val o=JSONObject().put("schema",2).put("key",version).put("plain",lyrics.plain)
            .put("origin",lyrics.origin.name).put("preferred",preferred).put("aliases",JSONArray(addressAliases.sorted()))
            .put("timed",JSONArray().apply{lyrics.timed.forEach{put(JSONArray().put(it.atMs).put(it.text))}})
        val bytes=o.toString().toByteArray(Charsets.UTF_8)
        if(bytes.size>2*LyricsParser.MAX_BYTES) return null
        if(key(uri)!=version || !readable(uri)) return null
        val stored=synchronized(DuplicatePrivacyGuard.lock) {
            if(!admitted(access,allowed) || key(uri)!=version) return@synchronized false
            // Do not replace an embedded/sidecar/network/imported text or an unreadable prior record.
            if(requireAbsent && (file(version).exists() || File(file(version).path+".bak").exists() || readOriginal(access,allowed)!=null))return@synchronized false
            // Explicit version replacement requires restoring local edits first.
            if(readRecord(file(version))?.let{it.has("corrections")||it.has("manualTiming")}==true)return@synchronized false
            if(!preferred && lyrics.origin==LyricsOrigin.LRCLIB && (load(version,access)?.origin==LyricsOrigin.IMPORTED || readRecord(file(version))?.optBoolean("preferred",false)==true)) return@synchronized false
            runCatching {
                check(root.isDirectory || root.mkdirs())
                val f=AtomicFile(file(version))
                val out=f.startWrite()
                try {
                    out.write(bytes)
                    if(requireAbsent)check(readOriginal(access,allowed)==null)
                    check(admitted(access,allowed) && key(uri)==version)
                    f.finishWrite(out)
                } catch(t:Throwable){f.failWrite(out);throw t}
                true
            }.getOrDefault(false)
        }
        if(stored)invalidatePresence(version)
        return lyrics.takeIf { stored && admitted(access,allowed) && key(uri)==version && readable(uri) }
    }
    companion object {
        private data class PresenceKey(val version:String,val privacy:Long,val access:Long,val scan:Int)
        private val presenceLock=Any()
        private val presenceSlots=Semaphore(2)
        private val presenceCache=object:LinkedHashMap<PresenceKey,LyricsPresence>(128,.75f,true){
            override fun removeEldestEntry(eldest:MutableMap.MutableEntry<PresenceKey,LyricsPresence>?):Boolean=size>1024
        }
        private val presenceRevision=MutableStateFlow(0L)
        val presenceChanges=presenceRevision.asStateFlow()
        private fun invalidatePresence(version:String?=null)=synchronized(presenceLock){
            if(version==null)presenceCache.clear() else presenceCache.keys.removeAll{it.version==version}
            presenceRevision.value++
        }
        private fun directory(context:Context)=File(context.noBackupFilesDir,"track-lyrics-v1")
        private val aliasHashPattern = Regex("[0-9a-f]{64}")
        private val recordNamePattern = Regex("[0-9a-f]{64}\\.json")
        private fun hash(value:String):String {
            val bytes=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            return buildString(64) {
                val hex="0123456789abcdef"
                for (byte in bytes) {
                    val n=byte.toInt() and 255
                    append(hex[n ushr 4]); append(hex[n and 15])
                }
            }
        }
        private fun readRecord(f:File):JSONObject?=runCatching {
            if(!f.isFile || f.length() !in 1..2L*LyricsParser.MAX_BYTES) null
            else JSONObject(AtomicFile(f).readFully().toString(Charsets.UTF_8))
        }.getOrNull()
        private fun recordAliases(o:JSONObject):Set<String> {
            val a=o.getJSONArray("aliases")
            require(a.length() in 1..256)
            return (0 until a.length()).mapTo(linkedSetOf()){a.getString(it)}
                .also{ require(it.all { key->aliasHashPattern.matches(key) }) }
        }
        /** Called under the same privacy lock as public persistence. Old/corrupt
         * records cannot prove that they are unrelated, and are discarded. */
        fun clearForPrivacy(context:Context,id:String,identities:Set<String>) {
            invalidatePresence()
            val revoked=(identities+id).mapTo(hashSetOf(),::hash)
            val root=directory(context)
            val names=root.listFiles().orEmpty().map{it.name.removeSuffix(".bak").removeSuffix(".new")}.toSet()
            for(name in names) {
                if(!recordNamePattern.matches(name)) continue
                val target=File(root,name)
                val keep=runCatching {
                    val o=readRecord(target) ?: return@runCatching false
                    o.getInt("schema")==2 && identities.isNotEmpty() && recordAliases(o).none(revoked::contains)
                }.getOrDefault(false)
                if(!keep) {
                    AtomicFile(target).delete()
                    File(root,name+".bak").delete()
                    File(root,name+".new").delete()
                }
            }
        }
    }
}
