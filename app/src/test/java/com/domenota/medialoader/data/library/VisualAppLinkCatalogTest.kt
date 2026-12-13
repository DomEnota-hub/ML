package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VisualAppLinkCatalogTest {
    private val stamp = PhoneStoreStamp("primary:v1", "primary:7")
    private fun ref(id: String = "history", uri: String = "content://media/external/images/media/42") =
        LibraryMediaRef(id, setOf("uri:$uri", "file:/synthetic/photo", "file-stat:1:2:12:3"),
            DownloadEntity(id, "device", "photo", MediaType.PHOTO, DownloadState.COMPLETED, uri, 12, 123), id)

    @Test fun sqliteAndPreviousJsonAgreeForOneThousandSyntheticLinks() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val sql = VisualAppLinkCatalog(context)
        val json = AppAudioIdentityCache(context, visual = true)
        fun pathKeys(path: String) = setOf("file:$path", "file-stat:${path.substringAfterLast('/')}:1:12:3")
        val refs = (1..1000).map { number ->
            val uri = "content://media/external/images/media/$number"
            ref("history-$number", uri).copy(aliases =
                com.domenota.medialoader.data.playback.PublicMediaIdentity.uriKeys(uri) + pathKeys("/synthetic/$number"))
        }
        val rows = refs.map { it.item }
        assertTrue(sql.write(refs, stamp, "bench", emptySet()) { true })
        json.writeVisualCandidates(refs, stamp, "bench", emptySet()) { true }
        val oldTimes = ArrayList<Double>()
        val newTimes = ArrayList<Double>()
        repeat(if (System.getProperty("ml.perfBenchmarks") == "true") 3 else 1) {
            var started = System.nanoTime()
            val old = json.readVisualCandidateSnapshot(rows, stamp, "bench", emptySet())
                .exactAliases(rows, stamp, emptySet(), ::pathKeys)
            oldTimes.add((System.nanoTime() - started) / 1_000_000.0)
            started = System.nanoTime()
            val current = sql.read(rows, stamp, "bench").exactAliases(rows, stamp, emptySet(), ::pathKeys)
            newTimes.add((System.nanoTime() - started) / 1_000_000.0)
            assertEquals(1000, current.size)
            assertEquals(old, current)
        }
        println("GALLERY_LINK_HOST_BENCH rows=1000 jsonReadVerifyMs=$oldTimes sqlReadVerifyMs=$newTimes")
    }

    @Test fun persistedLinksRequireExactHistoryAndPrivacyAndRetainCandidateGeneration() = runBlocking {
        val catalog = VisualAppLinkCatalog(RuntimeEnvironment.getApplication())
        val ref = ref()
        assertTrue(catalog.write(listOf(ref), stamp, "privacy", emptySet()) { true })
        val read = catalog.read(listOf(ref.item), stamp, "privacy")
        assertEquals(stamp.generation, read.generation)
        assertEquals(ref.aliases, read.aliases[ref.item.savedUri])
        assertTrue(catalog.read(listOf(ref.item.copy(sizeBytes = 13)), stamp, "privacy").aliases.isEmpty())
        assertTrue(catalog.read(listOf(ref.item.copy(createdAtEpochMillis = 124)), stamp, "privacy").aliases.isEmpty())
        assertTrue(catalog.read(listOf(ref.item.copy(hidden = true)), stamp, "privacy").aliases.isEmpty())
        assertTrue(catalog.read(listOf(ref.item), stamp.copy(versions = "primary:v2"), "privacy").aliases.isEmpty())
        assertTrue(catalog.read(listOf(ref.item), stamp, "other").aliases.isEmpty())
        assertEquals(stamp.generation,
            catalog.read(listOf(ref.item), stamp.copy(generation = "primary:8"), "privacy").generation)
    }

    @Test fun interruptedReplacementRollsBackAndExplicitClearRevokesLinks() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val catalog = VisualAppLinkCatalog(context)
        val ref = ref()
        assertTrue(catalog.write(listOf(ref), stamp, "privacy", emptySet()) { true })
        var calls = 0
        assertFalse(catalog.write(emptyList(), stamp, "privacy", emptySet()) { ++calls == 1 })
        assertFalse(catalog.read(listOf(ref.item), stamp, "privacy").aliases.isEmpty())
        GalleryStartupCatalog.clear(context)
        assertTrue(catalog.read(listOf(ref.item), stamp, "privacy").aliases.isEmpty())
    }

    @Test fun blockedLinksAndAmbiguousSameAddressAreNeverReused() = runBlocking {
        val catalog = VisualAppLinkCatalog(RuntimeEnvironment.getApplication())
        val first = ref()
        val second = ref("other").copy(aliases = first.aliases + "file-stat:different")
        assertTrue(catalog.write(listOf(first, second), stamp, "privacy", emptySet()) { true })
        assertTrue(catalog.read(listOf(first.item, second.item), stamp, "privacy").aliases.isEmpty())
        assertTrue(catalog.write(listOf(first), stamp, "privacy", setOf("file-stat:1:2:12:3")) { true })
        assertTrue(catalog.read(listOf(first.item), stamp, "privacy").aliases.isEmpty())
    }
}
