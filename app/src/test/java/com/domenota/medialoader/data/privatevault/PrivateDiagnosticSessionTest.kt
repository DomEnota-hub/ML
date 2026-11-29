package com.domenota.medialoader.data.privatevault

import org.junit.Assert.*
import org.junit.Test

class PrivateDiagnosticSessionTest {
    @Test fun activationRequiresForegroundAndExistingJournalAccess() {
        val session=PrivateDiagnosticSession{1L}
        assertFalse(session.activate("23813217",true))
        session.setForeground(true)
        assertFalse(session.activate("23813217",false))
        assertFalse(session.activate("12345678",true))
        assertTrue(session.activate("23813217",true))
        session.setDetailed(true)
        session.setForeground(false)
        assertNull(session.export())
        session.background()
        assertFalse(session.state.value.active)
        assertFalse(session.state.value.detailed)
    }
    @Test fun manualModeCanSurviveBackgroundButNotProcessRestart() {
        val session=PrivateDiagnosticSession{1L}
        session.setForeground(true);session.setAutoDisable(false)
        assertTrue(session.activate("23813217",true))
        session.setDetailed(true);session.background()
        assertTrue(session.state.value.active)
        assertNull(session.export())
        session.setForeground(true)
        assertNotNull(session.export())
        assertFalse(PrivateDiagnosticSession{1L}.state.value.active)
        session.deactivate()
        assertFalse(session.state.value.active)
        assertFalse(session.state.value.detailed)
    }
    @Test fun diagnosticEntriesAreBoundedTypedSeparateAndForegroundOnly() {
        val session=PrivateDiagnosticSession{123L}
        session.record(PrivateDiagnosticEvent.MOVE_PHASE,PrivateMovePhase.COPY,1,50)
        assertEquals(0,session.count.value)
        session.setForeground(true);session.activate("23813217",true)
        session.record(PrivateDiagnosticEvent.RESTORE,count=1)
        assertEquals(0,session.count.value)
        session.setDetailed(true)
        repeat(600){session.record(PrivateDiagnosticEvent.MOVE_PHASE,PrivateMovePhase.COPY,it,50)}
        assertEquals(512,session.count.value)
        val data=requireNotNull(session.export())
        assertTrue(data.contains("event=MOVE_PHASE phase=COPY count=599 elapsedMs=50"))
        assertFalse(data.contains("23813217"))
        session.background()
        assertNull(session.export())
        session.record(PrivateDiagnosticEvent.DELETE,count=1)
        assertEquals(512,session.count.value)
        session.setForeground(true);session.activate("23813217",true)
        assertFalse(requireNotNull(session.export()).contains("event=DELETE"))
        session.clear()
        assertEquals(0,session.count.value)
    }
}
