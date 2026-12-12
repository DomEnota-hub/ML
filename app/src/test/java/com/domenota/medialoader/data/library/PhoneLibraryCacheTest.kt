package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneLibraryCacheTest {
    private val mode = AppMode.GALLERY
    private val stamp = PhoneStoreStamp("primary:database-v1", "primary:12")
    private val uri = "content://media/external/images/media/42"
    private fun snapshot() = PhoneMediaSnapshot(listOf(DownloadEntity("phone:image:42", "device", "photo.jpg",
        MediaType.PHOTO, DownloadState.COMPLETED, uri, 123L, 456L, previewUrl = uri,
        groupId = "Camera", bulkMediaKey = "7")), mapOf(uri to setOf("media:external:42", "file-stat:identity")),
        mapOf(uri to "fingerprint-42"))

    @Test fun identicalCompleteScanDoesNotInvalidateCatalogButPartialOrChangedScanDoes() {
        val original=snapshot()
        val state=com.domenota.medialoader.ui.PhoneLibraryState(items=original.items,identities=original.identities,
            fingerprints=original.fingerprints,loaded=true,complete=true,revision=7)
        assertTrue(com.domenota.medialoader.ui.samePhoneContent(state,snapshot()))
        assertFalse(com.domenota.medialoader.ui.samePhoneContent(state.copy(complete=false),snapshot()))
        assertFalse(com.domenota.medialoader.ui.samePhoneContent(state,original.copy(fingerprints=mapOf(uri to "changed"))))
        assertFalse(com.domenota.medialoader.ui.samePhoneContent(state,PhoneMediaSnapshot(emptyList(),emptyMap())))
    }
    @Test fun freshInstanceRestoresMetadataPhysicalAliasesAndGeneration() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val original = snapshot()
        PhoneLibraryCache(context).write(mode, "images", "privacy", stamp, original)
        val restored = PhoneLibraryCache(context).read(mode, "images", "privacy", stamp)
        assertEquals(original, restored?.snapshot)
        assertEquals(stamp, restored?.stamp)
        assertFalse(File(context.filesDir, "phone-library-v1").exists())
    }
    @Test fun revokedAccessChangedPrivateKeysAndDatabaseResetCannotPublishOldSnapshot() = runBlocking {
        val cache = PhoneLibraryCache(RuntimeEnvironment.getApplication())
        cache.write(mode, "images", "privacy", stamp, snapshot())
        assertNull(cache.read(mode, "none", "privacy", stamp))
        assertNull(cache.read(mode, "images", "new-private-keys", stamp))
        assertNull(cache.read(mode, "images", "privacy", stamp.copy(versions = "new-database")))
        assertNull(cache.read(mode, "images", "privacy", stamp.copy(versions = null)))
    }
    @Test fun newerGenerationRetainsOldValidatedListForBackgroundReconciliation() = runBlocking {
        val cache = PhoneLibraryCache(RuntimeEnvironment.getApplication())
        cache.write(mode, "images", "privacy", stamp, snapshot())
        val restored = cache.read(mode, "images", "privacy", stamp.copy(generation = "primary:13"))
        assertEquals(snapshot(), restored?.snapshot)
        assertEquals("primary:12", restored?.stamp?.generation)
    }
    @Test fun corruptionFallsBackToScanAndAtomicReplacementRecovers() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.noBackupFilesDir, "phone-library-v1/gallery.json")
        file.parentFile!!.mkdirs()
        file.writeText("broken")
        val cache = PhoneLibraryCache(context)
        assertNull(cache.read(mode, "images", "privacy", stamp))
        cache.write(mode, "images", "privacy", stamp, snapshot())
        assertEquals(snapshot(), cache.read(mode, "images", "privacy", stamp)?.snapshot)
    }
    @Test fun emptyReconciledSnapshotReplacesDeletedRows() = runBlocking {
        val cache = PhoneLibraryCache(RuntimeEnvironment.getApplication())
        cache.write(mode, "images", "privacy", stamp, snapshot())
        cache.write(mode, "images", "privacy", stamp.copy(generation = "primary:13"), PhoneMediaSnapshot(emptyList(), emptyMap()))
        assertTrue(cache.read(mode, "images", "privacy", stamp)?.snapshot?.items?.isEmpty() == true)
        cache.clear(mode)
        assertNull(cache.read(mode, "images", "privacy", stamp))
    }
    @Test fun partialCheckpointCannotBecomeCompleteAudioHistory() = runBlocking {
        val cache = PhoneLibraryCache(RuntimeEnvironment.getApplication())
        val noGeneration = stamp.copy(generation = null)
        cache.write(mode,"images","privacy",noGeneration,snapshot(),complete=false)
        assertFalse(cache.read(mode,"images","privacy",stamp)!!.complete)
        cache.write(mode,"images","privacy",noGeneration,snapshot(),complete=true)
        assertTrue(cache.read(mode,"images","privacy",stamp)!!.complete)
    }
    @Test fun streamedCheckpointRetainsExactPublicMetadataAndExcludesPrivateHiddenRows() = runBlocking {
        val cache=PhoneLibraryCache(RuntimeEnvironment.getApplication())
        val source=snapshot().items.single()
        val rows=(1..2049).map { index ->
            val address="content://media/external/images/media/$index"
            source.copy(id="phone:image:$index",savedUri=address,previewUrl=address,
                originalName="Фото \"$index\"\n.jpg",sizeBytes=null,groupId=null,bulkMediaKey=null)
        }
        val aliases=rows.associate{requireNotNull(it.savedUri) to setOf(it.id)}
        val fingerprints=rows.associate{requireNotNull(it.savedUri) to "fingerprint:${it.id}"}
        val expected=PhoneMediaSnapshot(rows,aliases,fingerprints)
        val privateRow=source.copy(id="private",savedUri="file:///private",isPrivate=true)
        val hiddenRow=source.copy(id="hidden",savedUri="file:///hidden",hidden=true)
        val input=expected.copy(items=rows+privateRow+hiddenRow)
        cache.write(mode,"images","privacy",stamp.copy(generation=null),input,complete=false)
        val restored=requireNotNull(cache.read(mode,"images","privacy",stamp))
        assertEquals(expected,restored.snapshot)
        assertFalse(restored.complete)
        assertNull(restored.stamp.generation)
        assertNull(cache.read(mode,"images","different-privacy",stamp))
    }

    @Test fun streamingReaderAcceptsLegacyFieldOrderAndRejectsDuplicateOrTruncatedEntries() = runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val cache=PhoneLibraryCache(context)
        val file=File(context.noBackupFilesDir,"phone-library-v1/gallery.json")
        file.parentFile!!.mkdirs()
        val row=org.json.JSONObject().put("id","phone:image:42").put("uri",uri)
            .put("name","photo.jpg").put("type","PHOTO").put("size",123).put("date",456)
            .put("album","Camera").put("bucket","7")
            .put("aliases",org.json.JSONArray(listOf("media:external:42","file-stat:identity")))
            .put("fingerprint","fingerprint-42")
        val root=org.json.JSONObject().put("entries",org.json.JSONArray().put(row))
            .put("generation",stamp.generation).put("versions",stamp.versions)
            .put("privacy","privacy").put("access","images").put("schema",1)
        file.writeText(root.toString())
        assertEquals(snapshot(),cache.read(mode,"images","privacy",stamp)?.snapshot)
        assertTrue(cache.read(mode,"images","privacy",stamp)!!.complete)
        assertNull(cache.read(mode,"images","other",stamp))
        root.put("entries",org.json.JSONArray().put(row).put(row))
        file.writeText(root.toString())
        assertNull(cache.read(mode,"images","privacy",stamp))
        root.put("entries",org.json.JSONArray().put(row))
        file.writeText(root.toString().dropLast(2))
        assertNull(cache.read(mode,"images","privacy",stamp))
        cache.write(mode,"images","privacy",stamp,snapshot())
        assertEquals(snapshot(),cache.read(mode,"images","privacy",stamp)?.snapshot)
    }

    @Test fun privacyDigestIsOrderIndependentButChangesWithIdentitySet() {
        assertEquals(PhoneLibraryCache.privacyTag(setOf("a", "b")), PhoneLibraryCache.privacyTag(setOf("b", "a")))
        assertNotEquals(PhoneLibraryCache.privacyTag(setOf("a", "b")), PhoneLibraryCache.privacyTag(setOf("a")))
    }
    @Test @Config(shadows = [CatalogMediaStore::class])
    fun coldViewModelPublishesDiskListBeforeBlockedBackgroundScanAndThenReconciles() {
        val app = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_IMAGES)
        org.robolectric.Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.READ_MEDIA_VIDEO,
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        CatalogMediaStore.generation = 1
        val provider = DelayedMediaProvider()
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", provider)
        val model = com.domenota.medialoader.ui.LibraryViewModel(app)
        val owner = androidx.lifecycle.ViewModelStore().apply { put("library", model) }
        fun awaitReady(predicate: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!predicate() && System.nanoTime() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue("Async library state did not arrive", predicate())
        }
        try {
            awaitReady { model.privateKeys.value != null }
            runBlocking {
                val currentStamp = PhoneMediaLibrary(app).storeStamp()
                assertNotNull(currentStamp.versions)
                PhoneLibraryCache(app).write(mode, android.Manifest.permission.READ_MEDIA_IMAGES,
                    PhoneLibraryCache.privacyTag(model.privateKeys.value!!), currentStamp, snapshot())
            }
            CatalogMediaStore.generation = 2
            model.refresh(mode)
            model.refresh(mode) // Entry and resume effects must coalesce, preserving disk restore.
            awaitReady { model.gallery.value.loaded && model.index.value.refs.any { it.key == "phone:image:42" } }
            assertEquals(listOf("phone:image:42"), model.gallery.value.items.map { it.id })
            assertFalse(model.gallery.value.requiresValidation)
            assertFalse(com.domenota.medialoader.ui.phoneValidationPending(model.index.value, model.gallery.value, model.music.value))
            provider.release.countDown()
            awaitReady { !model.gallery.value.loading && model.gallery.value.items.any { it.id == "phone:image:43" } }
            assertEquals(listOf("phone:image:43"), model.gallery.value.items.map { it.id })
        } finally {
            provider.release.countDown()
            owner.clear()
        }
    }

    class DelayedMediaProvider : android.content.ContentProvider() {
        val release = java.util.concurrent.CountDownLatch(1)
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle =
            android.os.Bundle().apply { putString("version", "test-database") }
        override fun query(uri: android.net.Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): android.database.Cursor {
            val columns = requireNotNull(projection)
            val result = android.database.MatrixCursor(columns)
            if (uri.toString().contains("/images/")) {
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                result.addRow(columns.map { when(it) {
                    "_id" -> 43L
                    "_display_name" -> "new.jpg"
                    "_size" -> 5L
                    "date_added", "date_modified" -> 100L
                    else -> null
                } })
            }
            return result
        }
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = error("read only")
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, where: String?, args: Array<out String>?): Int = error("read only")
        override fun delete(uri: android.net.Uri, where: String?, args: Array<out String>?): Int = error("read only")
    }

}

@org.robolectric.annotation.Implements(android.provider.MediaStore::class)
class CatalogMediaStore {
    companion object {
        var generation = 1L
        @JvmStatic @org.robolectric.annotation.Implementation
        fun getExternalVolumeNames(context: android.content.Context): Set<String> = setOf("external_primary")
        @JvmStatic @org.robolectric.annotation.Implementation
        fun getVersion(context: android.content.Context, volume: String): String = "test-database"
        @JvmStatic @org.robolectric.annotation.Implementation
        fun getGeneration(context: android.content.Context, volume: String): Long = generation
    }
}
