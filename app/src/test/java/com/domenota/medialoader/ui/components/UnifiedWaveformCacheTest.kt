package com.domenota.medialoader.ui.components

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.domenota.medialoader.data.playback.TimelineWaveformDiskCache
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class UnifiedWaveformCacheTest {
    @Test fun oldPreviewIsAvailableBeforeUpgradeAndNewVersionPrefersSharedDetail(){
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val source=File.createTempFile("wave-source-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val uri=Uri.fromFile(source)
        val duration=180000L
        val version=readWaveformSourceVersion(context,uri)
        val old=waveformCacheFileFor(context,uri.toString(),duration,version,LEGACY_AUDIO_WAVEFORM_BUCKETS)
        val detail=waveformCacheFileFor(context,uri.toString(),duration,version)
        try{
            assertTrue(version.proven)
            old.parentFile!!.mkdirs()
            old.writeText(List(1024){".3"}.joinToString(","))
            assertEquals(1024,readCachedAudioWaveform(context,uri,duration)?.size)
            assertNull(readCachedAudioWaveform(context,uri,duration,allowLegacy=false))
            val high=List(12000){(it%10)/10f}
            TimelineWaveformDiskCache.prepare(detail,12000){high}
            assertEquals(high,readCachedAudioWaveform(context,uri,duration))
            assertEquals(high,readCachedAudioWaveform(context,uri,duration,allowLegacy=false))
            source.appendBytes(byteArrayOf(4,5))
            assertNull(readCachedAudioWaveform(context,uri,duration))
        }finally{old.delete();detail.delete();source.delete()}
    }
}
