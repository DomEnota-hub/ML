package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class GalleryOcrIndexTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val epoch get() = DuplicatePrivacyGuard.generation(context)
    private fun ref(id: String, type: MediaType = MediaType.PHOTO, stat: String = "file-stat:$id") =
        LibraryMediaRef(id,setOf(stat),DownloadEntity(id,"device","$id.jpg",type,DownloadState.COMPLETED,
            "content://test/$id",100L,100L),id)
    private fun catalog(vararg refs: LibraryMediaRef) = GalleryOcrCatalog(refs.toList(),emptyMap(),emptySet())
    private fun index() = GalleryOcrIndex(context,"ocr-test-" + UUID.randomUUID() + ".db")

    @Test fun unrelatedMusicChangesDoNotInvalidatePhotoInputs() {
        val a=ref("a"); val audio=ref("song",MediaType.AUDIO)
        val original=GalleryOcrPolicy.photoInputs(listOf(a,audio),mapOf("content://test/a" to "v1","content://test/song" to "v1"))
        assertEquals(original,GalleryOcrPolicy.photoInputs(listOf(a,audio.copy(item=audio.item.copy(originalName="changed"))),
            mapOf("content://test/a" to "v1","content://test/song" to "v2")))
        assertNotEquals(original,GalleryOcrPolicy.photoInputs(listOf(a,audio),mapOf("content://test/a" to "v2")))
    }
    @Test fun workKeyIgnoresPresentationAndOrderButNotIdentityOrAccess() {
        val a=ref("a"); val b=ref("b")
        val key=GalleryOcrPolicy.workKey(listOf(a,b),emptyMap())
        assertEquals(key,GalleryOcrPolicy.workKey(listOf(b,a.copy(item=a.item.copy(originalName="renamed title"))),emptyMap()))
        assertNotEquals(key,GalleryOcrPolicy.workKey(listOf(a,b,b),emptyMap()))
        assertNotEquals(key,GalleryOcrPolicy.workKey(listOf(a,b.copy(item=b.item.copy(hidden=true))),emptyMap()))
        assertNotEquals(key,GalleryOcrPolicy.workKey(listOf(a,b.copy(aliases=setOf("file-stat:changed"))),emptyMap()))
        assertNotEquals(key,GalleryOcrPolicy.workKey(listOf(a,b),mapOf("content://test/a" to "changed")))
    }
    @Test fun preparedInputsKeepPhotoIdentityAcrossUnrelatedRefreshes() {
        val a=ref("a"); val b=ref("b"); val audio=ref("song",MediaType.AUDIO)
        val first=GalleryOcrPolicy.prepareInputs(listOf(a,audio,b),mapOf("content://test/a" to "v1","content://test/song" to "v1"))
        val reordered=GalleryOcrPolicy.prepareInputs(listOf(b,a.copy(item=a.item.copy(originalName="renamed")),audio),
            mapOf("content://test/a" to "v1","content://test/song" to "v2"))
        assertEquals(listOf(a,b),first.photos)
        assertEquals(mapOf("content://test/a" to "v1"),first.fingerprints)
        assertTrue(first.sameContent(reordered))
        assertFalse(first.sameContent(GalleryOcrPolicy.prepareInputs(listOf(a,b),mapOf("content://test/a" to "v2"))))
        assertFalse(first.sameContent(GalleryOcrPolicy.prepareInputs(listOf(a,b.copy(item=b.item.copy(hidden=true))),first.fingerprints)))
        assertFalse(first.sameContent(GalleryOcrPolicy.prepareInputs(listOf(a),first.fingerprints)))
        assertFalse(first.sameContent(GalleryOcrPolicy.prepareInputs(listOf(a,b,b),first.fingerprints)))
    }
    @Test fun retryBudgetIsBoundedAndScopedToSourceVersion() {
        val initial=catalog(ref("a"),ref("b"))
        val a=initial.candidates.first()
        val budget=OcrRetryBudget()
        budget.record(a,OcrFailureReason.READ)
        assertTrue(budget.canTry(a))
        budget.record(a,OcrFailureReason.VALIDATION)
        budget.retain(initial)
        assertFalse(budget.canTry(a))
        assertEquals(mapOf(OcrFailureReason.VALIDATION to 1),budget.counts())
        val changed=catalog(ref("a",stat="file-stat:changed"),ref("b"))
        budget.retain(changed)
        assertTrue(budget.canTry(changed.candidates.first()))
        assertTrue(budget.counts().isEmpty())
        budget.record(a,OcrFailureReason.READ)
        budget.clear(a.key)
        assertTrue(budget.counts().isEmpty())
        budget.record(a,OcrFailureReason.READ)
        budget.reset()
        assertTrue(budget.counts().isEmpty())
    }
    @Test fun checkpointSurvivesReopeningAndEmptyRecognitionCounts() = runBlocking {
        val a = ref("a"); val b = ref("b")
        val catalog = catalog(a,b)
        val name = "ocr-test-" + UUID.randomUUID() + ".db"
        val store = GalleryOcrIndex(context,name)
        val candidates = catalog.candidates
        assertEquals(1,store.recordReadFailure(candidates[0],epoch){true})
        assertEquals(2,GalleryOcrIndex(context,name).recordReadFailure(candidates[0],epoch){true})
        val restored=GalleryOcrIndex(context,name).readFailures(catalog,epoch,{true})
        assertEquals(mapOf(candidates[0].key to 2),restored)
        // Temporary absence (e.g. filtered scope) must not reset an exact receipt.
        assertTrue(store.readFailures(catalog(b),epoch,{true}).isEmpty())
        assertEquals(restored,GalleryOcrIndex(context,name).readFailures(catalog,epoch,{true}))
        val budget=OcrRetryBudget()
        budget.restoreReadFailure(candidates[0],restored.getValue(candidates[0].key))
        assertFalse(budget.canTry(candidates[0]))
        val changed=catalog(ref("a",stat="file-stat:changed"),b)
        assertTrue(store.readFailures(changed,epoch,{true}).isEmpty())
        assertEquals(1,store.recordReadFailure(changed.candidates.first(),epoch){true})
        assertTrue(store.readFailures(catalog,epoch,{true},reset=true).isEmpty())
        assertEquals(1,store.recordReadFailure(candidates[0],epoch){true})
        assertEquals(2,store.checkpoint(listOf(candidates[0] to "ПрИвЕт\nWORLD", candidates[1] to ""),epoch){true}.size)
        val reopened = GalleryOcrIndex(context,name)
        assertTrue(reopened.readFailures(catalog,epoch,{true}).isEmpty())
        assertEquals(candidates.map{it.key}.toSet(),reopened.reconcile(catalog,epoch){true})
        assertEquals(listOf(a),reopened.search(catalog,"привет world",epoch){true}.map{it.ref})
        assertTrue(reopened.search(catalog,"нет",epoch){true}.isEmpty())
    }

    @Test fun changedVersionCannotMatchAndReconcileKeepsUnchangedRows() = runBlocking {
        val a=ref("a"); val b=ref("b")
        val initial=catalog(a,b); val store=index()
        store.checkpoint(initial.candidates.map{it to "Поезд"},epoch){true}
        val changed=catalog(ref("a",stat="file-stat:changed"),b)
        assertEquals(listOf(b),store.search(changed,"поезд",epoch){true}.map{it.ref})
        assertEquals(setOf(changed.candidates.single{it.ref==b}.key),store.reconcile(changed,epoch){true})
        assertTrue(store.search(catalog(a),"поезд",epoch){true}.isEmpty())
    }

    @Test fun onlyProvenPublicPhotosAndUnambiguousIdsEnterCatalog() {
        val a=ref("a")
        val hidden=ref("hidden").let{it.copy(item=it.item.copy(hidden=true))}
        val private=ref("private").let{it.copy(item=it.item.copy(isPrivate=true))}
        val audio=ref("audio",MediaType.AUDIO)
        val noIdentity=ref("unknown").copy(aliases=emptySet())
        val blocked=ref("blocked")
        val conflict=a.copy(item=a.item.copy(savedUri="content://test/other"))
        val catalog=GalleryOcrCatalog(listOf(a,conflict,hidden,private,audio,noIdentity,blocked),emptyMap(),setOf(blocked.key))
        assertTrue(catalog.candidates.isEmpty())
        assertEquals(3,catalog.unverified)
    }

    @Test fun staleGuardCannotReadOrWriteAndPruneRemovesDeniedRecord() = runBlocking {
        val a=ref("a"); val all=catalog(a); val store=index()
        store.checkpoint(all.candidates.map{it to "secret"},epoch){true}
        assertTrue(runCatching{store.search(all,"secret",epoch+1){true}}.isFailure)
        assertTrue(runCatching{store.checkpoint(all.candidates.map{it to "changed"},epoch){false}}.isFailure)
        val denied=GalleryOcrCatalog(listOf(a),emptyMap(),setOf(a.key))
        assertTrue(store.search(denied,"secret",epoch){true}.isEmpty())
        assertTrue(store.reconcile(denied,epoch){true}.isEmpty())
        assertTrue(store.search(all,"secret",epoch){true}.isEmpty())
    }

    @Test fun privateMovePurgeRemovesPersistentIndexBeforeReuse() = runBlocking {
        val a=ref("a"); val all=catalog(a); val store=GalleryOcrIndex(context)
        store.checkpoint(all.candidates.map{it to "private"},epoch){true}
        synchronized(DuplicatePrivacyGuard.lock) { GalleryOcrIndex.clearForPrivacy(context) }
        assertFalse(store.exists())
        assertTrue(store.search(all,"private",epoch){true}.isEmpty())
    }
    @Test fun privateMoveRetainsUnrelatedOcrAndPurgesEveryPhysicalAlias() = runBlocking {
        val moving=ref("moving",stat="file-stat:1:101:100:1")
        val alias=ref("alias",stat="file-stat:1:101:200:2")
        val other=ref("other",stat="file-stat:1:102:100:1")
        val providerOnly=ref("unproven").let { it.copy(
            key="provider", aliases=setOf("uri:content://media/external/images/media/7"),
            item=it.item.copy(savedUri="content://media/external/images/media/7")) }
        val all=GalleryOcrCatalog(listOf(moving,alias,other,providerOnly),
            mapOf(requireNotNull(providerOnly.item.savedUri) to (List(10){"metadata"}+listOf("1","2")).joinToString("\u0000")),emptySet())
        assertEquals(4,all.candidates.size)
        val store=GalleryOcrIndex(context)
        store.checkpoint(all.candidates.map{it to "recognized"},epoch){true}
        all.candidates.forEach {
            store.recordReadFailure(it,epoch){true}
            store.recordReadFailure(it,epoch){true}
        }
        synchronized(DuplicatePrivacyGuard.lock) {
            GalleryOcrIndex.clearForPrivacy(context,"moving",setOf("file-stat:1:101:100:1"))
        }
        assertEquals(mapOf(all.candidates.single{it.ref==other}.key to 2),
            GalleryOcrIndex(context).readFailures(all,epoch,{true}))
        assertEquals(listOf(other),GalleryOcrIndex(context).search(all,"recognized",epoch){true}.map{it.ref})
        assertEquals(setOf(all.candidates.single{it.ref==other}.key),store.reconcile(all,epoch){true})
        // An unknown source cannot prove any saved row unrelated.
        synchronized(DuplicatePrivacyGuard.lock) { GalleryOcrIndex.clearForPrivacy(context,"unknown",emptySet()) }
        assertTrue(store.search(all,"recognized",epoch){true}.isEmpty())
        store.checkpoint(all.candidates.map{it to "recognized"},epoch){true}
        synchronized(DuplicatePrivacyGuard.lock) {
            GalleryOcrIndex.clearForPrivacy(context,"unknown",setOf("uri:content://other-provider/moving"))
        }
        assertTrue(store.search(all,"recognized",epoch){true}.isEmpty())
    }

    @Test fun legacyCheckpointsGainIdentityWithoutRecognizingAgain() = runBlocking {
        val a=ref("legacy-a",stat="file-stat:1:103:100:1"); val b=ref("legacy-b",stat="file-stat:1:104:100:1"); val all=catalog(a,b)
        val path=java.io.File(context.noBackupFilesDir,"gallery-ocr-v1.db")
        android.database.sqlite.SQLiteDatabase.deleteDatabase(path)
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path,null).use { db ->
            db.execSQL("CREATE TABLE image_ocr(k TEXT PRIMARY KEY, v TEXT NOT NULL, body TEXT NOT NULL)")
            db.execSQL("CREATE TABLE image_ocr_read_failure(k TEXT PRIMARY KEY, v TEXT NOT NULL, attempts INTEGER NOT NULL)")
            all.candidates.forEach {
                db.execSQL("INSERT INTO image_ocr VALUES(?,?,?)",arrayOf(it.key,it.version,"legacy"))
                db.execSQL("INSERT INTO image_ocr_read_failure VALUES(?,?,?)",arrayOf(it.key,it.version,2))
            }
        }
        val store=GalleryOcrIndex(context)
        assertEquals(all.candidates.map{it.key}.toSet(),store.reconcile(all,epoch){true})
        assertEquals(all.candidates.associate { it.key to 2 }, store.readFailures(all,epoch,{true}))
        synchronized(DuplicatePrivacyGuard.lock) {
            GalleryOcrIndex.clearForPrivacy(context,a.item.id,a.aliases)
        }
        assertEquals(mapOf(all.candidates.single { it.ref == b }.key to 2),store.readFailures(all,epoch,{true}))
        assertEquals(listOf(b),store.search(all,"legacy",epoch){true}.map{it.ref})
        // Missing/corrupt identity metadata is discarded, not trusted.
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path,null).use { db ->
            db.execSQL("UPDATE image_ocr SET aliases='not-json'")
        }
        synchronized(DuplicatePrivacyGuard.lock) {
            GalleryOcrIndex.clearForPrivacy(context,"unrelated",setOf("file-stat:1:105:100:1"))
        }
        assertTrue(store.search(all,"legacy",epoch){true}.isEmpty())
    }

    @Test fun resourcePressurePausesAtFileBoundaryWithoutChangingRecognitionInputs() {
        assertTrue(GalleryOcrResourcePolicy.shouldWait(true, 1000, 100, 10, 100))
        assertTrue(GalleryOcrResourcePolicy.shouldWait(false, 100, 100, 10, 100))
        assertTrue(GalleryOcrResourcePolicy.shouldWait(false, 1000, 100, 80, 100))
        assertFalse(GalleryOcrResourcePolicy.shouldWait(false, 1000, 100, 79, 100))
        assertFalse(GalleryOcrResourcePolicy.shouldWait(false, -1, 0, 10, 100))
        assertEquals(750L, GalleryOcrResourcePolicy.interFileDelayMs(true, true))
        assertEquals(250L, GalleryOcrResourcePolicy.interFileDelayMs(false, true))
        assertEquals(0L, GalleryOcrResourcePolicy.interFileDelayMs(false, false))
    }

    @Test fun unsupportedFormatReceiptStopsAutomaticRetryButNotExplicitRetry() = runBlocking {
        val catalog = catalog(ref("vector"))
        val candidate = catalog.candidates.single()
        val store = index()
        assertEquals(2,store.recordReadFailure(candidate,epoch,OcrReadStage.UNSUPPORTED){true})
        val budget = OcrRetryBudget()
        budget.restoreReadFailure(candidate,store.readFailures(catalog,epoch,{true}).getValue(candidate.key))
        assertFalse(budget.canTry(candidate))
        assertTrue(store.readFailures(catalog,epoch,{true},reset=true).isEmpty())
        assertTrue(store.reconcile(catalog,epoch){true}.isEmpty())
    }
}
