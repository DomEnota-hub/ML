package com.domenota.medialoader.data.playback

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Explicit search suggestions only. Never change media tags or relax automatic matching. */
internal object LyricsSearchVariants {
    const val LIMIT = 20
    private val spaces = Regex("\\s+")
    private val collaborators = Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|with|и|x|х)\\s+|\\s*[,;&]\\s*|\\s+\\+\\s+")
    private val qualifier = Regex("(?i)\\s*(?:\\([^()]{0,100}(?:remix|version|edit|live|remaster|sped up|slowed|ремикс|версия)[^()]{0,100}\\)|\\[[^\\[\\]]{0,100}(?:remix|version|edit|live|remaster|sped up|slowed|ремикс|версия)[^\\[\\]]{0,100}\\]|\\s+[-–—]\\s+[^\\n]{0,100}(?:remix|version|edit|live|remaster|sped up|slowed|ремикс|версия)[^\\n]{0,100})$")
    private val russian = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя".toList()
    private val latin = listOf("a","b","v","g","d","e","yo","zh","z","i","y","k","l","m","n","o","p","r","s","t","u","f","kh","ts","ch","sh","shch","","y","","e","yu","ya")
    private val reverse = listOf("shch" to "щ","sch" to "щ","yo" to "ё","zh" to "ж","kh" to "х","ts" to "ц","ch" to "ч","sh" to "ш","yu" to "ю","ya" to "я","ye" to "е") +
        "abvgdezijklmnoprstufhcy".zip("абвгдезийклмнопрстуфхцы").map{(a,b)->a.toString() to b.toString()}
    private fun clean(value: String) = value.trim().replace(spaces," ")
    internal fun normalized(value: String): String = Normalizer.normalize(clean(value),Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    private fun words(value: String) = normalized(value).replace('ё','е').replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun people(value: String) = value.split(collaborators).map(::clean).filter{it.isNotBlank()}.distinctBy(::normalized).take(LIMIT)
    private fun transliterations(value: String): List<String> {
        val lower = value.lowercase(Locale.ROOT)
        val out=linkedSetOf<String>()
        if(normalized(value)=="лсп")out+="LSP"
        if(normalized(value)=="lsp")out+="ЛСП"
        if(lower.any{it in russian}) {
            out += buildString { for(c in lower) { val i=russian.indexOf(c);append(if(i>=0)latin[i] else c.toString()) } }
        } else if(lower.any{it in 'a'..'z'}) {
            // Approximate reverse transliteration, never a proof of artist identity.
            out += buildString {
                var i=0
                while(i<lower.length) {
                    val entry=reverse.firstOrNull{lower.startsWith(it.first,i)}
                    if(entry==null){append(lower[i]);i++} else {append(entry.second);i+=entry.first.length}
                }
            }
        }
        return out.filter{normalized(it)!=normalized(value) && it.isNotBlank()}
    }
    fun artistSuggestions(artist: String): List<String> {
        if(artist.length>512)return emptyList()
        val parts=people(artist)
        val result=linkedSetOf<String>()
        if(parts.size>1) {
            for(separator in listOf(" & ",", "," feat. ","; "))result+=parts.joinToString(separator)
            result+=parts
        }
        result+=transliterations(artist)
        parts.forEach{result+=transliterations(it)}
        return result.filter{it.length<=512 && normalized(it)!=normalized(artist)}.distinctBy(::normalized).take(LIMIT-1)
    }
    fun plan(original: LyricsTrackSignature): List<LyricsTrackSignature> {
        if(!original.eligible)return emptyList()
        val title=clean(original.title)
        val artist=clean(original.artist)
        val artistVariants=listOf(artist)+artistSuggestions(artist)
        val shorter=title.replace(qualifier,"").trim().takeIf{it.isNotBlank() && normalized(it)!=normalized(title)}
        val titleVariants=(listOf(title)+listOfNotNull(shorter)+transliterations(title)+shorter?.let(::transliterations).orEmpty()).distinctBy(::normalized)
        val result=linkedMapOf<Pair<String,String>,LyricsTrackSignature>()
        fun add(t:String,a:String) {
            if(result.size>=LIMIT)return
            val signature=original.copy(title=t,artist=a,album=null)
            if(signature.eligible)result.putIfAbsent(normalized(t) to normalized(a),signature)
        }
        add(title,artist)
        // Reserve room for title variations even when a track has many collaborators.
        artistVariants.take(10).forEach{add(title,it)}
        titleVariants.drop(1).forEach{add(it,artist)}
        for(t in titleVariants.drop(1))for(a in artistVariants.drop(1))add(t,a)
        artistVariants.drop(10).forEach{add(title,it)}
        return result.values.toList()
    }
    fun plausible(query: LyricsTrackSignature,candidate: LyricsTrackSignature): Boolean {
        if(!query.eligible || !candidate.eligible || abs(query.durationMs-candidate.durationMs)>2000)return false
        val title=words(query.title)
        val artist=words(query.artist)
        return title.isNotEmpty() && artist.isNotEmpty() && title==words(candidate.title) &&
            (artist==words(candidate.artist) || people(candidate.artist).any{words(it)==artist})
    }
}
