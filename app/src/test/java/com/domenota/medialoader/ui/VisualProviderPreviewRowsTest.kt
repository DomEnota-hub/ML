package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.CatalogAssignmentEntity
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.archive.ArchiveEntrySource
import com.domenota.medialoader.data.archive.SimpleArchiveRecord
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityReadPolicy
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilitySnapshot
import org.junit.Assert.*
import org.junit.Test

class VisualProviderPreviewRowsTest {
    @Test fun firstPageFiltersPrivateArchiveLegacyAndUnverifiedCandidates() {
        val rows = (1..50).map {
            DownloadEntity("phone:image:$it", "device", "photo-$it",
                MediaType.PHOTO, DownloadState.COMPLETED, "content://media/external/images/media/$it", 12L, 123L)
        }
        val picture = PhoneLibraryState(items = rows, identities = rows.drop(1).associate {
            requireNotNull(it.savedUri) to setOf("file-stat:${it.id}")
        }, loaded = true)
        val guard = FolderVisibilityLibraryGuard(
            FolderVisibilityReadPolicy(FolderVisibilitySnapshot(),
                archiveBlockedUris = setOf(requireNotNull(rows[2].savedUri))), emptyList(), emptyList()
        )
        val archived = rows[3].let {
            SimpleArchiveRecord("different-id", requireNotNull(it.savedUri), it.mediaType,
                it.originalName, ArchiveEntrySource.GALLERY, it.sizeBytes, 0)
        }
        val preview = visualProviderPreviewRows(picture, setOf("file-stat:${rows[1].id}"), guard, listOf(archived))
        assertEquals(rows.drop(4).take(36).map { it.id }, preview.map { it.id })
        assertTrue(visualProviderPreviewRows(picture, emptySet(),
            guard.copy(policy = guard.policy.copy(unknownPending = true)), emptyList()).isEmpty())
        val unlocated = guard.copy(policy = guard.policy.copy(nomediaHiddenFolders = setOf("folder")),
            assignments = listOf(CatalogAssignmentEntity("download-id", "folder", false)))
        assertTrue(visualProviderPreviewRows(picture, emptySet(), unlocated, emptyList()).isEmpty())
    }
}
