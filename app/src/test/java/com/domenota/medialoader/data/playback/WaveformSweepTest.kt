package com.domenota.medialoader.data.playback
import com.domenota.medialoader.data.tasks.*
import org.junit.Assert.*
import org.junit.Test
class WaveformSweepTest {
    @Test fun checkpointDetailsAreActualDeltasAndBounded(){
        var s=sweep(25)
        repeat(25){index->
            s=s.advance(if(index%2==0)WaveformOutcome.CACHED else WaveformOutcome.GENERATED).finishCheckpoint(index.toLong()+10)
        }
        val summary=s.details().checkpoints!!
        assertEquals(25,summary.count)
        assertEquals(20,summary.recent.size)
        assertEquals(6,summary.recent.first().ordinal)
        assertEquals(25,summary.recent.last().ordinal)
        assertEquals(1,summary.recent.last().outcomes.cached)
        assertEquals(s,s.finishCheckpoint(100))
    }
    @Test fun unchangedFailedVersionRequiresExplicitRetry(){
        val receipts=mapOf(WaveformRetryReceipt.key("old") to WaveformRetryReceipt.encode("old",1000))
        assertTrue(WaveformRetryReceipt.failed("old",receipts))
        assertFalse(WaveformRetryReceipt.failed("new",receipts))
        assertFalse(WaveformRetryReceipt.failed("old",mapOf(WaveformRetryReceipt.key("old") to "bad")))
        for(periodic in listOf(false,true))for(prepared in listOf(false,true)) {
            assertFalse(WaveformRetryReceipt.eligible(false,false,periodic,true,prepared))
            assertTrue(WaveformRetryReceipt.eligible(true,true,periodic,true,prepared))
            assertFalse(WaveformRetryReceipt.eligible(true,true,periodic,false,prepared))
            assertTrue(WaveformRetryReceipt.eligible(true,false,periodic,false,prepared))
        }
        assertTrue(WaveformRetryReceipt.eligible(false,false,false,false,false))
        assertFalse(WaveformRetryReceipt.eligible(false,false,false,false,true))
        assertTrue(WaveformRetryReceipt.eligible(false,false,true,false,true))
    }
    private fun sweep(total:Int)=WaveformSweep(TaskCorrelation.create(),"inventory",total,10,TaskTrigger.BACKGROUND)
    @Test fun batchesShareOneOperationAndCountRealOutcomes(){
        var s=sweep(25)
        val token=s.token
        repeat(20){s=s.advance(WaveformOutcome.CACHED)}
        assertFalse(s.finished)
        repeat(3){s=s.advance(WaveformOutcome.GENERATED)}
        s=s.advance(WaveformOutcome.SKIPPED).advance(WaveformOutcome.FAILED)
        assertTrue(s.finished);assertEquals(token,s.details().correlation)
        assertEquals(TaskOutcomes(20,3,1,1),s.outcomes)
        assertEquals(25,s.cursor)
    }
    @Test fun compactHexPreservesExistingCacheIdentity(){
        val bytes=byteArrayOf(0,1,15,16,127,-128,-1)
        assertEquals(bytes.joinToString(""){"%02x".format(it)},waveformHex(bytes))
        assertEquals("00010f107f80ff",waveformHex(bytes))
    }
    @Test fun inventoryFingerprintIsOrderedAndUnambiguous(){
        assertNotEquals(WaveformSweep.fingerprint(listOf("ab","c")),WaveformSweep.fingerprint(listOf("a","bc")))
        assertNotEquals(WaveformSweep.fingerprint(listOf("a","b")),WaveformSweep.fingerprint(listOf("b","a")))
        assertEquals(WaveformSweep.fingerprint(listOf("a","b")),WaveformSweep.fingerprint(listOf("a","b")))
    }
    @Test fun failureReasonsRemainTypedAndMixedFailuresAreUnknown(){
        val first=sweep(3).advance(WaveformOutcome.FAILED,TaskFailure.CACHE_WRITE)
        assertEquals(TaskFailure.CACHE_WRITE,first.details().failure)
        assertTrue(first.details(recovered=true).recovered)
        assertEquals(TaskFailure.UNKNOWN,first.advance(WaveformOutcome.FAILED,TaskFailure.DECODE).details().failure)
    }
    @Test fun recoveredDurationReceiptsAreExactVersionScopedAndPositive(){
        val receipt=WaveformDurationReceipt.encode("version-a",12345L)
        val receipts=mapOf(WaveformDurationReceipt.key("version-a") to receipt)
        assertEquals(12345L,WaveformDurationReceipt.read("version-a",receipts))
        assertNull(WaveformDurationReceipt.read("version-b",receipts))
        assertNull(WaveformDurationReceipt.read("version-a",mapOf(WaveformDurationReceipt.key("version-a") to "duration:version-a|0")))
        assertNull(WaveformDurationReceipt.read("version-a",mapOf(WaveformDurationReceipt.key("version-a") to "duration:version-a|bad")))
    }
    @Test fun completedSweepCannotAdvance(){
        assertTrue(runCatching{sweep(0).advance(WaveformOutcome.CACHED)}.isFailure)
    }
}
