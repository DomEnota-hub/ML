package com.domenota.medialoader.data.playback

/** Text-only edits. Never change line identity, timestamps or the original source. */
internal object LyricsTextEdits {
    fun rows(base:TrackLyrics):List<String> = if(base.timed.isEmpty())base.plain.lines() else base.timed.map{it.text}
    fun apply(base:TrackLyrics, replacements:Map<Int,String>):TrackLyrics? {
        if(replacements.isEmpty())return base
        val rows=rows(base)
        if(replacements.any{(index,text)->index !in rows.indices || text.isBlank() ||
            text.length>LyricsParser.MAX_TEXT || text.any{it=='\n'||it=='\r'||it=='\u0000'}})return null
        val edited=rows.mapIndexed{i,text->replacements[i]?:text}
        if(edited.sumOf{it.length.toLong()+1}>LyricsParser.MAX_TEXT)return null
        if(base.timed.isEmpty())return base.copy(plain=edited.joinToString("\n"))
        // Plain order can differ from sorted LRC order. Only update an unambiguous
        // occurrence mapping; the authoritative timed rows always retain their own edits.
        val plain=base.plain.lines().toMutableList()
        val positions=plain.indices.groupBy{plain[it]}
        val timedPositions=rows.indices.groupBy{rows[it]}
        for((text,indices) in timedPositions){
            val plainIndices=positions[text].orEmpty()
            if(plainIndices.size==indices.size){
                indices.zip(plainIndices).forEach{(from,to)->plain[to]=edited[from]}
            }else if(plainIndices.isNotEmpty() && indices.map{edited[it]}.distinct().size==1){
                plainIndices.forEach{plain[it]=edited[indices.first()]}
            }
        }
        val body=plain.joinToString("\n")
        if(body.length>LyricsParser.MAX_TEXT)return null
        return base.copy(plain=body,timed=base.timed.mapIndexed{i,line->line.copy(text=edited[i])})
    }
}
