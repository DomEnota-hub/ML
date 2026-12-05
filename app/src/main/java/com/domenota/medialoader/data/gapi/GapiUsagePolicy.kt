package com.domenota.medialoader.data.gapi

/** Count API calls, never files in an album or downloads from the returned CDN URL. */
internal object GapiUsagePolicy {
    fun uncertainYouTubeCharge(path: String, status: Int?): Boolean =
        path.substringBefore('?').trimEnd('/') in setOf("/v2/youtube", "/v2/youtube/info") &&
            (status == null || (status !in 200..299 && status !in setOf(401, 404, 429)))

    fun cost(path: String, status: Int): Int {
        if (status !in 200..299 && status != 404) return 0
        return if (path.substringBefore('?').trimEnd('/') == "/v2/youtube") 8 else 1
    }
}
