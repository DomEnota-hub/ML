package com.domenota.medialoader.ui

import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.StorageVolumeBuilder
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.archive.ArchiveEntrySource
import com.domenota.medialoader.data.archive.SimpleArchiveStore
import com.domenota.medialoader.data.catalog.visibility.*
import com.domenota.medialoader.data.library.LibraryMediaRef
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryArchiveDisplayTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun asynchronousArchiveDisplayNeverPublishesArchivedRowsAndRevokesOnPrivacyChange() {
        fun ref(id: String) = LibraryMediaRef(id, setOf("alias:$id"),
            DownloadEntity(id, "device", "$id.jpg", MediaType.PHOTO, DownloadState.COMPLETED,
                "content://media/external/images/media/$id", 12, 123), null)
        val archived = ref("1")
        val ordinary = ref("2")
        val context = RuntimeEnvironment.getApplication()
        val storage = context.getSystemService(StorageManager::class.java)
        shadowOf(storage).resetStorageVolumeList()
        shadowOf(storage).addStorageVolume(StorageVolumeBuilder("primary", context.cacheDir,
            "Synthetic", Process.myUserHandle(), Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).setIsEmulated(true).build())
        val store = SimpleArchiveStore(context)
        val records = mutableStateOf(runBlocking { store.archive(listOf(archived.item), ArchiveEntrySource.GALLERY) })
        val session = SimpleArchiveSession(store, records)
        runBlocking { session.refresh() }
        val guard = FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
        val queries = VisualCatalogQueries(LibraryIndex(ready = true, refs = listOf(archived, ordinary),
            appComplete = true, privacyKeys = emptySet(), visibility = guard))
        val phone = PhoneLibraryState(loaded = true, complete = true)
        val privacy = mutableStateOf<Set<String>?>(emptySet())
        val current = AtomicReference<GalleryVisualState?>()
        val frames = CopyOnWriteArrayList<Triple<Boolean, Boolean, Set<String>>>()
        compose.setContent {
            val state = rememberGalleryVisualState(queries, guard, privacy.value, phone, session)
            SideEffect {
                current.set(state)
                frames.add(Triple(records.value.isNotEmpty(), !privacy.value.isNullOrEmpty(),
                    if (state.access != null) state.display.items.mapTo(HashSet()) { it.id } else emptySet()))
            }
        }
        compose.waitUntil(10_000) { current.get()?.access != null }
        assertEquals(setOf(ordinary.key), current.get()!!.display.items.mapTo(HashSet()) { it.id })
        val restored = runBlocking { store.restore(setOf(archived.key)) }
        compose.runOnIdle { records.value = restored }
        compose.waitUntil(10_000) { current.get()?.display?.items?.size == 2 }
        compose.runOnIdle { privacy.value = setOf("new-private-epoch") }
        compose.waitUntil(10_000) { current.get()?.access == null }
        assertTrue(frames.isNotEmpty())
        assertTrue(frames.filter { it.first }.all { archived.key !in it.third })
        assertTrue(frames.filter { it.second }.all { it.third.isEmpty() })
    }
}
