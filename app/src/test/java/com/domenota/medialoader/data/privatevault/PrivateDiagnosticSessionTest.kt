package com.domenota.medialoader.data.privatevault

import org.junit.Assert.*
import org.junit.Test

class PrivateDiagnosticSessionTest {
    @Test fun activationRequiresForegroundAndExistingJournalAccess() {
        val s=PrivateDiagnosticSession{1L}
        assertFalse(s.activate("23813217",true))
        s.setForeground(true)
        assertFalse(s.activate("23813217",false))
        assertFalse(s.activate("12345678",true))
        assertTrue(s.activate("23813217",true))
        assertTrue(s.state.value.detailed)
        assertFalse(s.state.value.screenshots)
        s.background()
        assertTrue(s.state.value.active)
        assertTrue(s.state.value.detailed)
        assertNull(s.export())
        s.setForeground(true)
        assertNotNull(s.export())
    }
    @Test fun manualModeCanSurviveBackgroundButNotProcessRestart() {
        val s=PrivateDiagnosticSession{1L}
        s.setForeground(true);s.activate("23813217",true);s.setScreenshots(true)
        val generation=s.state.value.generation
        s.background()
        assertTrue(s.state.value.active)
        assertTrue(s.state.value.screenshots)
        assertTrue(s.canCompleteExport(generation))
        s.setForeground(true)
        assertNotNull(s.export())
        assertFalse(PrivateDiagnosticSession{1L}.state.value.active)
        s.deactivate()
        assertFalse(s.state.value.active)
        assertFalse(s.state.value.detailed)
        assertFalse(s.state.value.screenshots)
        assertFalse(s.canCompleteExport(generation))
        s.activate("23813217",true)
        assertFalse(s.canCompleteExport(generation))
    }
    @Test fun diagnosticEntriesAreBoundedTypedSeparateAndForegroundOnly() {
        val s=PrivateDiagnosticSession{123L}
        s.record(PrivateDiagnosticEvent.RESTORE,count=1)
        assertEquals(0,s.count.value)
        s.setForeground(true);s.activate("23813217",true)
        repeat(600){s.record(PrivateDiagnosticEvent.MOVE_PHASE,PrivateMovePhase.COPY,it,50)}
        assertEquals(512,s.count.value)
        assertTrue(requireNotNull(s.export()).contains("event=MOVE_PHASE phase=COPY count=599 elapsedMs=50"))
        s.background()
        // Background work belonging to this process-wide diagnostic session is retained.
        s.record(PrivateDiagnosticEvent.DELETE,count=1)
        assertNull(s.export())
        s.setForeground(true)
        assertTrue(requireNotNull(s.export()).contains("event=DELETE"))
        s.clear();assertEquals(0,s.count.value)
    }
    @Test fun technicalLogKeepsFileIdentityAndStackButRemovesCredentials() {
        val s=PrivateDiagnosticSession{42L}
        s.setForeground(true);s.activate("23813217",true)
        s.technical("move-1","COPY","id=abc name=Личное фото.jpg source=content://media/11 target=file:///private-media/a.jpg token=secret PIN: 123456 Authorization: Bearer xyz cookie=sessionid=foo code=23813217",IllegalStateException("password=pwd gapi_live_abcdef"))
        val text=requireNotNull(s.export())
        assertTrue(text.contains("Личное фото.jpg"));assertTrue(text.contains("content://media/11"))
        assertTrue(text.contains("file:///private-media/a.jpg"));assertTrue(text.contains("IllegalStateException"))
        assertTrue(text.contains("operation=move-1"));assertTrue(text.contains("thread="))
        listOf("secret","123456","xyz","sessionid=foo","23813217","pwd","gapi_live_abcdef").forEach{assertFalse(it,text.contains(it))}
        s.deactivate();s.technical("move-2","COPY","must-not-appear")
        s.activate("23813217",true)
        assertFalse(requireNotNull(s.export()).contains("must-not-appear"))
    }
    @Test fun tracePreservesOriginalFailureAndReportsElapsedStage() = kotlinx.coroutines.runBlocking {
        val s=PrivateDiagnosticSession{77L}
        s.setForeground(true);s.activate("23813217",true)
        val failure=java.io.IOException("provider denied uri=content://private/7")
        val result=runCatching { s.trace("copy-1","READBACK"){throw failure} }
        assertSame(failure,result.exceptionOrNull())
        val text=requireNotNull(s.export())
        assertTrue(text.contains("stage=READBACK_BEGIN"))
        assertTrue(text.contains("stage=READBACK_ERROR elapsedMs=0"))
        assertTrue(text.contains("content://private/7"))
    }
    @Test fun quotedJsonAndUriCredentialsAreRemovedFromNestedErrors() {
        val s=PrivateDiagnosticSession{0L}
        s.setForeground(true);s.activate("23813217",true)
        s.technical("error","PROVIDER",error=IllegalStateException(
            """{"token":"json-secret", "password":"two word secret"} https://user:p%40ss@host/file?access_token=query-secret&name=photo.jpg""",
            java.io.IOException("cookie='nested secret'")))
        val text=requireNotNull(s.export())
        listOf("json-secret","two word secret","p%40ss","query-secret","nested secret").forEach{assertFalse(it,text.contains(it))}
        assertTrue(text.contains("photo.jpg"))
    }
    @Test fun exportRevokedWhileProviderOpensWritesNoDiagnosticBytes() {
        val s=PrivateDiagnosticSession{0L}
        s.setForeground(true);s.activate("23813217",true)
        val generation=s.state.value.generation
        val sink=java.io.ByteArrayOutputStream()
        val opened=java.util.concurrent.CountDownLatch(1)
        val release=java.util.concurrent.CountDownLatch(1)
        val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val result=worker.submit<Boolean>{runCatching {
                s.writeExport(generation,"private-name.jpg",{true}){
                    opened.countDown()
                    check(release.await(5,java.util.concurrent.TimeUnit.SECONDS))
                    sink
                }
            }.isSuccess}
            assertTrue(opened.await(5,java.util.concurrent.TimeUnit.SECONDS))
            s.deactivate();release.countDown()
            assertFalse(result.get(5,java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0,sink.size())
        } finally {release.countDown();worker.shutdownNow()}
    }
    @Test fun detailedLogIsBoundedByTextSizeAndScreenshotsCannotActivateSession() {
        val s=PrivateDiagnosticSession{0L}
        s.setScreenshots(true);assertFalse(s.state.value.screenshots)
        s.setForeground(true);s.activate("23813217",true)
        repeat(600){s.technical("op-$it","COPY","x".repeat(20000))}
        assertTrue(requireNotNull(s.export()).length<1_100_000)
        s.setDetailed(false);val count=s.count.value;s.technical("x","COPY","hidden")
        assertEquals(count,s.count.value)
    }
}
