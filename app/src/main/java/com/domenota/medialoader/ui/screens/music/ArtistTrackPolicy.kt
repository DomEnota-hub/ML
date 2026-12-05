package com.domenota.medialoader.ui.screens.music

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.playback.PublicMediaIdentity
import com.domenota.medialoader.ui.screens.audioTitle
import com.domenota.medialoader.ui.screens.audioArtist
import java.text.Normalizer
import java.util.Locale

/** Exact artist credits, including collaborations; no substring/fuzzy name matching. */
internal object ArtistTrackPolicy {
    // Ordinary conjunctions are part of band names (e.g. Король и Шут).
    private val separator = Regex("\\s+(?:feat\\.?|ft\\.?|featuring|x|х|&|/)\\s+|\\s*[;,]\\s*", RegexOption.IGNORE_CASE)
    private val cyrillic = mapOf('а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e",
        'ё' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f",
        'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch", 'ъ' to "", 'ы' to "y", 'ь' to "",
        'э' to "e", 'ю' to "yu", 'я' to "ya")
    fun key(value: String): String = buildString {
        Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT).forEach { char ->
            if (char in cyrillic) append(cyrillic.getValue(char)) else if (char.isLetterOrDigit()) append(char)
        }
    }
    fun artists(credit: String): List<String> = credit.split(separator).map(String::trim)
        .filter { key(it).isNotEmpty() }.distinctBy(::key)

    fun tracks(artist: String, rows: List<DownloadEntity>, blocked: Set<String>): List<DownloadEntity> {
        val selected = key(artist)
        if (selected.isEmpty()) return emptyList()
        return rows.asSequence().filter { row ->
            val uri = row.savedUri
            row.mediaType == MediaType.AUDIO && row.state == DownloadState.COMPLETED && !row.hidden && !row.isPrivate &&
                !uri.isNullOrBlank() && row.id !in blocked && PublicMediaIdentity.uriKeys(uri).none(blocked::contains) &&
                artists(audioArtist(row).orEmpty()).any { key(it) == selected }
        }.distinctBy { it.savedUri }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { audioTitle(it) }).toList()
    }
}
