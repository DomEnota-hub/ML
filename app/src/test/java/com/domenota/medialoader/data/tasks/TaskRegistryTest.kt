package com.domenota.medialoader.data.tasks

import org.junit.Assert.*
import org.junit.Test

class TaskRegistryTest {
    @Test fun presentationSeparatesPausedUnknownAndIdleWithoutFabricatingTasks(){
        val registry=TaskRegistry()
        assertEquals("Нет данных о состоянии",TaskCenterPresentation.idleLabel(TaskKind.DOWNLOAD,registry.registeredOwners.value))
        registry.publish(TaskOwner.DOWNLOADS,emptyList())
        assertEquals("Нет задач",TaskCenterPresentation.idleLabel(TaskKind.DOWNLOAD,registry.registeredOwners.value))
        val paused=row("paused",TaskStatus.PAUSED)
        val waiting=row("waiting",TaskStatus.WAITING)
        val active=row("active")
        assertEquals(listOf(paused),TaskCenterPresentation.paused(listOf(paused,waiting,active)))
        assertEquals(listOf(waiting),TaskCenterPresentation.waiting(listOf(paused,waiting,active)))
        assertEquals(listOf(active,paused,waiting),TaskCenterPresentation.focusFirst(listOf(paused,waiting,active),active.id))
    }
    @Test fun waveformProgressRepresentsWholePassNotLegacyBatch(){
        val row=TaskSnapshot(taskId(TaskOwner.WAVEFORM,"sweep"),TaskKind.WAVEFORM,TaskStatus.RUNNING,files=TaskProgress(20,240))
        assertEquals("20 из 240 треков",TaskCenterPresentation.progressText(row))
        assertEquals("Генерация звуковых волн",TaskCenterPresentation.title(row))
        assertTrue(TaskCenterPresentation.errors(listOf(row.copy(status=TaskStatus.PARTIAL))).isEmpty())
    }
    @Test fun actualDownloadFailureIsCorrelatedWithoutRawException(){
        val events=mutableListOf<TaskJournalEvent>()
        val registry=TaskRegistry{events.add(it)}
        val live=row("download")
        registry.publish(TaskOwner.DOWNLOADS,listOf(live))
        registry.noteDownloadFailure(live.id,TaskFailureClassifier.from(IllegalStateException("private url",java.net.SocketTimeoutException("secret"))),TaskStage.TRANSFER)
        registry.publish(TaskOwner.DOWNLOADS,listOf(live.copy(status=TaskStatus.FAILED,errors=1,updatedAt=System.currentTimeMillis())))
        val saved=registry.history.value.rows.single()
        assertEquals(TaskFailure.NETWORK,saved.details?.failure)
        assertEquals(TaskStage.TRANSFER,saved.stage)
        assertEquals(events.first().token,events.last().token)
        assertFalse(events.last().message().contains("secret"))
        assertEquals(TaskFailure.UNKNOWN,TaskFailureClassifier.from(IllegalStateException("network timeout")))
    }
    @Test fun mixedGroupFailuresDoNotInventOneCause(){
        val registry=TaskRegistry()
        val first=row("a",TaskStatus.FAILED).copy(errors=1)
        val second=row("b",TaskStatus.FAILED).copy(errors=1)
        registry.noteDownloadFailure(first.id,TaskFailure.NETWORK,TaskStage.TRANSFER)
        registry.noteDownloadFailure(second.id,TaskFailure.PERMISSION,TaskStage.SAVING)
        registry.publish(TaskOwner.DOWNLOADS,listOf(row("group",TaskStatus.FAILED).copy(errors=2,children=listOf(first,second),updatedAt=System.currentTimeMillis())))
        assertEquals(TaskFailure.UNKNOWN,registry.history.value.rows.single().details?.failure)
        assertNull(registry.history.value.rows.single().stage)
    }
    @Test fun restoreRetainsNewerPersistedMetadataOverOldTerminalFeed(){
        val registry=TaskRegistry()
        val now=System.currentTimeMillis()
        val row=row("late",TaskStatus.COMPLETE).copy(updatedAt=now-1000)
        registry.publish(TaskOwner.DOWNLOADS,listOf(row))
        val details=TaskDetails(TaskCorrelation.create(),now-5000,TaskTrigger.BACKGROUND,recovered=true)
        registry.restore(TaskHistoryData(rows=listOf(row.copy(updatedAt=now,details=details))))
        assertEquals(details,registry.history.value.rows.single().details)
        assertEquals(now,registry.history.value.rows.single().updatedAt)
    }
    @Test fun checkpointRecoveryUsesExplicitMetadata(){
        val events=mutableListOf<TaskJournalEvent>()
        val registry=TaskRegistry{events.add(it)}
        val row=row("resumed").copy(details=TaskDetails(TaskCorrelation.create(),100,TaskTrigger.BACKGROUND,recovered=true))
        registry.publish(TaskOwner.DOWNLOADS,listOf(row))
        assertEquals(TaskEvent.RECOVERY,events.single().event)
    }
    @Test fun restoredTerminalMetadataSurvivesFeedWithoutNewJournalEvent(){
        val events=mutableListOf<TaskJournalEvent>()
        val r=TaskRegistry{events.add(it)}
        val d=TaskDetails(TaskCorrelation.create(),100,TaskTrigger.BACKGROUND)
        val old=row("restored",TaskStatus.COMPLETE).copy(updatedAt=System.currentTimeMillis(),details=d)
        r.restore(TaskHistoryData(rows=listOf(old)))
        r.publish(TaskOwner.DOWNLOADS,listOf(old.copy(details=null)))
        assertEquals(d,r.history.value.rows.single().details)
        assertTrue(events.isEmpty())
        r.publish(TaskOwner.DOWNLOADS,listOf(old))
        assertTrue(events.isEmpty())
        val ocr=TaskSnapshot(taskId(TaskOwner.OCR,"restored"),TaskKind.OCR,TaskStatus.PARTIAL,
            files=TaskProgress(10973,10974),errors=1,commands=setOf(TaskCommand.RETRY),
            updatedAt=System.currentTimeMillis(),historyEligible=false)
        var retried=0
        repeat(5) {
            r.record(TaskOwner.OCR,ocr.copy(status=TaskStatus.WAITING,wait=TaskWait.CATALOG))
            r.record(TaskOwner.OCR,ocr){retried++}
        }
        assertTrue(events.isEmpty())
        assertEquals(listOf(old.id),r.history.value.rows.map{it.id})
        assertEquals(ocr,r.liveTasks.value.single())
        assertTrue(r.dispatch(ocr.id,TaskCommand.RETRY))
        assertEquals(1,retried)
        val actual=ocr.copy(historyEligible=true,details=TaskDetails(TaskCorrelation.create(),System.currentTimeMillis()))
        r.record(TaskOwner.OCR,actual)
        assertEquals(1,r.history.value.rows.count{it.kind==TaskKind.OCR})
        assertEquals(TaskEvent.PARTIAL,events.single().event)
        val history=r.history.value
        r.record(TaskOwner.OCR,ocr)
        assertEquals(history,r.history.value)
        assertEquals(1,events.size)
        r.clearHistory()
        r.record(TaskOwner.OCR,ocr)
        assertTrue(r.history.value.rows.isEmpty())
        assertEquals(ocr,r.liveTasks.value.single())
    }
    @Test fun journalRecordsTransitionsNotEveryProgressAndDoesNotReplayOldHistory(){
        val events=mutableListOf<TaskJournalEvent>()
        val r=TaskRegistry{events.add(it)}
        val old=row("old",TaskStatus.COMPLETE).copy(updatedAt=System.currentTimeMillis()-1000)
        val live=row("working")
        r.publish(TaskOwner.DOWNLOADS,listOf(old,live))
        repeat(20){r.publish(TaskOwner.DOWNLOADS,listOf(old,live.copy(progress=TaskProgress(it.toLong(),20))))}
        r.publish(TaskOwner.DOWNLOADS,listOf(old,live.copy(status=TaskStatus.WAITING,wait=TaskWait.NETWORK)))
        r.publish(TaskOwner.DOWNLOADS,listOf(old,live))
        r.publish(TaskOwner.DOWNLOADS,listOf(old,live.copy(status=TaskStatus.COMPLETE,updatedAt=System.currentTimeMillis())))
        assertEquals(listOf(TaskEvent.START,TaskEvent.WAIT,TaskEvent.RESUME,TaskEvent.COMPLETE),events.map{it.event})
        assertEquals(1,events.map{it.token}.distinct().size)
        assertFalse(events.any{it.message().contains(live.id)})
        assertEquals(events.last().token,r.history.value.rows.first{it.id==live.id}.details?.correlation)
    }
    @Test fun commandJournalReportsForwardingNotExecutorCompletion(){
        val events=mutableListOf<TaskJournalEvent>()
        val r=TaskRegistry{events.add(it)}
        val live=row("working",commands=setOf(TaskCommand.CANCEL))
        r.publish(TaskOwner.DOWNLOADS,listOf(live)){_,_->throw IllegalStateException("private raw path")}
        assertFalse(r.dispatch(live.id,TaskCommand.CANCEL))
        assertEquals(TaskEvent.COMMAND,events.last().event)
        assertEquals(false,events.last().forwarded)
        assertFalse(events.last().message().contains("private raw path"))
    }
    @Test fun correlationIsRandomAndRejectsRawIdentifiers(){
        val a=TaskCorrelation.create()
        assertNotEquals(a,TaskCorrelation.create())
        assertEquals(a,TaskCorrelation.parse(a.value))
        assertNull(TaskCorrelation.parse("content://media/external/audio/23"))
        assertNull(TaskCorrelation.parse(taskId(TaskOwner.WAVEFORM,"file")))
    }
    @Test fun outcomeCountersAreExclusiveAndBounded(){
        assertEquals(20,TaskOutcomes(12,5,2,1).checked)
        assertTrue(runCatching{TaskOutcomes(cached=-1)}.isFailure)
        assertTrue(runCatching{TaskOutcomes(cached=Int.MAX_VALUE,generated=1)}.isFailure)
    }
    @Test fun historyPreservesSafeDetailsButNotCommands(){
        val r=TaskRegistry()
        val d=TaskDetails(TaskCorrelation.create(),100,TaskTrigger.BACKGROUND,TaskFailure.DECODE,TaskOutcomes(2,1,0,1))
        val task=row("result",TaskStatus.PARTIAL,setOf(TaskCommand.RETRY)).copy(updatedAt=System.currentTimeMillis(),details=d)
        r.publish(TaskOwner.DOWNLOADS,listOf(task))
        val saved=r.history.value.rows.single()
        assertEquals(d,saved.details)
        assertTrue(saved.commands.isEmpty())
    }
    @Test fun idleProcessIsVisibleAndControllableButNotAWaitingTask(){
        val registry=TaskRegistry()
        val idle=TaskSnapshot(taskId(TaskOwner.OCR,"idle"),TaskKind.OCR,TaskStatus.PAUSED,commands=setOf(TaskCommand.RESUME),idle=true)
        var calls=0
        registry.record(TaskOwner.OCR,idle){calls++}
        assertTrue(registry.tasks.value.isEmpty())
        assertEquals(listOf(idle),registry.liveTasks.value)
        assertTrue(registry.dispatch(idle.id,TaskCommand.RESUME))
        assertEquals(1,calls)
        registry.clearHistory()
        assertEquals(listOf(idle),registry.liveTasks.value)
        assertTrue(registry.history.value.rows.isEmpty())
    }
    @Test fun taskPresentationDoesNotUseTerminalBarsOrRawBytes(){
        val row=TaskSnapshot(taskId(TaskOwner.DOWNLOADS,"done"),TaskKind.DOWNLOAD,TaskStatus.COMPLETE,progress=TaskProgress(1024,1024))
        assertFalse(TaskCenterPresentation.showBar(row))
        assertEquals("1,0 КБ / 1,0 КБ",TaskCenterPresentation.progressText(row))
        assertTrue(TaskCenterPresentation.showBar(row.copy(status=TaskStatus.RUNNING)))
        assertEquals(TaskKind.entries.toSet(),TaskSection.entries.flatMap{it.kinds}.toSet())
        assertEquals(TaskKind.entries.size,TaskSection.entries.sumOf{it.kinds.size})
    }
    private fun row(key: String, status: TaskStatus = TaskStatus.RUNNING, commands: Set<TaskCommand> = emptySet()) =
        TaskSnapshot(taskId(TaskOwner.DOWNLOADS, key), TaskKind.DOWNLOAD, status, commands = commands)
    @Test fun sourceReplacementDoesNotDuplicateTasks() {
        val registry = TaskRegistry()
        val first = row("1")
        registry.publish(TaskOwner.DOWNLOADS, listOf(first))
        registry.publish(TaskOwner.DOWNLOADS, listOf(first.copy(progress = TaskProgress(5, 10))))
        assertEquals(1, registry.tasks.value.size)
        assertEquals(.5f, registry.tasks.value.single().progress!!.fraction!!, 0f)
        registry.clear(TaskOwner.DOWNLOADS)
        assertTrue(registry.tasks.value.isEmpty())
    }
    @Test fun commandsRequireCurrentCapability() {
        val registry = TaskRegistry()
        var calls = 0
        val first = row("1", commands = setOf(TaskCommand.CANCEL))
        registry.publish(TaskOwner.DOWNLOADS, listOf(first)) { _, _ -> calls++ }
        assertFalse(registry.dispatch(first.id, TaskCommand.PAUSE))
        assertTrue(registry.dispatch(first.id, TaskCommand.CANCEL))
        registry.publish(TaskOwner.DOWNLOADS, listOf(first.copy(status = TaskStatus.COMPLETE, commands = emptySet())))
        assertFalse(registry.dispatch(first.id, TaskCommand.CANCEL))
        assertEquals(1, calls)
    }
    @Test fun opaqueIdsAreStableAndOwnerScoped() {
        val raw = "/private/path/image.jpg"
        assertEquals(taskId(TaskOwner.OCR, raw), taskId(TaskOwner.OCR, raw))
        assertNotEquals(taskId(TaskOwner.OCR, raw), taskId(TaskOwner.DOWNLOADS, raw))
        assertFalse(taskId(TaskOwner.OCR, raw).contains(raw))
    }
    @Test fun unknownProgressAndWaitingRemainDistinct() {
        assertNull(TaskProgress(2, null).fraction)
        assertFalse(TaskStatus.WAITING.terminal)
        assertTrue(TaskStatus.PARTIAL.terminal)
        assertTrue(runCatching { TaskProgress(11, 10) }.isFailure)
    }

    @Test fun clearingTaskHistoryKeepsActiveWorkAndDoesNotReimportOldTerminalRows() {
        val registry=TaskRegistry()
        val old=row("old",TaskStatus.COMPLETE).copy(updatedAt=System.currentTimeMillis()-1000)
        val live=row("live")
        registry.publish(TaskOwner.DOWNLOADS,listOf(old,live))
        assertEquals(2,registry.tasks.value.size)
        registry.clearHistory()
        registry.publish(TaskOwner.DOWNLOADS,listOf(old,live))
        assertEquals(listOf(live.id),registry.tasks.value.map{it.id})
        assertTrue(registry.history.value.rows.isEmpty())
    }
    @Test fun historyDoesNotRestoreExecutableCommands() {
        val registry=TaskRegistry()
        val ended=row("ended",TaskStatus.FAILED,setOf(TaskCommand.RETRY)).copy(updatedAt=System.currentTimeMillis())
        registry.publish(TaskOwner.DOWNLOADS,listOf(ended)){_,_->}
        assertTrue(registry.dispatch(ended.id,TaskCommand.RETRY))
        val saved=registry.history.value
        val restored=TaskRegistry()
        restored.restore(saved)
        assertEquals(1,restored.tasks.value.size)
        assertTrue(restored.tasks.value.single().commands.isEmpty())
        assertFalse(restored.dispatch(ended.id,TaskCommand.RETRY))
    }
    @Test fun reporterCommandsAreCheckedAgainstLatestSnapshot() {
        val registry=TaskRegistry()
        val live=row("scan",commands=setOf(TaskCommand.PAUSE))
        var count=0
        registry.record(TaskOwner.AUDIO_SCAN,live){count++}
        assertTrue(registry.dispatch(live.id,TaskCommand.PAUSE))
        registry.record(TaskOwner.AUDIO_SCAN,live.copy(status=TaskStatus.COMPLETE,commands=emptySet()))
        assertFalse(registry.dispatch(live.id,TaskCommand.PAUSE))
        assertEquals(1,count)
    }
}
