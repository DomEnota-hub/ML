package com.domenota.medialoader.data.download

import com.domenota.medialoader.data.search.MusicOrigins
import com.domenota.medialoader.data.search.MusicOriginProvider
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Muzmo-only navigation and MP3 gates; never accept an arbitrary browser redirect. */
object MuzmoDownloadUrls {
    val ORIGIN: String get() = MusicOrigins.origin(MusicOriginProvider.MUZMO)
    private val MUSIC_PATH = Regex("^/get/music/[0-9]{8}/[^/]+\\.mp3$", RegexOption.IGNORE_CASE)

    fun searchUrl(query: String): String =
        "$ORIGIN/search?q=" + URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())

    fun isSearchPage(url: String): Boolean = safe(url)?.let {
        MusicOrigins.isActive(MusicOriginProvider.MUZMO, it.host) && it.path == "/search"
    } ?: false

    fun isInfoPage(url: String): Boolean = safe(url)?.let {
        MusicOrigins.isActive(MusicOriginProvider.MUZMO, it.host) && it.path == "/info" &&
            it.rawQuery?.split('&')?.any { param ->
                param.matches(Regex("id=[0-9]{1,18}"))
            } == true
    } ?: false

    fun isSitePage(url: String): Boolean = isSearchPage(url) || isInfoPage(url)

    fun isMp3(url: String): Boolean = safe(url)?.let {
        MusicOrigins.isTrusted(MusicOriginProvider.MUZMO, it.host) && MUSIC_PATH.matches(it.path)
    } ?: false

    /** Android 16 log 19.11.2026: rmr.muzmo.cc -> 302 -> ds2.mzmdl.com.
     * 12.12.2026 and 13.12.2026: the same trusted origin redirected to ds.mzmdl.com.
     * Trust only the exact observed hosts and dated MP3 routes; never
     * arbitrary CDN subdomains, malformed URLs, HTTP or login redirects. */
    fun isTrustedRedirect(url: String): Boolean = safe(url)?.let {
        (MusicOrigins.isTrusted(MusicOriginProvider.MUZMO, it.host) ||
            it.host.equals("mzmdl.com", true) ||
            it.host.equals("ds2.mzmdl.com", true) ||
            it.host.equals("ds.mzmdl.com", true)) &&
            MUSIC_PATH.matches(it.path)
    } ?: false

    private fun safe(raw: String): URI? = runCatching {
        val uri = URI(raw)
        if (!uri.scheme.equals("https", true) || uri.host == null ||
            uri.port !in listOf(-1, 443) || uri.userInfo != null ||
            uri.fragment != null || uri.path != uri.normalize().path ||
            uri.path.split('/').any { it == "." || it == ".." }
        ) null else uri
    }.getOrNull()

    fun normalizedHost(url: String): String? = safe(url)?.host?.lowercase(Locale.ROOT)
}
