package com.domenota.medialoader.data.privatevault

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class PrivateMediaDiagnosticsTest {
    @Test fun technicalDiagnosticsIdentifyFailureWithoutChangingCommitAndRetry() = runBlocking {
        val diagnostic=privateDiagnosticSession
        diagnostic.setForeground(true);diagnostic.activate("23813217",true);diagnostic.clear()
        try {
            var saved=row()
            val ops=PrivateMediaOperations({}, {saved}, {saved=it}, {},
                {_,_->"file:///private/id.mp4"}, {true}, {false}, {error("unused")})
            assertTrue(runCatching{ops.move("id")}.isFailure)
            assertTrue(saved.isPrivate)
            assertEquals("content://public/1",saved.privateSourceUri)
            val log=requireNotNull(diagnostic.export())
            assertTrue(log.contains("name=video.mp4"))
            assertTrue(log.contains("uri=file:///private/id.mp4"))
            assertTrue(log.contains("stage=DB_COMMIT_END"))
            assertTrue(log.contains("stage=DELETE_PUBLIC_SOURCE_END elapsedMs="))
            assertTrue(log.contains("result=false"))
            assertTrue(log.contains("IOException"))
            val denied=PrivateMediaOperations({error("locked")},{error("must not read")},{}, {},
                {_,_->error("must not copy")},{false},{false},{error("must not publish")})
            assertEquals("locked",runCatching{denied.restore("id")}.exceptionOrNull()?.message)
        } finally {diagnostic.clear();diagnostic.deactivate();diagnostic.setForeground(false)}
    }

    private fun row() = DownloadEntity("id", "test", "video.mp4", MediaType.VIDEO,
        DownloadState.COMPLETED, "content://public/1", 4, 1)
}
