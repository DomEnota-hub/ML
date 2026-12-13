package com.domenota.medialoader.data.privatevault

import org.junit.Assert.*
import org.junit.Test

class PrivateMoveRefreshGateTest {
    @Test fun seventeenPrivacyChangesInvalidateImmediatelyAndScanOnlyAfterBatch() {
        var moving = true
        val visible = mutableMapOf("music" to listOf("private-alias"), "gallery" to listOf("private-photo"))
        val scans = mutableListOf<String>()
        val gate = PrivateMoveRefreshGate<String>({ moving }, { visible[it] = emptyList() }, { scans += it })
        repeat(17) {
            for (mode in listOf("music", "gallery")) {
                if (!gate.defer(mode)) scans += mode
            }
            assertTrue(visible.values.all { it.isEmpty() })
            assertTrue(scans.isEmpty())
            gate.flush()
            assertTrue(scans.isEmpty())
        }
        moving = false
        gate.flush()
        assertEquals(listOf("music", "gallery"), scans)
        gate.flush()
        assertEquals(2, scans.size)
        assertFalse(gate.defer("music"))
    }

    @Test fun newBatchDuringFlushRetainsItsDeferredWork() {
        var moving = true
        val scans = mutableListOf<String>()
        lateinit var gate: PrivateMoveRefreshGate<String>
        gate = PrivateMoveRefreshGate({ moving }, {}, { mode ->
            if (scans.isEmpty()) { scans += mode; moving = true }
            else if (!gate.defer(mode)) scans += mode
        })
        gate.defer("music"); gate.defer("gallery")
        moving = false; gate.flush()
        assertEquals(listOf("music"), scans)
        moving = false; gate.flush()
        assertEquals(listOf("music", "gallery"), scans)
    }
}
