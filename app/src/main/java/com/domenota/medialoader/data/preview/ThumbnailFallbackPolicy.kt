package com.domenota.medialoader.data.preview

internal object ThumbnailFallbackPolicy {
    fun allowRemote(savedUri: String?, video: Boolean, url: String): Boolean {
        if (savedUri != null && video) return false
        val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        return parsed.scheme.equals("https", true) && parsed.host != null && parsed.userInfo == null
    }
}
