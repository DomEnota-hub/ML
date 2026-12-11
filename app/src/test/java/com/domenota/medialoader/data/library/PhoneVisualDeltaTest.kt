package com.domenota.medialoader.data.library

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneVisualDeltaTest {
    private val before = PhoneStoreStamp("external_primary:v1", "external_primary:6")
    private val after = before.copy(generation = "external_primary:7")
    private val deleted = "content://media/external/images/media/42"
    private fun setup(): Pair<PhoneMediaLibrary, DeltaProvider> {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val provider = DeltaProvider()
        ShadowContentResolver.registerProviderInternal("media", provider)
        return PhoneMediaLibrary(app) to provider
    }

    @Test fun addressedChangesAndDeletionMatchFullScanWithoutFullMetadataQuery() = runBlocking {
        val (library, provider) = setup()
        val previous = library.scanSnapshot(AppMode.GALLERY)
        val untouched = previous.items.single { it.mediaType == MediaType.VIDEO }
        provider.change(); provider.fullMetadataQueries = 0
        val delta = library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { true })
        assertNotNull(delta)
        assertEquals(0, provider.fullMetadataQueries)
        assertEquals(1, provider.addressQueries)
        assertEquals(2, provider.countQueries)
        assertEquals(2, provider.generationQueries)
        assertEquals(0, provider.fileOpens)
        assertSame(untouched, delta!!.items.single { it.mediaType == MediaType.VIDEO })
        assertFalse(delta.identities.containsKey(deleted))
        assertFalse(delta.fingerprints.containsKey(deleted))
        assertEquals(library.scanSnapshot(AppMode.GALLERY), delta)
    }

    @Test fun fiveHundredAddressedDeletesStayBatchedAndRetainUnchangedRows() = runBlocking {
        val (library, provider) = setup()
        provider.rows = (1L..600L).map { Row(it, "images", 6) }
        val previous = library.scanSnapshot(AppMode.GALLERY)
        val untouched = previous.items.single { it.savedUri!!.endsWith("/600") }
        provider.rows = provider.rows.filter { it.id > 500 }
        provider.fullMetadataQueries = 0
        val addresses = (1L..500L).mapTo(linkedSetOf()) { "content://media/external/images/media/$it" }
        val delta = library.scanVisualDelta(previous, before, after, addresses, emptySet(), valid = { true })
        assertNotNull(delta)
        assertEquals(100, delta!!.items.size)
        assertEquals(100, delta.identities.size)
        assertEquals(100, delta.fingerprints.size)
        assertEquals(2, provider.addressQueries)
        assertEquals(0, provider.fullMetadataQueries)
        assertEquals(0, provider.fileOpens)
        assertSame(untouched, delta.items.single { it.savedUri!!.endsWith("/600") })
        assertEquals(library.scanSnapshot(AppMode.GALLERY), delta)
    }

    @Test fun missingDeletionNotificationCannotQualifyEvenWhenAnInsertionBalancesTheTotal() = runBlocking {
        val (library, provider) = setup()
        val previous = library.scanSnapshot(AppMode.GALLERY)
        provider.change(); provider.fullMetadataQueries = 0
        assertNull(library.scanVisualDelta(previous, before, after, emptySet(), emptySet(), valid = { true }))
        assertEquals(0, provider.fullMetadataQueries)
        assertEquals(2, provider.countQueries)
        assertNotNull(library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { true }))
    }

    @Test fun countFailureIgnoredGenerationAndLostStampUseFullReconciliation() = runBlocking {
        val (library, provider) = setup()
        val previous = library.scanSnapshot(AppMode.GALLERY)
        provider.change(); provider.rejectCounts = true
        assertNull(library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { true }))
        provider.rejectCounts = false
        assertNull(library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { false }))
        provider.ignoreGeneration = true
        assertNull(library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { true }))
        provider.ignoreGeneration = false
        try {
            library.scanVisualDelta(previous, before, after, setOf(deleted), emptySet(), valid = { throw CancellationException() })
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) { /* no partial generation */ }
    }

    @Test fun changedVersionPartialAccessAndUnstampedRowsCannotEnterDelta() = runBlocking {
        val (library, provider) = setup()
        val previous = library.scanSnapshot(AppMode.GALLERY)
        provider.calls = 0
        assertNull(library.scanVisualDelta(previous, before, after.copy(versions = "v2"), emptySet(), emptySet(), valid = { true }))
        assertNull(library.scanVisualDelta(previous.copy(fingerprints = emptyMap()), before, after, emptySet(), emptySet(), valid = { true }))
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertNull(library.scanVisualDelta(previous, before, after, emptySet(), emptySet(), valid = { true }))
        assertEquals(0, provider.calls)
    }

    @Test fun generationsRequireSameVolumesAndMonotonicCounters() {
        assertEquals(2L, providerGenerationFloor("primary:9|sd:2", "primary:10|sd:3"))
        assertNull(providerGenerationFloor("primary:9|sd:2", "primary:10"))
        assertNull(providerGenerationFloor("primary:9|sd:2", "primary:8|sd:3"))
        assertNull(providerGenerationFloor("primary:9", "primary:10|primary:11"))
        assertNull(providerGenerationFloor("primary:-1", "primary:10"))
        assertNull(providerGenerationFloor(null, "primary:10"))
        assertNull(providerGenerationFloor("", ""))
    }

    private data class Row(val id: Long, val kind: String, val generation: Long, val name: String = "photo.jpg")
    private class DeltaProvider : ContentProvider() {
        var rows = listOf(Row(42, "images", 6), Row(43, "images", 6), Row(42, "video", 6))
        var fullMetadataQueries = 0; var addressQueries = 0; var countQueries = 0
        var generationQueries = 0; var calls = 0; var fileOpens = 0
        var rejectCounts = false; var ignoreGeneration = false
        fun change() { rows = listOf(Row(43, "images", 7, "renamed.jpg"), Row(44, "images", 7), Row(42, "video", 6)) }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
            calls++
            val columns = requireNotNull(projection)
            var selected = rows.filter { it.kind == uri.pathSegments[1] }
            if (columns.contentEquals(arrayOf("COUNT(_id)"))) {
                countQueries++; check(!rejectCounts) { "Count unsupported" }
                return MatrixCursor(columns).apply { addRow(arrayOf(selected.size.toLong())) }
            }
            if (selection?.startsWith("generation_modified") == true) {
                generationQueries++
                if (!ignoreGeneration) selected = selected.filter { it.generation > requireNotNull(args)[0].toLong() }
            } else if (selection?.startsWith("_id IN") == true) {
                addressQueries++
                val wanted = requireNotNull(args).map { it.toLong() }.toSet()
                selected = selected.filter { it.id in wanted }
            } else { check(selection == null); fullMetadataQueries++ }
            return MatrixCursor(columns).apply {
                selected.sortedByDescending { it.id }.forEach { row -> addRow(columns.map { column -> when (column) {
                    "_id" -> row.id
                    "_display_name" -> row.name
                    "_size" -> 100L
                    "date_added" -> row.id
                    "date_modified", "generation_modified" -> row.generation
                    "bucket_display_name" -> "Camera"
                    "bucket_id" -> "1"
                    "duration" -> 123L
                    else -> null
                } }) }
            }
        }
        override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor? { fileOpens++; error("Metadata only") }
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("No media writes")
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("No media deletion")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = error("No media updates")
    }
}
