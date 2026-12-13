package com.domenota.medialoader.core.provider

import com.domenota.medialoader.core.model.MediaItem
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GapiYouTubeClientTest {
    private val link = "https://youtu.be/dQw4w9WgXcQ"
    private val info = """{"platform":"youtube","id":"dQw4w9WgXcQ","title":"Test","formats":[{"type":"video","quality":"720p","size":1000},{"type":"video","quality":"2160p","size":10000},{"type":"audio","quality":"audio","size":99}]}"""
    private fun reply(quality: String, url: String) = """{"platform":"youtube","type":"video","media":[{"type":"video","quality":"$quality","ext":"mp4","url":"$url"}]}"""

    @Test fun infoReturnsOnlySupportedExactFormatsAndNoTransferUrl() = runBlocking {
        var called = 0
        val client = GapiYouTubeClient { path, _ ->
            called++
            assertTrue(path.startsWith("/v2/youtube/info?url="))
            GapiResponse(200, info)
        }
        val items = client.info(link, "fake")
        assertEquals(1, called)
        assertEquals(listOf(MediaType.VIDEO, MediaType.AUDIO), items.map { it.type })
        assertEquals(listOf("720", "mp3"), items.map(GapiYouTubeFormats::selected))
        assertTrue(items.all { it.downloadUrl == "https://www.youtube.com/watch?v=dQw4w9WgXcQ" })
        assertTrue(items.first().preselected)
    }

    @Test fun fileRequestRequiresExactFormatAndTrustedShortLivedUrl() = runBlocking {
        var called = 0
        var body = reply("720", "https://api.gapi.dev/dl/fake-link")
        val client = GapiYouTubeClient { path, _ ->
            called++
            assertTrue(path.startsWith("/v2/youtube?url="))
            assertTrue(path.endsWith("&format=720"))
            GapiResponse(200, body)
        }
        assertEquals("https://api.gapi.dev/dl/fake-link", client.downloadLink(link, "720", "fake"))
        for (invalid in listOf(reply("480", "https://api.gapi.dev/dl/x"), reply("720", "https://evil.test/dl/x"),
            reply("720", "https://api.gapi.dev@evil.test/dl/x"))) {
            body = invalid
            try { client.downloadLink(link, "720", "fake"); fail("must decline") } catch (_: GapiException) {}
        }
        val before = called
        try { client.downloadLink(link, "2160", "fake"); fail("unsupported") } catch (_: GapiException) {}
        assertEquals(before, called)
        assertNull(GapiYouTubeFormats.selected(MediaItem("id","youtube",MediaType.VIDEO,"a.mp4",link,
            formatSelector=YouTubeFormats.videoSelector(2160))))
    }

    @Test fun unknownAndAccessFailuresNeverAdmitPaidReserve() {
        for (message in listOf("Requested format is not available", "HTTP Error 502: Bad Gateway"))
            assertTrue(YouTubeReserveFailurePolicy.eligible(message))
        for (message in listOf("HTTP Error 403", "Requested format is not available; sign in to confirm",
            "No space left on device", "Unknown error", "HTTP Error 502; Private video", "HTTP Error 503; ffmpeg failed"))
            assertFalse(YouTubeReserveFailurePolicy.eligible(message))
    }
}
