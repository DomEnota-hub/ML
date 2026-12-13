package com.domenota.medialoader.data.tasks
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.download.DownloadNetworkWait
import org.junit.Assert.*
import org.junit.Test

class DownloadTaskFeedTest {
    @Test fun sourceAndMediaAreBoundedPublicEnums(){
        val public=row("a",DownloadState.RUNNING)
        val s=DownloadTaskFeed.groups(listOf(public)).single()
        assertEquals(TaskSource.INSTAGRAM,s.source)
        assertEquals(TaskMedia.PHOTO,s.media)
        assertNull(DownloadTaskFeed.groups(listOf(public.copy(providerId="secret arbitrary provider"))).single().source)
        assertTrue(DownloadTaskFeed.groups(listOf(public.copy(isPrivate=true))).isEmpty())
        assertFalse(s.toString().contains("secret"))
    }
    private fun row(id: String, state: DownloadState, group: String? = null) =
        DownloadEntity(id,"instagram","secret.jpg",MediaType.PHOTO,state,null,100,1,
            sourceUrl="https://example.com/secret",groupId=group)
    @Test fun waitingIsNotAnErrorAndNoPrivateRowsArePublished() {
        val waiting = row("1",DownloadState.QUEUED).copy(errorMessage=DownloadNetworkWait.WIFI.marker)
        val rows = DownloadTaskFeed.groups(listOf(waiting,row("2",DownloadState.RUNNING).copy(isPrivate=true)))
        assertEquals(1, rows.size)
        assertEquals(TaskStatus.WAITING,rows.single().status)
        assertEquals(TaskWait.WIFI,rows.single().wait)
        assertEquals(0,rows.single().errors)
        assertFalse(rows.toString().contains("secret"))
    }
    @Test fun groupRetryTargetsOnlyFailedChildren() {
        val rows = listOf(row("1",DownloadState.COMPLETED,"g"),row("2",DownloadState.FAILED,"g"),row("3",DownloadState.CANCELLED,"g"))
        val group = DownloadTaskFeed.groups(rows).single()
        assertEquals(TaskStatus.PARTIAL,group.status)
        assertEquals(1L,group.files!!.done)
        assertEquals(listOf("2"),DownloadTaskFeed.commandTargets(rows,group.id,TaskCommand.RETRY))
    }
    @Test fun repeatedRowsDoNotDuplicateChildrenOrCommands() {
        val one = row("1", DownloadState.RUNNING, "g")
        val two = row("2", DownloadState.QUEUED, "g")
        val group = DownloadTaskFeed.groups(listOf(one, one, two)).single()
        assertEquals(2, group.children.size)
        assertEquals(listOf("1", "2"), DownloadTaskFeed.commandTargets(listOf(one, one, two), group.id, TaskCommand.CANCEL))
        assertEquals(1, DownloadTaskFeed.groups(listOf(one.copy(groupId = null), one.copy(groupId = null))).size)
    }
    @Test fun conflictingCopiesDoNotAuthorizeActions() {
        val one = row("1", DownloadState.RUNNING)
        val hidden = one.copy(isPrivate = true)
        assertTrue(DownloadTaskFeed.groups(listOf(one, hidden)).isEmpty())
        assertTrue(DownloadTaskFeed.commandTargets(listOf(one, hidden), taskId(TaskOwner.DOWNLOADS, "file:1"), TaskCommand.CANCEL).isEmpty())
    }
    @Test fun groupActiveCountsOnlyOneTask() {
        val group = DownloadTaskFeed.groups(listOf(row("1",DownloadState.RUNNING,"g"),row("2",DownloadState.QUEUED,"g")))
        assertEquals(1,group.count { it.active })
        assertEquals(2,group.single().children.size)
    }
}
