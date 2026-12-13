package com.domenota.medialoader.data.gapi

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.domenota.medialoader.core.provider.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GapiYouTubeReserveTest {
    @Test fun reserveRequiresExplicitPermissionKnownBalanceAndLiveAdmission() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("gapi-yt-reserve", 0)
        prefs.edit().clear().commit()
        val store = GapiKeyStore(prefs, context.getSharedPreferences("ui-yt-reserve", 0), emptyList())
        store.add("Unknown", "fake")
        val id = store.snapshot().single().id
        var calls = 0
        var status = 200
        var network = true
        var clock = 2_000L
        var revoke = false
        val coordinator = GapiRequestCoordinator()
        val body = """{"platform":"youtube","id":"dQw4w9WgXcQ","formats":[{"type":"video","quality":"720p","size":1000}]}"""
        val client = GapiYouTubeClient { _, _ -> calls++; GapiResponse(status, body) }
        val reserve = GapiYouTubeReserve(store, coordinator, { network }, client, { clock += it; if (revoke) store.youtubeReserveEnabled = false }, { clock })
        suspend fun decline() {
            try { reserve.analyze("https://youtu.be/dQw4w9WgXcQ"); fail("declined") } catch (_: ProviderException) {}
        }
        decline()
        store.youtubeReserveEnabled = true
        decline()
        assertTrue(store.setBalance(id, 200, 8))
        decline()
        assertTrue(store.setBalance(id, 200, 20))
        network = false
        decline()
        network = true
        assertEquals(0, calls)
        assertEquals(1, reserve.analyze("https://youtu.be/dQw4w9WgXcQ").size)
        assertEquals(1, calls)
        status = 502
        decline()
        assertEquals(2, calls)
        revoke = true
        status = 200
        decline()
        assertEquals(2, calls)
        assertFalse(store.youtubeReserveEnabled)
    }
}
