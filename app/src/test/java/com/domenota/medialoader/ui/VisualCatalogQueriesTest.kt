package com.domenota.medialoader.ui

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.catalog.visibility.*
import com.domenota.medialoader.data.library.LibraryMediaRef
import org.junit.Assert.*
import org.junit.Test

class VisualCatalogQueriesTest {
    private val guard = FolderVisibilityLibraryGuard(FolderVisibilityReadPolicy(FolderVisibilitySnapshot()), emptyList(), emptyList())
    private val phone = PhoneLibraryState(loaded = true, complete = true, revision = 4, accessEpoch = 2)
    private fun ref(id: String, app: Boolean = false) = LibraryMediaRef(id, setOf(id, "alias:$id"),
        DownloadEntity(id, "device", "photo.jpg", MediaType.PHOTO, DownloadState.COMPLETED,
            "content://media/external/images/media/$id", 12, 1), id.takeIf { app })
    private fun queries(vararg rows: LibraryMediaRef) = VisualCatalogQueries(LibraryIndex(
        ready = true, refs = rows.toList(), galleryRevision = 4, appComplete = true,
        privacyKeys = emptySet(), visibility = guard, galleryAccessEpoch = 2))

    @Test fun audioTagsCannotRestartVisualCollisionChecksButChangedAliasesMust() {
        val row = ref("audio").let { it.copy(item = it.item.copy(mediaType = MediaType.AUDIO)) }
        val tags = row.copy(item = row.item.copy(originalName = "edited", sourceAudioTitle = "new title"))
        assertTrue(sameVisualCollisionFacts(listOf(row), listOf(tags)))
        assertTrue(sameVisualHistoryIdentity(listOf(row.item), listOf(tags.item)))
        assertFalse(sameVisualHistoryIdentity(listOf(row.item), listOf(tags.item.copy(sizeBytes = 999))))
        assertFalse(sameVisualCollisionFacts(listOf(row), listOf(tags.copy(aliases = row.aliases + "physical:new"))))
        assertFalse(sameVisualCollisionFacts(listOf(row), listOf(tags.copy(item = tags.item.copy(savedUri = "other")))))
        assertFalse(sameVisualCollisionFacts(listOf(row), listOf(tags.copy(deviceAlbumId = "moved"))))
        assertFalse(sameVisualHistoryIdentity(listOf(row.item), listOf(tags.item.copy(groupId = "moved"))))
        assertFalse(sameVisualCollisionFacts(listOf(row), null))
    }

    @Test fun mixedConsumerAcceptsOnlyMatchingVisualHistoryAndPermissionGeneration() {
        val row = ref("history", app = true)
        val kind = com.domenota.medialoader.data.library.IncrementalMediaIndex().update(listOf(row), emptySet(), 2L)
        val q = VisualCatalogQueries(queries(row).index, kind, listOf(row))
        assertTrue(q.matches(phone, emptySet(), guard, listOf(row)))
        assertFalse(q.matches(phone, emptySet(), guard, listOf(row.copy(item = row.item.copy(savedUri = "new")))))
        assertFalse(q.matches(phone.copy(accessEpoch = 3), emptySet(), guard, listOf(row)))
        assertFalse(q.matches(phone, setOf("private"), guard, listOf(row)))
    }

    @Test fun resolvesVisualAliasesWithoutMixedCatalogAndRequiresExactLocator() {
        val row = ref("42")
        val q = queries(row)
        assertSame(row, q.publicRef("alias:42", emptySet(), guard, phone, 2, row.item.savedUri))
        assertNull(q.publicRef("42", emptySet(), guard, phone, 2, "content://media/external/images/media/43"))
        assertNull(q.publicRef("43", emptySet(), guard, phone, 2))
        assertEquals(q, queries(row)) // audio-only publications can conflate
    }

    @Test fun previewIncompleteRevokedAndStaleGenerationsCannotAuthorizeActions() {
        val q = queries(ref("42"))
        assertNull(VisualCatalogQueries().publicRef("42", emptySet(), guard, phone, 2))
        assertNull(q.publicRef("42", null, guard, phone, 2))
        assertNull(q.publicRef("42", setOf("new-private"), guard, phone, 2))
        assertNull(q.publicRef("42", emptySet(), guard, phone, 3))
        for (pending in listOf(phone.copy(loaded = false), phone.copy(complete = false),
            phone.copy(loading = true), phone.copy(message = "failed"), phone.copy(revision = 5), phone.copy(accessEpoch = 3)))
            assertNull(q.publicRef("42", emptySet(), guard, pending, 2))
        val unknown = guard.copy(policy = guard.policy.copy(unknownPending = true))
        assertNull(q.publicRef("42", emptySet(), unknown, phone, 2))
        val denied = guard.copy(policy = guard.policy.copy(archiveBlockedUris = setOf(ref("42").item.savedUri!!)))
        assertNull(q.publicRef("42", emptySet(), denied, phone, 2))
    }

    @Test fun appVisualNeedsCompletedHistoryAndLiveGuardButNoPhoneScan() {
        val row = ref("history", app = true)
        val q = queries(row)
        assertSame(row, q.publicRef(row.key, emptySet(), guard, PhoneLibraryState(accessEpoch = 2), 2))
        val pending = VisualCatalogQueries(q.index.copy(visualAppComplete = false))
        assertNull(pending.publicRef(row.key, emptySet(), guard, phone, 2))
        val private = VisualCatalogQueries(q.index.copy(privacyKeys = setOf("alias:history")))
        assertNull(private.publicRef(row.key, setOf("alias:history"), guard, phone, 2))
    }
    @Test fun directFavoriteAssignmentsKeepHistoryPrecedenceAndRejectOtherLocators() {
        val app = ref("history", app = true)
        val external = com.domenota.medialoader.data.library.ExternalMediaEntry(app, "missing-folder", true)
        val direct = com.domenota.medialoader.core.database.CatalogAssignmentEntity(app.item.id, null, false)
        assertEquals(listOf(direct), catalogAssignmentsForRefs(listOf(app), listOf(direct), emptyList(),
            mapOf("alias:history" to external), guard))
        val observedGuard = guard.copy(assignments = listOf(direct))
        assertEquals(listOf(direct), VisualCatalogQueries(queries(app).index.copy(visibility = observedGuard)).assignments)
        // An external favorite may now have an ML-history representative at the
        // exact same URI. Preserve its annotation without overriding Room.
        val linked = external.copy(ref = app.copy(appDownloadId = null))
        val linkedGuard = guard.copy(external = listOf(linked))
        assertTrue(VisualCatalogQueries(queries(app).index.copy(visibility = linkedGuard)).assignments.single().isFavorite)
        assertFalse(VisualCatalogQueries(queries(app).index.copy(visibility = linkedGuard.copy(assignments = listOf(direct)))).assignments.single().isFavorite)
        val phoneRef = ref("42")
        val favorite = com.domenota.medialoader.data.library.ExternalMediaEntry(phoneRef, "missing-folder", true)
        val result = catalogAssignmentsForRefs(listOf(phoneRef), emptyList(), emptyList(), mapOf("alias:42" to favorite), guard)
        assertEquals(listOf(com.domenota.medialoader.core.database.CatalogAssignmentEntity("42", null, true)), result)
        assertTrue(catalogAssignmentsForRefs(listOf(phoneRef), emptyList(), emptyList(),
            mapOf("alias:42" to favorite.copy(ref = ref("43"))), guard).isEmpty())
        val rows = com.domenota.medialoader.ui.navigation.publicFavoriteRows(listOf(phoneRef), result, emptySet(), emptySet())
        assertEquals(listOf(phoneRef.item), rows)
        val removed = catalogAssignmentsForRefs(listOf(phoneRef), emptyList(), emptyList(),
            mapOf("alias:42" to favorite.copy(isFavorite = false)), guard)
        assertTrue(com.domenota.medialoader.ui.navigation.publicFavoriteRows(listOf(phoneRef), removed, emptySet(), emptySet()).isEmpty())
    }

    @Test fun hiddenVisualCandidatesKeepMixedPrecedenceForEveryQualification() {
        val audio = ref("shared", app = true).let { it.copy(item = it.item.copy(mediaType = MediaType.AUDIO)) }
        val photo = ref("shared")
        val unrelated = ref("audio-only").let { it.copy(item = it.item.copy(mediaType = MediaType.AUDIO)) }
        val safe = ref("safe")
        val source = listOf(audio, photo, unrelated, safe)
        fun permutations(rows: List<LibraryMediaRef>): List<List<LibraryMediaRef>> =
            if (rows.isEmpty()) listOf(emptyList()) else rows.flatMap { row ->
                permutations(rows.filterNot { it === row }).map { listOf(row) + it }
            }
        for (ordered in permutations(source)) {
            val candidates = visualHiddenCandidateRefs(ordered)
            assertFalse(candidates.contains(unrelated))
            assertTrue(candidates.contains(audio))
            for (mask in 0 until 16) {
                val qualified = source.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
                val old = ordered.filter { it in qualified }.distinctBy { it.key }.filter { it.item.mediaType != MediaType.AUDIO }
                val next = candidates.filter { it in qualified }.distinctBy { it.key }.filter { it.item.mediaType != MediaType.AUDIO }
                assertEquals(old, next)
            }
        }
    }

}
