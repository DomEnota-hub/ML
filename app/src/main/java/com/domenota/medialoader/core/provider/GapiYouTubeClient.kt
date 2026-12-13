package com.domenota.medialoader.core.provider

import com.domenota.medialoader.core.model.MediaItem
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.core.storage.StorageNaming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI
import java.net.URLEncoder
import org.json.JSONObject

/** Documented public endpoints only. No signed transfer URL is returned by info(). */
internal class GapiYouTubeClient(
    private val transport: suspend (String, String) -> GapiResponse,
) {
    suspend fun info(url: String, key: String): List<MediaItem> {
        val link = YouTubeLinkParser.parse(url) ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
        val canonical = link.canonicalUrl()
        val root = request("/v2/youtube/info?url=" + URLEncoder.encode(canonical, "UTF-8"), key)
        if (root.optString("platform") != "youtube" || root.optString("id") != link.videoId)
            throw GapiException(GapiFailureKind.UNSUPPORTED)
        val formats = root.optJSONArray("formats") ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
        if (formats.length() !in 1..100) throw GapiException(GapiFailureKind.UNSUPPORTED)
        val title = (root.opt("title") as? String)?.take(500).orEmpty()
        val stem = StorageNaming.sanitizeStem(title) ?: link.videoId
        val thumbnail = (root.opt("thumbnail") as? String)?.takeIf { value ->
            runCatching {
                val uri = URI(value)
                uri.scheme == "https" && uri.host == "i.ytimg.com" && uri.userInfo == null && uri.port in listOf(-1, 443)
            }.getOrDefault(false)
        }
        val items = (0 until formats.length()).mapNotNull { index ->
            val entry = formats.optJSONObject(index) ?: return@mapNotNull null
            val size = entry.optLong("size", -1).takeIf { it > 0 }
            when (entry.optString("type")) {
                "video" -> {
                    val height = entry.optString("quality").takeIf { it.endsWith("p") }?.dropLast(1)?.toIntOrNull()
                        ?.takeIf { it in GapiYouTubeFormats.heights } ?: return@mapNotNull null
                    MediaItem("${link.videoId}_${height}p", YouTubeProvider.ID, MediaType.VIDEO,
                        "${stem}_${height}p.mp4", canonical, previewUrl = thumbnail, sizeBytes = size,
                        qualityLabel = "${height}p", formatSelector = YouTubeFormats.videoSelector(height),
                        group = YouTubeProvider.VIDEO_GROUP, sourcePageUrl = canonical)
                }
                "audio" -> if (entry.optString("quality") == "audio") MediaItem(
                    "${link.videoId}_audio", YouTubeProvider.ID, MediaType.AUDIO, "$stem.mp3", canonical,
                    previewUrl = thumbnail, sizeBytes = size, qualityLabel = "MP3", sourcePageUrl = canonical,
                ) else null
                else -> null
            }
        }.distinctBy { it.id }
        if (items.isEmpty()) throw GapiException(GapiFailureKind.UNSUPPORTED)
        val preferred = items.filter { it.type == MediaType.VIDEO }.maxByOrNull {
            it.qualityLabel?.removeSuffix("p")?.toIntOrNull() ?: 0
        }?.id
        return items.sortedWith(compareBy<MediaItem> { it.type != MediaType.VIDEO }
            .thenByDescending { it.qualityLabel?.removeSuffix("p")?.toIntOrNull() ?: 0 })
            .map { it.copy(preselected = it.id == preferred) }
    }

    suspend fun downloadLink(url: String, format: String, key: String): String {
        val canonical = YouTubeLinkParser.parse(url)?.canonicalUrl() ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
        if (format != "mp3" && format.toIntOrNull() !in GapiYouTubeFormats.heights)
            throw GapiException(GapiFailureKind.UNSUPPORTED)
        val root = request("/v2/youtube?url=" + URLEncoder.encode(canonical, "UTF-8") + "&format=" + format, key)
        val audio = format == "mp3"
        val type = if (audio) "audio" else "video"
        val ext = if (audio) "mp3" else "mp4"
        val media = root.optJSONArray("media") ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
        val entry = media.optJSONObject(0) ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
        if (root.optString("platform") != "youtube" || root.optString("type") != type || media.length() != 1 ||
            entry.optString("type") != type || entry.optString("ext") != ext ||
            (!audio && entry.optString("quality") != format) ||
            (audio && !entry.isNull("quality") && entry.optString("quality") !in setOf("mp3", "audio")))
            throw GapiException(GapiFailureKind.UNSUPPORTED)
        return (entry.opt("url") as? String)?.takeIf(GapiYouTubeFormats::safeTransferUrl)
            ?: throw GapiException(GapiFailureKind.UNSUPPORTED)
    }

    private suspend fun request(path: String, key: String): JSONObject {
        currentCoroutineContext().ensureActive()
        val response = try { transport(path, key) }
        catch (e: CancellationException) { throw e }
        catch (e: GapiException) { throw e }
        catch (_: Exception) { throw GapiException(GapiFailureKind.UNKNOWN) }
        currentCoroutineContext().ensureActive()
        if (response.status !in 200..299) throw GapiException(gapiFailureKind(response), response.retryAfterMillis)
        if (response.body.length > MAX_GAPI_BODY_BYTES) throw GapiException(GapiFailureKind.UNSUPPORTED)
        return try { JSONObject(response.body) } catch (_: Exception) { throw GapiException(GapiFailureKind.UNKNOWN) }
    }
}

internal object GapiYouTubeFormats {
    val heights = setOf(144, 240, 360, 480, 720, 1080)

    /** Never guess a default height or replace a selected unsupported quality. */
    fun selected(item: MediaItem): String? = when (item.type) {
        MediaType.AUDIO -> "mp3"
        MediaType.VIDEO -> heights.singleOrNull { item.formatSelector == YouTubeFormats.videoSelector(it) }?.toString()
        else -> null
    }

    fun safeTransferUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme == "https" && uri.host == "api.gapi.dev" && uri.userInfo == null &&
            uri.port in listOf(-1, 443) && uri.rawQuery == null && uri.rawFragment == null &&
            uri.rawPath.matches(Regex("/dl/[A-Za-z0-9_-]{1,256}"))
    }.getOrDefault(false)
}

/** Positive evidence is required; access, local IO and unknown transport failures stay native. */
internal object YouTubeReserveFailurePolicy {
    fun eligible(message: String): Boolean {
        val text = message.lowercase()
        val forbidden = listOf("private", "members-only", "members only", "sign in", "login", "age-restricted",
            "age restricted", "not a bot", "403", "401", "404", "429", "drm", "geo", "blocked",
            "removed", "unavailable", "video is not available", "copyright", "permission denied", "no space",
            "disk", "network unreachable", "connection refused", "timed out", "certificate", "ssl",
            "postprocess", "ffmpeg", "not available in your country")
        if (forbidden.any(text::contains)) return false
        return text.contains("requested format is not available") ||
            listOf("http error 502", "http error 503", "http error 504").any(text::contains)
    }
}
