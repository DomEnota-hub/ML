package com.domenota.medialoader.data.playback

import android.net.Uri
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.DuplicatePrivacyGuard
import com.domenota.medialoader.data.library.LibraryMediaRef
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class LocalTrackLyricsTest {
    @Test fun archiveChangeRevokesBackgroundWriteEvenWhenBookmarkLeaseStillPasses()=kotlinx.coroutines.runBlocking {
        val audio=File.createTempFile("lyrics-archive-race-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/archive-race")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc){java.io.ByteArrayInputStream("Первая\nВторая".toByteArray())}
        val archive=com.domenota.medialoader.data.archive.SimpleArchiveStore(context)
        val a=access(audio)
        try {
            val store=LocalTrackLyrics(context);val base=requireNotNull(store.importDocument(a,doc){true})
            val version=requireNotNull(store.versionKey(a){true})
            val stamp=com.domenota.medialoader.data.archive.SimpleArchiveStore.revision()
            archive.archive(listOf(a.ref.item),com.domenota.medialoader.data.archive.ArchiveEntrySource.MUSIC)
            a.requireCurrent(context) // The former sheet-only admission misses this change.
            assertFalse(com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(stamp))
            assertNull(store.saveAlignment(a,version,base,listOf(LyricLine(100,"Первая"),LyricLine(900,"Вторая"))){
                com.domenota.medialoader.data.archive.SimpleArchiveStore.revisionCurrent(stamp)
            })
            assertTrue(requireNotNull(store.read(a){true}).timed.isEmpty())
        }finally{archive.restore(setOf(a.ref.item.id));audio.delete()}
    }
    @Test fun correctionStepPersistsAndKeepsPerTrackOffsetIndependent() {
        val prefs=context.getSharedPreferences("music_lyrics_ui",android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val settings=LyricsCorrectionPreferences(context)
            assertEquals(250L,settings.read())
            assertEquals(listOf(100L,250L,500L,1000L),LyricsCorrectionSteps.options)
            assertEquals(listOf("0,1 с","0,25 с","0,5 с","1 с"),LyricsCorrectionSteps.options.map(LyricsCorrectionSteps::label))
            var correction=0L
            for(step in LyricsCorrectionSteps.options) {
                settings.save(step)
                assertEquals(step,LyricsCorrectionPreferences(context).read())
                val before=correction
                correction=LyricsCorrectionSteps.adjust(correction,step,true)
                assertEquals(before+step,correction)
                assertEquals(before,LyricsCorrectionSteps.adjust(correction,step,false))
            }
            assertEquals(1850L,correction)
            settings.save(100L)
            assertEquals(1850L,correction)
            assertEquals(60_000L,LyricsCorrectionSteps.adjust(59_990L,100L,true))
            assertEquals(-60_000L,LyricsCorrectionSteps.adjust(-59_990L,100L,false))
            prefs.edit().putLong("correction_step_ms",999L).commit()
            assertEquals(250L,LyricsCorrectionPreferences(context).read())
        } finally { prefs.edit().clear().commit() }
    }
    private val context get()=RuntimeEnvironment.getApplication()
    private fun access(file:File,private:Boolean=false):AudioBookmarkAdmission {
        val uri=Uri.fromFile(file).toString()
        val id=file.name
        val item=DownloadEntity(id,"device","Track",MediaType.AUDIO,DownloadState.COMPLETED,uri,null,0).copy(isPrivate=private)
        return AudioBookmarkAdmission(LibraryMediaRef(id,PublicMediaIdentity.uriKeys(uri),item,id),DuplicatePrivacyGuard.generation(context))
    }
    @Test fun importedDocumentIsVersionScopedAndPrivacyRemovalIsTargeted()=kotlinx.coroutines.runBlocking {
        val a=File.createTempFile("lyrics-import-a-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val b=File.createTempFile("lyrics-import-b-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(4,5,6))}
        val doc=Uri.parse("content://test.lyrics/document/1")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc) {
            java.io.ByteArrayInputStream("[00:01]Test phrase".toByteArray())
        }
        try {
            val store=LocalTrackLyrics(context)
            val first=access(a)
            val second=access(b)
            assertEquals(LyricsOrigin.IMPORTED,store.importDocument(first,doc){true}?.origin)
            assertEquals(LyricsOrigin.IMPORTED,store.importDocument(second,doc){true}?.origin)
            assertEquals("Test phrase",LocalTrackLyrics(context).read(first){true}?.plain)
            assertEquals(LyricsPresence.TIMED,store.presence(first,0,0){true})
            assertNull(store.presence(first,0,0){false})
            assertNull(store.importDocument(first,doc){false})
            synchronized(DuplicatePrivacyGuard.lock) {
                LocalTrackLyrics.clearForPrivacy(context,first.ref.key,first.ref.aliases)
            }
            assertNull(store.read(first){true})
            assertEquals(LyricsPresence.NONE,store.presence(first,0,0){true})
            assertEquals(LyricsPresence.TIMED,store.presence(second,0,0){true})
            assertEquals("Test phrase",store.read(second){true}?.plain)
            b.appendBytes(byteArrayOf(7))
            assertNull(store.read(second){true})
            assertEquals(LyricsPresence.NONE,store.presence(second,0,0){true})
        } finally {
            synchronized(DuplicatePrivacyGuard.lock) {
                val first=access(a);val second=access(b)
                LocalTrackLyrics.clearForPrivacy(context,first.ref.key,first.ref.aliases)
                LocalTrackLyrics.clearForPrivacy(context,second.ref.key,second.ref.aliases)
            }
            a.delete();b.delete()
        }
    }
    @Test fun downloadedCacheRequiresSameVersionAndNeverOverwritesImport() {
        val audio=File.createTempFile("lyrics-net-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/document/network")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc) {
            java.io.ByteArrayInputStream("Imported fixture".toByteArray())
        }
        try {
            val store=LocalTrackLyrics(context)
            val admission=access(audio)
            val uri=Uri.fromFile(audio)
            val v=com.domenota.medialoader.ui.components.readWaveformSourceVersion(context,uri)
            assertTrue(v.proven)
            val key=java.security.MessageDigest.getInstance("SHA-256")
                .digest(listOf(uri.toString(),v.size.toString(),v.modified.toString()).joinToString("|").toByteArray(Charsets.UTF_8))
                .joinToString(""){"%02x".format(it.toInt() and 255)}
            val target=NetworkLyricsTarget(key,LyricsTrackSignature("Test","Artist","Album",120000))
            val value=TrackLyrics("Network fixture",emptyList(),LyricsOrigin.LRCLIB)
            assertNull(store.saveNetwork(admission,target,value){false})
            assertEquals(value,store.saveNetwork(admission,target,value){true})
            assertEquals(value,LocalTrackLyrics(context).read(admission){true})
            assertEquals(LyricsOrigin.IMPORTED,store.importDocument(admission,doc){true}?.origin)
            assertNull(store.saveNetwork(admission,target,value){true})
            assertEquals("Imported fixture",store.read(admission){true}?.plain)
            audio.appendBytes(byteArrayOf(4))
            assertNull(store.saveNetwork(admission,target,value){true})
            assertNull(store.read(admission){true})
        } finally {
            synchronized(DuplicatePrivacyGuard.lock) {
                val a=access(audio)
                LocalTrackLyrics.clearForPrivacy(context,a.ref.key,a.ref.aliases)
            }
            audio.delete()
        }
    }
    @Test fun localSidecarRequiresLivePublicSourceAndNeverWritesAudio() {
        val audio=File.createTempFile("lyrics-test-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val lrc=File(audio.parentFile,audio.nameWithoutExtension+".lrc").apply{writeText("[00:01.25]Test phrase")}
        try {
            val store=LocalTrackLyrics(context)
            val admission=access(audio)
            val result=store.read(admission){true}
            assertEquals(LyricsOrigin.SIDECAR,result?.origin)
            assertEquals(1250L,result?.timed?.single()?.atMs)
            assertNull(store.read(admission){false})
            assertNull(store.read(access(audio,true)){true})
            assertArrayEquals(byteArrayOf(1,2,3),audio.readBytes())
            audio.delete()
            assertNull(store.read(admission){true})
        } finally {audio.delete();lrc.delete()}
    }
    @Test fun explicitNetworkReplacementOverridesImportButAutomaticLookupDoesNot() {
        val audio=File.createTempFile("lyrics-replace-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/document/replacement")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc) {
            java.io.ByteArrayInputStream("Imported original".toByteArray())
        }
        try {
            val store=LocalTrackLyrics(context)
            val admission=access(audio)
            store.importDocument(admission,doc){true}
            val version=requireNotNull(store.versionKey(admission){true})
            val target=NetworkLyricsTarget(version,LyricsTrackSignature("Fixture","Artist",null,120000))
            val network=TrackLyrics("Chosen original",emptyList(),LyricsOrigin.LRCLIB)
            assertNull(store.saveNetwork(admission,target,network){true})
            assertEquals("Imported original",store.read(admission){true}?.plain)
            assertEquals(network,store.replaceNetwork(admission,target,network){true})
            assertEquals(network,LocalTrackLyrics(context).read(admission){true})
            assertNull(store.replaceNetwork(admission,target,network){false})
            audio.appendBytes(byteArrayOf(4))
            assertNull(store.replaceNetwork(admission,target,network){true})
            assertNull(store.read(access(audio)){true})
        } finally { audio.delete() }
    }

    @Test fun alignmentPreservesOriginalAndInvalidatesOnReplacementAndSourceChange()=kotlinx.coroutines.runBlocking {
        val audio=File.createTempFile("lyrics-align-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/alignment")
        var text="Первая\nВторая"
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc){java.io.ByteArrayInputStream(text.toByteArray())}
        try {
            val store=LocalTrackLyrics(context);val a=access(audio)
            val base=requireNotNull(store.importDocument(a,doc){true});val version=requireNotNull(store.versionKey(a){true})
            val timed=listOf(LyricLine(100,"Первая"),LyricLine(900,"Вторая"))
            assertNull(store.saveAlignment(a,version,base,timed){false})
            assertEquals(base.copy(timed=timed),store.saveAlignment(a,version,base,timed){true})
            assertEquals(base,LocalTrackLyrics(context).read(a){true})
            assertEquals(LyricsPresence.TIMED,store.presence(a,0,0){true})
            assertEquals(base.copy(timed=timed),LocalTrackLyrics(context).readWithExperimentalAlignment(a){true})
            assertArrayEquals(byteArrayOf(1,2,3),audio.readBytes())
            text="Другой текст";store.importDocument(a,doc){true}
            assertEquals(text,store.read(a){true}?.plain);assertTrue(store.read(a){true}!!.timed.isEmpty())
            assertNull(store.saveAlignment(a,version,base,timed){true})
            audio.appendBytes(byteArrayOf(4));assertNull(store.read(a){true})
        }finally{audio.delete()}
    }
    @Test fun alignmentRejectsMissingLinesAndPreservesExistingSyncedLyrics() {
        val audio=File.createTempFile("lyrics-align-existing-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/alignment-existing")
        var text="Первая\nВторая"
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc){java.io.ByteArrayInputStream(text.toByteArray())}
        try {
            val store=LocalTrackLyrics(context);val a=access(audio)
            val base=requireNotNull(store.importDocument(a,doc){true});val version=requireNotNull(store.versionKey(a){true})
            assertNull(store.saveAlignment(a,version,base,listOf(LyricLine(100,"Первая"))){true})
            assertEquals(base,store.read(a){true})
            text="[00:01]Готовая строка";val synced=requireNotNull(store.importDocument(a,doc){true})
            assertNull(store.saveAlignment(a,version,base,listOf(LyricLine(100,"Первая"),LyricLine(200,"Вторая"))){true})
            assertEquals(synced,store.read(a){true})
            synchronized(DuplicatePrivacyGuard.lock){LocalTrackLyrics.clearForPrivacy(context,a.ref.key,a.ref.aliases)}
            assertNull(store.read(a){true})
        }finally{audio.delete()}
    }
    @Test fun textEditsKeepOriginalAndTimesAndRejectStaleOrRevokedWrites() {
        val audio=File.createTempFile("lyrics-edits-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/edits")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc){java.io.ByteArrayInputStream("[00:01]Incorrect\n[00:02]Incorrect".toByteArray())}
        try {
            val a=access(audio);val store=LocalTrackLyrics(context)
            val base=requireNotNull(store.importDocument(a,doc){true});val version=requireNotNull(store.versionKey(a){true})
            val corrected=requireNotNull(store.editText(a,version,base,mapOf(1 to "Correct")){true})
            assertEquals(listOf(1000L,2000L),corrected.timed.map{it.atMs})
            assertEquals(listOf("Incorrect","Correct"),corrected.timed.map{it.text})
            assertEquals("Incorrect\nCorrect",corrected.plain)
            assertEquals(base,store.readOriginal(a){true})
            assertEquals(corrected,LocalTrackLyrics(context).read(a){true})
            assertNull(store.editText(a,version,base,mapOf(0 to "Stale")){true})
            assertNull(store.editText(a,version,corrected,mapOf(0 to "Revoked")){false})
            assertNull(store.editText(a,version,corrected,mapOf(0 to "Invalid\nrow")){true})
            assertNull(store.importDocument(a,doc){true})
            assertEquals(base,store.editText(a,version,corrected,null){true})
            assertEquals(base,store.read(a){true})
            assertArrayEquals(byteArrayOf(1,2,3),audio.readBytes())
            audio.appendBytes(byteArrayOf(4));assertNull(store.editText(a,version,base,mapOf(0 to "Changed")){true})
        }finally{audio.delete()}
    }
    @Test fun plainCorrectionInvalidatesOnlyGeneratedTimingAndIsRemovedByPrivacy() {
        val audio=File.createTempFile("lyrics-edits-plain-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val doc=Uri.parse("content://test.lyrics/edits-plain")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(doc){java.io.ByteArrayInputStream("One\nTwo".toByteArray())}
        try {
            val a=access(audio);val store=LocalTrackLyrics(context)
            val base=requireNotNull(store.importDocument(a,doc){true});val version=requireNotNull(store.versionKey(a){true})
            assertNotNull(store.saveAlignment(a,version,base,listOf(LyricLine(100,"One"),LyricLine(200,"Two"))){true})
            val corrected=requireNotNull(store.editText(a,version,base,mapOf(0 to "First")){true})
            assertEquals("First\nTwo",corrected.plain)
            assertEquals(corrected,store.readWithExperimentalAlignment(a){true})
            assertNull(store.saveAlignment(a,version,base,listOf(LyricLine(100,"One"),LyricLine(200,"Two"))){true})
            synchronized(DuplicatePrivacyGuard.lock){LocalTrackLyrics.clearForPrivacy(context,a.ref.key,a.ref.aliases)}
            assertNull(store.read(a){true})
        }finally{audio.delete()}
    }

    @Test fun manualPlainInsertionIsLiteralPreferredAndNeverOverwritesExistingText() {
        val audio=File.createTempFile("lyrics-manual-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val a=access(audio);val store=LocalTrackLyrics(context)
        try {
            val version=requireNotNull(store.versionKey(a){true})
            val raw="[00:01]Literal line\r\n\r\nSecond line"
            assertNull(store.savePlainText(a,version," "){true})
            assertNull(store.savePlainText(a,version,"bad\u0000text"){true})
            assertNull(store.savePlainText(a,version,"Revoked"){false})
            val saved=requireNotNull(store.savePlainText(a,version,raw){true})
            assertEquals(LyricsOrigin.IMPORTED,saved.origin)
            assertEquals("[00:01]Literal line\n\nSecond line",saved.plain)
            assertTrue(saved.timed.isEmpty())
            assertEquals(saved,LocalTrackLyrics(context).read(a){true})
            assertNull(store.savePlainText(a,version,"Replacement"){true})
            val network=NetworkLyricsTarget(version,LyricsTrackSignature("Track","Artist",null,120000))
            assertNull(store.saveNetwork(a,network,TrackLyrics("Network",emptyList(),LyricsOrigin.LRCLIB)){true})
            assertEquals(saved,store.read(a){true})
            val timed=listOf(LyricLine(100,"[00:01]Literal line"),LyricLine(1000,"Second line"))
            assertEquals(timed,store.saveAlignment(a,version,saved,timed){true}?.timed)
            assertEquals(saved,store.read(a){true})
            audio.appendBytes(byteArrayOf(7))
            assertNull(store.savePlainText(a,version,"Stale"){true})
            assertNull(store.read(a){true})
        }finally{
            synchronized(DuplicatePrivacyGuard.lock){LocalTrackLyrics.clearForPrivacy(context,a.ref.key,a.ref.aliases)}
            audio.delete()
        }
    }
    @Test fun manualPlainInsertionCannotReplaceSidecarOrPrivateSource() {
        val audio=File.createTempFile("lyrics-manual-sidecar-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val sidecar=File(audio.parentFile,audio.nameWithoutExtension+".lrc").apply{writeText("[00:01]Local original")}
        val a=access(audio);val store=LocalTrackLyrics(context)
        try {
            val version=requireNotNull(store.versionKey(a){true})
            assertEquals(LyricsOrigin.SIDECAR,store.read(a){true}?.origin)
            assertNull(store.savePlainText(a,version,"Manual replacement"){true})
            assertEquals("[00:01]Local original",sidecar.readText())
            assertNull(store.savePlainText(access(audio,private=true),version,"Private"){true})
            assertEquals("Local original",store.read(a){true}?.plain)
        }finally{sidecar.delete();audio.delete()}
    }


    @Test fun manualIntervalsPersistSeparatelyAndAiCannotOverwriteThem()=kotlinx.coroutines.runBlocking {
        val audio=File.createTempFile("lyrics-intervals-",".mp3",context.cacheDir).apply{writeBytes(byteArrayOf(1,2,3))}
        val a=access(audio)
        try{
            val store=LocalTrackLyrics(context);val v=requireNotNull(store.versionKey(a){true})
            val base=requireNotNull(store.savePlainText(a,v,"Первая\nВторая"){true})
            val manual=listOf(LyricTimingRow("Первая",100,900,LyricTimingStatus.MANUAL),LyricTimingRow("Вторая"))
            assertTrue(store.saveManualTiming(a,v,base,null,manual,5000){true})
            assertEquals(manual,LocalTrackLyrics(context).readManualTiming(a,base){true})
            assertEquals(base,store.read(a){true})
            assertFalse(store.saveManualTiming(a,v,base,null,null,5000){true})
            assertFalse(store.saveManualTiming(a,v,base,manual,null,5000){false})
            val ai=listOf(LyricTimingRow("Первая",200,800,LyricTimingStatus.AI),LyricTimingRow("Вторая",2000,3000,LyricTimingStatus.DRAFT))
            assertTrue(store.saveAiIntervals(a,v,base,ai){true})
            assertEquals(manual,store.readManualTiming(a,base){true})
            assertEquals(ai,store.readWithExperimentalAlignment(a){true}?.timingRows)
            assertEquals(LyricsPresence.TIMED,store.presence(a,0,0){true})
            val reopened=LocalTrackLyrics(context)
            val preview=LyricTiming.playback(base,reopened.readManualTiming(a,base){true},
                reopened.readWithExperimentalAlignment(a){true},5000,true)
            assertTrue(preview.includeDrafts);assertTrue(preview.hasTiming)
            assertEquals(manual[0],preview.lyrics.timingRows?.get(0))
            assertEquals(1,preview.lyrics.active(2500,includeDrafts=preview.includeDrafts))
            assertEquals(2000L,preview.lyrics.seek(1,0,5000,includeDrafts=preview.includeDrafts))
            assertEquals(manual,reopened.readManualTiming(a,base){true})
            val merged=LyricTiming.merge(manual,ai,5000)
            assertEquals(manual[0],merged[0]);assertEquals(ai[1],merged[1])
            assertTrue(store.saveManualTiming(a,v,base,manual,null,5000){true})
            assertNull(store.readManualTiming(a,base){true})
            assertEquals(ai,store.readWithExperimentalAlignment(a){true}?.timingRows)
        }finally{audio.delete()}
    }
}
