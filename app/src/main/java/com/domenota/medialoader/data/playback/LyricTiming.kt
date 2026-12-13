package com.domenota.medialoader.data.playback

internal enum class LyricTimingStatus { UNSET, SOURCE, AI, DRAFT, MANUAL }

internal data class LyricTimingRow(val text:String,val startMs:Long?=null,val endMs:Long?=null,
    val status:LyricTimingStatus=LyricTimingStatus.UNSET) {
    val confirmed get()=(status==LyricTimingStatus.MANUAL || status==LyricTimingStatus.AI) &&
        startMs!=null && endMs!=null && endMs>startMs
}

/** The row index identifies an occurrence, even when the words repeat. */
internal object LyricTiming {
    fun seed(base:TrackLyrics):List<LyricTimingRow> = base.timingRows ?: if(base.timed.isNotEmpty())
        base.timed.filter{it.text.isNotBlank()}.map{LyricTimingRow(it.text,it.atMs,it.endMs,status=LyricTimingStatus.SOURCE)}
        else base.plain.lines().filter{it.isNotBlank()}.map{LyricTimingRow(it)}

    fun valid(rows:List<LyricTimingRow>,duration:Long):Boolean {
        if(duration !in 1..86400000 || rows.isEmpty() || rows.size>LyricsParser.MAX_LINES ||
            rows.sumOf{it.text.length.toLong()+1}>LyricsParser.MAX_TEXT)return false
        var lastEnd=0L
        for(row in rows) {
            val s=row.startMs;val e=row.endMs
            if(row.text.isBlank() || row.text.any{it=='\n'||it=='\r'||it=='\u0000'} ||
                (s!=null && s !in 0 until duration) || (e!=null && e !in 1..duration) ||
                (s!=null && e!=null && s>=e))return false
            if((row.status==LyricTimingStatus.MANUAL || row.status==LyricTimingStatus.AI) && !row.confirmed)return false
            if(row.status==LyricTimingStatus.UNSET && (s!=null||e!=null))return false
            if(row.confirmed) {
                if(requireNotNull(s)<lastEnd)return false
                lastEnd=requireNotNull(e)
            }
        }
        return true
    }
    fun active(rows:List<LyricTimingRow>,position:Long,includeDrafts:Boolean=false):Int {
        val explicit=rows.indexOfFirst{it.confirmed && position>=requireNotNull(it.startMs) && position<requireNotNull(it.endMs)}
        if(explicit>=0)return explicit
        if(includeDrafts){
            val candidates=rows.indices.filter{i->rows[i].let{it.status==LyricTimingStatus.DRAFT&&it.startMs!=null&&it.endMs!=null&&position>=it.startMs&&position<it.endMs}}
            if(candidates.size==1)return candidates.single()
        }
        // Untouched imported onset-only LRC retains its old behavior. An explicit
        // interval ending before the playhead never gets extended across a gap.
        val latest=rows.indices.filter{rows[it].startMs?.let{s->s<=position}==true}
            .maxWithOrNull(compareBy<Int>{rows[it].startMs}.thenBy{it})?:return -1
        val row=rows[latest]
        return if(row.status==LyricTimingStatus.SOURCE && (row.endMs==null || position<row.endMs))latest else -1
    }

    fun shift(rows:List<LyricTimingRow>,indices:IntRange,delta:Long,duration:Long):List<LyricTimingRow>? {
        if(delta !in -86400000..86400000)return null
        val shifted=rows.mapIndexed{i,r->if(i !in indices || (r.startMs==null&&r.endMs==null))r else
            r.copy(startMs=r.startMs?.plus(delta),endMs=r.endMs?.plus(delta),
                status=if(r.confirmed)LyricTimingStatus.MANUAL else LyricTimingStatus.DRAFT)}
        return shifted.takeIf{valid(it,duration)}
    }
    fun display(base:TrackLyrics,rows:List<LyricTimingRow>):TrackLyrics =
        base.copy(plain=rows.joinToString("\n"){it.text},
            timed=rows.filter{it.confirmed || it.status==LyricTimingStatus.SOURCE&&it.startMs!=null}
                .map{LyricLine(requireNotNull(it.startMs),it.text,it.endMs)}.sortedBy{it.atMs},
            timingRows=rows)

    // Line layout can change, but never silently add/remove words from the source.
    fun sameWords(base:TrackLyrics,rows:List<LyricTimingRow>):Boolean {
        fun words(values:List<String>)=values.joinToString(" ").trim().replace(Regex("\\s+")," ")
        return words(seed(base).map{it.text})==words(rows.map{it.text})
    }

    /** Keep every user-edited/cleared row. Only fill untouched source/unset rows with exact occurrence matches. */
    fun merge(manual:List<LyricTimingRow>,ai:List<LyricTimingRow>,duration:Long):List<LyricTimingRow> {
        if(manual.map{it.text}!=ai.map{it.text})return manual
        var result=manual
        for(i in manual.indices) {
            val m=manual[i];val a=ai[i]
            if(m.status!=LyricTimingStatus.UNSET || a.startMs==null || a.endMs==null)continue
            if(result.take(i).any{it.confirmed && requireNotNull(it.endMs)>a.startMs} ||
                result.drop(i+1).any{it.confirmed && requireNotNull(it.startMs)<a.endMs})continue
            val candidate=result.mapIndexed{j,r->if(i==j)a.copy(status=LyricTimingStatus.DRAFT) else r}
            if(valid(candidate,duration))result=candidate
        }
        return result
    }
}
