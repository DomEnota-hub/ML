package com.domenota.medialoader.data.playback

internal enum class LyricTimingStatus { UNSET, SOURCE, AI, DRAFT, MANUAL }

internal data class LyricTimingRow(val text:String,val startMs:Long?=null,val endMs:Long?=null,
    val status:LyricTimingStatus=LyricTimingStatus.UNSET) {
    val confirmed get()=(status==LyricTimingStatus.MANUAL || status==LyricTimingStatus.AI) &&
        startMs!=null && endMs!=null && endMs>startMs
}

/** The row index identifies an occurrence, even when the words repeat. */
internal object LyricTiming {
    fun hasInterval(row:LyricTimingRow):Boolean =
        row.startMs!=null && (row.status==LyricTimingStatus.SOURCE ||
            row.endMs!=null && row.endMs>row.startMs)
    fun missingIndices(rows:List<LyricTimingRow>):List<Int> =
        rows.indices.filter{!hasInterval(rows[it])}
    fun repairPosition(rows:List<LyricTimingRow>,index:Int):Long =
        rows.getOrNull(index)?.startMs ?: rows.take(index.coerceAtLeast(0))
            .lastOrNull{hasInterval(it)}?.let{it.endMs?:it.startMs} ?: 0L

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

    /** A playback-only selection: never persists or confirms experimental intervals. */
    data class Playback(val lyrics:TrackLyrics,val includeDrafts:Boolean,val experimental:Boolean) {
        val hasTiming get()=lyrics.timed.isNotEmpty() || lyrics.timingRows?.any{
            includeDrafts && it.status==LyricTimingStatus.DRAFT && it.startMs!=null && it.endMs!=null && it.endMs>it.startMs
        }==true
    }

    /**
     * The manual overlay is authoritative for confirmed intervals, source times, explicitly
     * cleared rows and incomplete manual edits. A complete but unconfirmed old draft may
     * be replaced in the preview by newer AI evidence. Neither record is changed.
     */
    fun playback(base:TrackLyrics,manual:List<LyricTimingRow>?,aligned:TrackLyrics?,duration:Long,
        experimental:Boolean,preview:Boolean=true):Playback {
        val ordinary=manual?.let{display(base,it)}?:base
        if(!experimental||!preview)return Playback(ordinary,false,false)
        val source=aligned?.takeIf{it.origin==base.origin&&base.timed.isEmpty()&&
            seed(it).map{r->r.text}==seed(base).map{r->r.text}}
        val ai=source?.timingRows?.takeIf{valid(it,duration)}
        val selected=when {
            manual==null && ai!=null -> display(base,ai)
            manual==null && source!=null && source.timingRows==null && source.timed.isNotEmpty() -> source
            manual!=null && ai!=null && valid(manual,duration) && manual.map{it.text}==ai.map{it.text} ->
                display(base,mergePreview(manual,ai,duration))
            else -> ordinary
        }
        val drafts=selected.timingRows?.any{it.status==LyricTimingStatus.DRAFT&&it.startMs!=null&&
            it.endMs!=null&&it.startMs>=0&&it.endMs>it.startMs&&it.endMs<=duration}==true
        return Playback(selected,drafts,drafts||selected!=ordinary)
    }

    private fun mergePreview(manual:List<LyricTimingRow>,ai:List<LyricTimingRow>,duration:Long):List<LyricTimingRow> {
        fun complete(r:LyricTimingRow)=r.startMs!=null&&r.endMs!=null&&r.endMs>r.startMs
        // Explicitly cleared or half-edited DRAFTs stay untouched; only complete unconfirmed
        // drafts and never-timed rows are eligible for a new preview interval.
        fun replaceable(r:LyricTimingRow)=r.status==LyricTimingStatus.UNSET||
            (r.status==LyricTimingStatus.DRAFT&&complete(r))
        val result=manual.map{if(replaceable(it))LyricTimingRow(it.text) else it}.toMutableList()
        for(i in manual.indices){
            if(!replaceable(manual[i]))continue
            val candidates=listOf(ai[i],manual[i])
            for(a in candidates){
                if(!complete(a)||a.status !in setOf(LyricTimingStatus.AI,LyricTimingStatus.DRAFT))continue
                val s=requireNotNull(a.startMs);val e=requireNotNull(a.endMs)
                if(s !in 0 until duration||e>duration)continue
                // Respect all fixed user intervals and already selected occurrences.
                if(result.take(i).any{r->r.endMs?.let{it>s}==true}||
                    result.drop(i+1).any{r->r.startMs?.let{it<e}==true})continue
                result[i]=a.copy(status=LyricTimingStatus.DRAFT)
                break
            }
        }
        // Do not lose the saved manual overlay if any structural validation fails.
        return result.takeIf{valid(it,duration)}?:manual
    }

    /** Rerunning inference must not reduce saved coverage or erase confirmed AI intervals.
     * Coverage alone cannot establish acoustic accuracy. The manual record is separate. */
    fun preserveAiCoverage(previous:List<LyricTimingRow>?,fresh:List<LyricTimingRow>,duration:Long):List<LyricTimingRow> {
        fun complete(r:LyricTimingRow)=r.startMs!=null&&r.endMs!=null&&r.endMs>r.startMs
        fun ordered(rows:List<LyricTimingRow>):Boolean {
            if(!valid(rows,duration))return false
            var end=0L
            for(r in rows)if(complete(r)){
                if(requireNotNull(r.startMs)<end)return false
                end=requireNotNull(r.endMs)
            }
            return true
        }
        if(previous==null||previous.map{it.text}!=fresh.map{it.text}||!ordered(previous)||
            previous.any{it.status !in setOf(LyricTimingStatus.UNSET,LyricTimingStatus.AI,LyricTimingStatus.DRAFT)})return fresh
        if(!ordered(fresh))return previous
        val oldCount=previous.count(::complete)
        val newCount=fresh.count(::complete)
        val preferOld=newCount<oldCount||previous.any{it.confirmed}
        val result=(if(preferOld)previous else fresh).toMutableList()
        val alternate=if(preferOld)fresh else previous
        for(i in result.indices){
            if(complete(result[i]))continue
            val row=alternate[i]
            if(!complete(row))continue
            val start=requireNotNull(row.startMs);val end=requireNotNull(row.endMs)
            if(result.take(i).any{complete(it)&&requireNotNull(it.endMs)>start}||
                result.drop(i+1).any{complete(it)&&requireNotNull(it.startMs)<end})continue
            result[i]=row
        }
        return result.takeIf{ordered(it)&&it.count(::complete)>=oldCount}?:previous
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
