package com.domenota.medialoader.data.playback

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioQueuePlaybackTest {
    @Test fun manualSkipRecoversStoppedQueueWithoutChangingPlayIntentOrOrder() {
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"),item("b"),item("c")))
            player.playWhenReady=true;player.stop()
            assertEquals(androidx.media3.common.Player.STATE_IDLE,player.playbackState)
            assertTrue(AudioQueuePlayback.step(player,true))
            assertEquals("b",player.currentMediaItem?.mediaId)
            assertNotEquals(androidx.media3.common.Player.STATE_IDLE,player.playbackState)
            assertTrue(player.playWhenReady)
            player.pause();player.stop()
            assertTrue(AudioQueuePlayback.step(player,false))
            assertEquals("a",player.currentMediaItem?.mediaId)
            assertFalse(player.playWhenReady)
            assertEquals(listOf("a","b","c"),(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
        }finally{player.release()}
    }
    private fun item(id: String, private: Boolean = false) = MediaItem.Builder().setMediaId(id).setUri("file:///missing-$id.mp3")
        .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply { putBoolean("private_media", private) }).build()).build()
    @Test fun playlistSnapshotRespectsManualOrderAndDoesNotChangePlayback() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b"), item("c")))
            player.seekTo(1, 4567)
            player.pause()
            AudioQueuePlayback.move(player, 2, 0)
            player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            assertEquals(listOf("c", "a", "b"), AudioQueuePlayback.playlistSnapshot(player).map { it.mediaId })
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertEquals(4567L, player.currentPosition)
            assertFalse(player.playWhenReady)
        } finally { player.release() }
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playlistSnapshotRespectsShuffleTraversalAndRejectsPrivateQueue() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b"), item("c")))
            player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(intArrayOf(2,0,1), 1L))
            player.shuffleModeEnabled = true
            player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
            assertEquals(listOf("c", "a", "b"), AudioQueuePlayback.playlistSnapshot(player).map { it.mediaId })
            player.setMediaItems(listOf(item("a"), item("secret", true)))
            assertTrue(runCatching { AudioQueuePlayback.playlistSnapshot(player) }.isFailure)
            player.clearMediaItems()
            assertTrue(runCatching { AudioQueuePlayback.playlistSnapshot(player) }.isFailure)
        } finally { player.release() }
    }
    @Test fun explicitResumeRestoresIndexAndPositionWithoutToggling() {
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            val session=ResumeQueueSession("saved","p",listOf(setOf("app:a"),setOf("app:b")),1,1234,8000,false,0,1f,100)
            player.setMediaItems(listOf(item("other")))
            assertTrue(AudioQueuePlayback.resume(player,listOf(item("a"),item("b")),1,session,1234))
            assertEquals(listOf("a","b"),(0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals("b",player.currentMediaItem?.mediaId);assertEquals(1234L,player.currentPosition)
            assertTrue(player.playWhenReady)
            assertFalse(AudioQueuePlayback.resume(player,listOf(item("secret",true)),0,session,0))
            assertEquals("b",player.currentMediaItem?.mediaId)
        } finally{player.release()}
    }
    @Test fun explicitAutomaticPlaylistReplacesQueueEvenForCurrentFirstTrack() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"),item("old")))
            player.seekTo(0,4567)
            player.pause()
            assertTrue(AudioQueuePlayback.startSelection(player,listOf(item("a"),item("new"),item("secret",true)),false))
            assertEquals(listOf("a","new"),(0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals(0L,player.currentPosition)
            assertTrue(player.playWhenReady)
            assertFalse(player.shuffleModeEnabled)
            assertFalse(AudioQueuePlayback.startSelection(player,listOf(item("secret",true)),true))
            assertEquals(2,player.mediaItemCount)
        } finally { player.release() }
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playlistShuffleStartsAtTraversalHeadAndResetPreservesPosition() {
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            val items=listOf("a","b","c").map { id ->
                item(id).buildUpon().setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply {
                    putString(AudioPlaybackMetadata.PLAYLIST_ID,"p")
                }).build()).build()
            }
            assertTrue(AudioQueuePlayback.startSelection(player,items,true,startAtShuffleHead=true))
            assertEquals(items.map{it.mediaId},(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            assertEquals(player.currentTimeline.getFirstWindowIndex(true),player.currentMediaItemIndex)
            val current=player.currentMediaItem?.mediaId
            player.seekTo(player.currentMediaItemIndex,1234L);player.pause()
            assertFalse(AudioQueuePlayback.resetPlaylistShuffle(player,"other"))
            assertTrue(player.shuffleModeEnabled)
            assertTrue(AudioQueuePlayback.resetPlaylistShuffle(player,"p"))
            assertFalse(player.shuffleModeEnabled)
            assertEquals(current,player.currentMediaItem?.mediaId)
            assertEquals(1234L,player.currentPosition)
            assertFalse(player.playWhenReady)
            assertEquals(items.map{it.mediaId},(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            val target=items.reversed().map{it.mediaId to requireNotNull(it.localConfiguration).uri.toString()}
            assertTrue(AudioQueuePlayback.reorderSource(player,"playlist:other",target))
            assertEquals(items.map{it.mediaId},(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            assertFalse(AudioQueuePlayback.reorderSource(player,"playlist:p",target.dropLast(1)))
            assertTrue(AudioQueuePlayback.reorderSource(player,"playlist:p",target))
            assertEquals(target.map{it.first},(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            assertEquals(current,player.currentMediaItem?.mediaId)
            assertEquals(1234L,player.currentPosition)
            assertFalse(player.playWhenReady)
            player.playWhenReady=true
            assertTrue(AudioQueuePlayback.reorderSource(player,"playlist:p",target.reversed()))
            assertEquals(current,player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
        } finally {player.release()}
    }
    @Test fun collectionTrackStartsAtSelectedIndexWithoutReorderingOrToggling(){
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try{
            player.setMediaItems(listOf(item("b"),item("old")))
            player.seekTo(0,1234);player.pause()
            assertTrue(AudioQueuePlayback.startSelection(player,listOf(item("a"),item("b"),item("c")),false,"b"))
            assertEquals(listOf("a","b","c"),(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            assertEquals(1,player.currentMediaItemIndex)
            assertEquals(0L,player.currentPosition)
            assertTrue(player.playWhenReady)
            assertFalse(AudioQueuePlayback.startSelection(player,listOf(item("a")),false,"missing"))
            assertEquals("b",player.currentMediaItem?.mediaId)
        }finally{player.release()}
    }
    @Test fun ordinaryOpenAndPreviewPreserveNativeShuffleAcrossOrderedSources() {
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            fun source(id:String,key:String,value:String)=item(id).buildUpon().setMediaMetadata(
                MediaMetadata.Builder().setExtras(Bundle().apply{putString(key,value)}).build()).build()
            val playlist=listOf("p1","p2","p3").map{source(it,AudioPlaybackMetadata.PLAYLIST_ID,"p")}
            val folder=listOf("f1","f2","f3").map{source(it,AudioPlaybackMetadata.RESUME_CONTEXT,"folder:f")}
            player.setMediaItems(playlist)
            player.shuffleModeEnabled=true
            assertTrue(AudioQueuePlayback.open(player,playlist,"p2"))
            assertTrue(player.shuffleModeEnabled)
            assertEquals("p2",player.currentMediaItem?.mediaId)
            assertTrue(AudioQueuePlayback.preview(player,folder,"f2"))
            assertTrue(player.shuffleModeEnabled)
            assertEquals("f2",player.currentMediaItem?.mediaId)
            assertEquals(folder.map{it.mediaId},(0 until player.mediaItemCount).map{player.getMediaItemAt(it).mediaId})
            assertTrue(AudioQueuePlayback.open(player,playlist,"p3"))
            assertTrue(player.shuffleModeEnabled)
            assertTrue(AudioQueuePlayback.resetPlaylistShuffle(player,"p"))
            assertFalse(player.shuffleModeEnabled)
            assertEquals("p3",player.currentMediaItem?.mediaId)
            assertTrue(AudioQueuePlayback.preview(player,folder,"f1"))
            assertFalse(player.shuffleModeEnabled)
        } finally {player.release()}
    }

    @Test fun previewOfCurrentTrackTogglesWithoutReplacingQueueOrPosition() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b")))
            player.seekTo(1, 1234)
            player.pause()
            assertTrue(AudioQueuePlayback.preview(player, listOf(item("b"), item("a")), "b"))
            assertEquals(listOf("a", "b"), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals(1234L, player.currentPosition)
            assertTrue(player.playWhenReady)
            AudioQueuePlayback.preview(player, listOf(item("a")), "b")
            assertTrue(player.playWhenReady)
            AudioQueuePlayback.preview(player, listOf(item("b")), "b")
            assertFalse(player.playWhenReady)
        } finally { player.release() }
    }
    @Test fun differentTrackStartsAnOrderedPublicQueueAndRejectsPrivateSelection() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            assertTrue(AudioQueuePlayback.preview(player, listOf(item("phone"), item("private", true), item("download")), "download"))
            assertEquals(2, player.mediaItemCount)
            assertEquals("download", player.currentMediaItem?.mediaId)
            assertEquals(0L, player.currentPosition)
            assertFalse(AudioQueuePlayback.preview(player, listOf(item("private", true)), "private"))
            assertEquals("download", player.currentMediaItem?.mediaId)
        } finally { player.release() }
    }

    @Test fun samePhysicalTrackThroughOldPhoneAliasDoesNotRestart() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("phone:audio:42")))
            player.seekTo(1234)
            player.pause()
            val metadata = MediaMetadata.Builder().setExtras(Bundle().apply {
                putStringArrayList(PublicMediaIdentity.EXTRA_KEYS, arrayListOf("phone:audio:42"))
            }).build()
            val download = item("download").buildUpon().setMediaMetadata(metadata).build()
            assertTrue(AudioQueuePlayback.preview(player, listOf(download), "download"))
            assertEquals("phone:audio:42", player.currentMediaItem?.mediaId)
            assertEquals(1234L, player.currentPosition)
            assertTrue(player.playWhenReady)
        } finally { player.release() }
    }

    @Test fun openingCurrentTrackKeepsPausePositionAndTheServiceQueue() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b")))
            player.seekTo(1, 4567)
            player.pause()
            assertTrue(AudioQueuePlayback.open(player, listOf(item("b")), "b"))
            assertEquals(2, player.mediaItemCount)
            assertEquals(4567L, player.currentPosition)
            assertFalse(player.playWhenReady)
        } finally { player.release() }
    }

    @Test fun sharedPhysicalIdentityKeepsCurrentTrackEvenWhenRawAliasIsNoLongerListed() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        fun identified(id: String) = item(id).buildUpon().setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply {
            putStringArrayList(PublicMediaIdentity.EXTRA_KEYS, arrayListOf("media:external:42"))
        }).build()).build()
        try {
            player.setMediaItems(listOf(identified("phone:audio:42")))
            player.seekTo(4567)
            player.pause()
            assertTrue(AudioQueuePlayback.open(player, listOf(identified("download")), "download"))
            assertEquals("phone:audio:42", player.currentMediaItem?.mediaId)
            assertEquals(4567L, player.currentPosition)
            assertFalse(player.playWhenReady)
        } finally { player.release() }
    }

    @Test fun publicPlayerDoesNotExposePrivateSessionMetadata() {
        assertNull(AudioPlaybackMetadata.publicRow(item("secret", true), emptyList()))
        val public = AudioPlaybackMetadata.publicRow(item("public"), emptyList())!!
        assertEquals("public", public.id)
        assertFalse(public.isPrivate)
        assertEquals("file:///missing-public.mp3", public.savedUri)
    }
    @Test fun editingOtherEntriesKeepsCurrentTrackPositionAndPlayIntent() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b"), item("c")))
            player.seekTo(1, 4321)
            player.playWhenReady = true
            assertTrue(AudioQueuePlayback.move(player, 2, 0))
            assertTrue(AudioQueuePlayback.remove(player, 1))
            assertEquals(listOf("c", "b"), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertEquals(4321L, player.currentPosition)
            assertTrue(player.playWhenReady)
            assertFalse(AudioQueuePlayback.move(player, -1, 0))
            assertFalse(AudioQueuePlayback.remove(player, 10))
        } finally { player.release() }
    }
    @Test fun nextAndAppendDoNotRestartCurrentTrackOrDuplicateExistingEntry() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b"), item("c")))
            player.seekTo(1, 4567)
            player.pause()
            assertTrue(AudioQueuePlayback.enqueue(player, item("d"), next = true))
            assertEquals(listOf("a", "b", "d", "c"), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertTrue(AudioQueuePlayback.enqueue(player, item("a"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("c"), next = false))
            assertEquals(listOf("b", "d", "a", "c"), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertEquals(4567L, player.currentPosition)
            assertFalse(player.playWhenReady)
            assertFalse(AudioQueuePlayback.enqueue(player, item("secret", true), next = false))
            assertEquals(4, player.mediaItemCount)
        } finally { player.release() }
    }
    @Test fun multiplePlayNextRequestsKeepRequestOrder() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("now"), item("original-next")))
            assertTrue(AudioQueuePlayback.enqueue(player, item("first"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("second"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("third"), next = true))
            assertEquals(listOf("now", "first", "second", "third", "original-next"),
                (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })

            // Native shuffle is deliberately different from the physical list.
            player.setMediaItems(listOf(item("a"), item("b"), item("c"), item("d"), item("e")))
            val servicePlayer = MusicPreviousPlayer(player)
            assertNull(servicePlayer.enqueueShuffledNext(item("c"), null))
            player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(intArrayOf(3, 1, 4, 0, 2), 1L))
            player.shuffleModeEnabled = true
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.seekTo(1, 4567L)
            player.playWhenReady = true
            assertEquals(true, servicePlayer.enqueueShuffledNext(item("c"), null))
            assertTrue(AudioQueuePlayback.enqueue(player, item("d"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("new"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("c"), next = true))
            assertTrue(AudioQueuePlayback.enqueue(player, item("b"), next = true))
            assertFalse(AudioQueuePlayback.enqueue(player, item("secret", true), next = true))
            assertEquals(listOf("a", "b", "c", "d", "e", "new"),
                (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
            assertEquals(listOf("b", "c", "d", "new", "e", "a"),
                AudioQueuePlayback.playlistSnapshot(player).map { it.mediaId })
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertEquals(4567L, player.currentPosition)
            assertTrue(player.playWhenReady)
            assertTrue(player.shuffleModeEnabled)
            assertEquals("c", player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
            player.seekToNextMediaItem()
            assertEquals("c", player.currentMediaItem?.mediaId)
            assertEquals("d", player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
            assertTrue(AudioQueuePlayback.enqueue(player, item("a"), next = true))
            assertEquals("a", player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
        } finally { player.release() }
    }

    @Test fun removingCurrentEntryAdvancesWithoutPausingTheQueue() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b"), item("c")))
            player.seekTo(1, 1234)
            player.playWhenReady = true
            assertTrue(AudioQueuePlayback.remove(player, 1))
            assertEquals("c", player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
        } finally { player.release() }
    }

    @Test fun playPreparesAnIdleOrStoppedQueueWithoutResettingSelectedTrack() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a"), item("b")))
            player.seekTo(1, 1234)
            player.stop()
            assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
            AudioQueuePlayback.toggle(player)
            assertNotEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
            assertTrue(player.playWhenReady)
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertEquals(1234L, player.currentPosition)
        } finally { player.release() }
    }
    @Test fun openingAnotherTrackSelectsItBeforeTheViewerSubscribesToSessionState() {
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            player.setMediaItems(listOf(item("a")))
            assertTrue(AudioQueuePlayback.open(player, listOf(item("a"), item("b")), "b"))
            assertEquals("b", player.currentMediaItem?.mediaId)
            assertTrue(player.playWhenReady)
            assertNotEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        } finally { player.release() }
    }

    @Test fun savedQueueResumePreservesDuplicateOccurrencesAndTheirSelectedIndex() {
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try {
            val session=ResumeQueueSession("saved",null,listOf(setOf("app:a"),setOf("app:a"),setOf("app:b")),1,1234,8000,true,2,1.5f,100)
            assertTrue(AudioQueuePlayback.resume(player,listOf(item("a"),item("a"),item("b")),1,session,1234))
            assertEquals(listOf("a","a","b"),(0 until player.mediaItemCount).map {player.getMediaItemAt(it).mediaId})
            assertEquals(1,player.currentMediaItemIndex);assertEquals(1234L,player.currentPosition)
            assertTrue(player.shuffleModeEnabled);assertEquals(2,player.repeatMode)
            assertEquals(1.5f,player.playbackParameters.speed,.001f)
        } finally {player.release()}
    }

    @Test fun sameOrderedSelectionSeeksWithoutReplacingTimeline(){
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try{
            val queue=listOf(item("a"),item("b"),item("c"))
            player.setMediaItems(queue);player.prepare()
            val timeline=player.currentTimeline
            assertTrue(AudioQueuePlayback.startSelection(player,queue,false,"c"))
            assertSame(timeline,player.currentTimeline)
            assertEquals(2,player.currentMediaItemIndex);assertEquals(3,player.mediaItemCount)
            assertTrue(player.playWhenReady)
            val changed=queue.toMutableList().apply{this[1]=item("new")}
            assertTrue(AudioQueuePlayback.startSelection(player,changed,false,"c"))
            assertEquals("new",player.getMediaItemAt(1).mediaId)
        }finally{player.release()}
    }
    @Test fun queueReuseRequiresExactUriContextAndOrder(){
        val first=item("a")
        assertTrue(AudioQueuePlayback.sameQueueItem(first,item("a")))
        assertFalse(AudioQueuePlayback.sameQueueItem(first,first.buildUpon().setUri("file:///changed.mp3").build()))
        val changed=first.buildUpon().setMediaMetadata(first.mediaMetadata.buildUpon().setExtras(Bundle().apply{
            putBoolean("private_media",false);putString(AudioPlaybackMetadata.RESUME_CONTEXT,"another")
        }).build()).build()
        assertFalse(AudioQueuePlayback.sameQueueItem(first,changed))
        val player=ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build()
        try{player.setMediaItems(listOf(first,item("b")));assertFalse(AudioQueuePlayback.sameOrderedQueue(player,listOf(item("b"),first)))}finally{player.release()}
    }
}
