package com.domenota.medialoader.data.playback.alignment

import org.junit.Assert.*
import org.junit.Test

class Stage13AnchorRetryCacheTest {
    private fun result()=CtcLyricsAligner.Result(longArrayOf(100,-1),longArrayOf(200,-1),0.03,booleanArrayOf(false,false))

    @Test fun retryRequiresExactTrackAndText(){
        val cache=Stage13AnchorRetryCache{1000L}
        cache.put("a","x",result())
        assertNotNull(cache.get("a","x"))
        assertNull(cache.get("b","x"))
        assertNull(cache.get("a","x"))
        cache.put("a","x",result())
        assertNull(cache.get("a","y"))
        assertNull(cache.get("a","x"))
    }
    @Test fun retryNeverSharesMutableArrays(){
        val cache=Stage13AnchorRetryCache{1000L}
        val initial=result()
        cache.put("a","x",initial)
        initial.onsetsMs[0]=999L
        initial.endsMs[0]=999L
        initial.trusted[0]=true
        val first=requireNotNull(cache.get("a","x"))
        assertArrayEquals(longArrayOf(100,-1),first.onsetsMs)
        assertArrayEquals(longArrayOf(200,-1),first.endsMs)
        assertFalse(first.trusted[0])
        first.onsetsMs[0]=-1L
        assertEquals(100L,requireNotNull(cache.get("a","x")).onsetsMs[0])
    }
    @Test fun retryExpiresWithoutRenewal(){
        var now=1000L
        val cache=Stage13AnchorRetryCache{now}
        cache.put("a","x",result())
        now+=599_999L
        assertNotNull(cache.get("a","x"))
        cache.put("a","x",result())
        now+=2L
        assertNull(cache.get("a","x"))
    }
    @Test fun clearAndClockRollbackInvalidate(){
        var now=1000L
        val cache=Stage13AnchorRetryCache{now}
        cache.put("a","x",result())
        cache.clear()
        assertNull(cache.get("a","x"))
        cache.put("a","x",result())
        now--
        assertNull(cache.get("a","x"))
    }
}
