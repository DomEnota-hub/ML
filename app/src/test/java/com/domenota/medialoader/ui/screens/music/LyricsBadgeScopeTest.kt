package com.domenota.medialoader.ui.screens.music

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import com.domenota.medialoader.data.library.LibraryMediaRef
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class LyricsBadgeScopeTest {
    private fun row(id:String,type:MediaType=MediaType.AUDIO)=DownloadEntity(id,"device",id,type,DownloadState.COMPLETED,"content://media/$id",null,0)
    @Test fun canonicalIdWinsAliasCollisionAndBlockedOrChangedLocatorsStayUnavailable(){
        val song=row("song")
        val wrong=row("wrong")
        val ref=LibraryMediaRef(song.id,setOf(song.id,"alias","physical:song"),song,song.id)
        val wrongRef=LibraryMediaRef(wrong.id,setOf(song.id,wrong.id),wrong,wrong.id)
        fun scope(blocked:Set<String> = emptySet())=LyricsBadgeScope.build(mapOf(song.id to wrongRef,"alias" to ref),listOf(ref),blocked,1L,2L,3,4L)
        assertEquals(ref,scope().ref(song))
        assertEquals(ref,scope().ref(song.copy(id="alias")))
        assertNull(scope(setOf("physical:song")).ref(song))
        assertNull(scope(setOf("uri:${song.savedUri}")).ref(song))
        assertNull(scope(setOf(song.id)).ref(song.copy(id="alias")))
        assertNull(scope().ref(song.copy(savedUri=wrong.savedUri)))
        assertNull(scope().ref(song.copy(isPrivate=true)))
        assertNull(scope().ref(song.copy(hidden=true)))
        assertNull(scope().ref(song.copy(mediaType=MediaType.PHOTO)))
        val photo=row(song.id,MediaType.PHOTO)
        val conflicting=LibraryMediaRef(photo.id,setOf(photo.id),photo,photo.id)
        assertNull(LyricsBadgeScope.build(mapOf(song.id to ref),listOf(conflicting),emptySet(),1L,2L,3,4L).ref(song))
    }
}
