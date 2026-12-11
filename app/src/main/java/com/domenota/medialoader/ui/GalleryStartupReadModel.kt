package com.domenota.medialoader.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.domenota.medialoader.core.database.CatalogFolderEntity
import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.data.catalog.visibility.FolderVisibilityLibraryGuard
import com.domenota.medialoader.data.library.*
import com.domenota.medialoader.data.archive.SimpleArchiveStore
import com.domenota.medialoader.data.archive.SimpleArchiveRecord
import com.domenota.medialoader.data.archive.SimpleArchivePolicy
import com.domenota.medialoader.data.archive.SimpleArchiveCandidate
import com.domenota.medialoader.data.storage.HistoricalRecoverySignals
import com.domenota.medialoader.ui.screens.gallery.GalleryBrowseInventory
import com.domenota.medialoader.ui.components.prepareGalleryQuickThumbnail
import com.domenota.medialoader.ui.model.toUi
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.security.MessageDigest

internal data class GalleryStartupBasis(
    val privacy:Set<String>,val visibility:FolderVisibilityLibraryGuard,
    val history:CollectionHistorySnapshot,val folders:List<CatalogFolderEntity>,
    val epoch:Long,val privacyGeneration:Long,val archiveRevision:Long,
    val archive:List<SimpleArchiveRecord> = emptyList(),
)
internal data class GalleryStartupProof(val fence:String,val stamp:PhoneStoreStamp)
internal class GalleryStartupDisplay(val snapshot:StartupGallery,
    val valid:()->Boolean,val verify:suspend (StartupMedia)->Boolean,
    val page:suspend (String,Int)->List<StartupMedia>? = {_,_->null},
    val hasAlbumSummary: Boolean = true)

/**
 * A bounded, read-only view of the current provider generation. Album totals
 * and app membership continue to come from the complete catalog.
 */
@Composable
internal fun rememberVisualProviderPreview(
    foreground: Boolean,
    model: LibraryViewModel,
    pictures: PhoneLibraryState,
    privacy: Set<String>?,
    visibility: FolderVisibilityLibraryGuard?,
    archive: List<SimpleArchiveRecord>?,
): GalleryStartupDisplay? {
    val privacyGeneration by DuplicatePrivacyGuard.changes.collectAsStateWithLifecycle()
    val moveOwners by model.galleryStartupPrivateMoves.collectAsStateWithLifecycle()
    val recovering by HistoricalRecoverySignals.isRunning.collectAsStateWithLifecycle()
    val archiveRevision = SimpleArchiveStore.revision()
    val active = foreground && pictures.loaded && pictures.message == null &&
        privacy != null && visibility != null && !visibility.policy.unknownPending &&
        archive != null && moveOwners == 0 && !recovering
    var display by remember(pictures.revision, pictures.accessEpoch, privacy, visibility, archive,
        archiveRevision, privacyGeneration, active) { mutableStateOf<GalleryStartupDisplay?>(null) }

    LaunchedEffect(pictures.revision, pictures.accessEpoch, privacy, visibility, archive,
        archiveRevision, privacyGeneration, active) {
        if (!active || privacy == null || visibility == null || archive == null) return@LaunchedEffect
        val admittedGeneration = privacyGeneration
        fun valid() = model.visualProviderPreviewAllowed(
            pictures, privacy, visibility, admittedGeneration, archiveRevision
        )
        if (!valid()) return@LaunchedEffect
        if (!model.visualProviderPreviewJournalReady() || !valid()) return@LaunchedEffect
        val first = withContext(Dispatchers.Default) {
            visualProviderPreviewRows(pictures, privacy, visibility, archive)
        }
        if (first.isEmpty() || !valid()) return@LaunchedEffect
        val snapshot = StartupGallery(emptyList(), 0, 0, 0, null, null, null, first, null, emptyList())
        display = GalleryStartupDisplay(snapshot, ::valid, verify = { media ->
            valid() && model.verifyVisualProviderPreviewRow(media, privacy, visibility, archive) && valid()
        }, hasAlbumSummary = false)
    }
    return display?.takeIf { active && it.valid() }
}

internal fun visualProviderPreviewRows(
    pictures: PhoneLibraryState,
    privacy: Set<String>,
    visibility: FolderVisibilityLibraryGuard,
    archive: List<SimpleArchiveRecord>,
): List<StartupMedia> {
    if (visibility.policy.unknownPending) return emptyList()
    if (visibility.policy.excludedFolders.isNotEmpty()) {
        // A raw provider row cannot infer the folder assignment of its ML
        // history alias. Do not preview through an exclusion without locators.
        val located = (visibility.policy.pendingMembers + visibility.policy.snapshot.receipts)
            .filter { it.direction == com.domenota.medialoader.data.catalog.visibility.VisibilityDirection.HIDE ||
                it.folderId == visibility.policy.pendingFolder }
            .filter { it.publicOrigin != null }
            .mapTo(HashSet()) { it.downloadId to it.folderId }
        if (visibility.assignments.any { it.folderId in visibility.policy.excludedFolders &&
                (it.downloadId to it.folderId) !in located }) return emptyList()
    }
    val archiveByUri = archive.groupBy { it.savedUri }
    val seen = HashSet<String>()
    return pictures.items.asSequence().mapNotNull { row ->
        val uri = row.savedUri ?: return@mapNotNull null
        val aliases = pictures.identities[uri] ?: return@mapNotNull null
        val ref = LibraryMediaRef(row.id, aliases + row.id, row, null,
            row.bulkMediaKey ?: row.groupId, row.groupId)
        if (visibility.excluded(ref) || collectionRefBlocked(ref, privacy) ||
            SimpleArchivePolicy.isArchived(archiveByUri[uri].orEmpty(),
                SimpleArchiveCandidate(row.id, uri, row.mediaType, row.sizeBytes))) return@mapNotNull null
        val physical = aliases.singleOrNull { it.startsWith("file-stat:") } ?: return@mapNotNull null
        if (!seen.add(row.id)) return@mapNotNull null
        StartupMedia(row.id, uri, row.originalName, row.mediaType, row.sizeBytes,
            row.createdAtEpochMillis, null, row.bulkMediaKey, false,
            galleryThumbnailVersion(row, pictures.fingerprints[uri], physical), physical)
    }.take(36).toList()
}

/** Deliberately conservative for the initial independent read path: legacy
 * hidden/restored locators and pending archive scopes use the canonical path.
 * A missing guard or a changed MediaStore version/generation is a cache miss.
 */
internal fun galleryStartupEligible(guard:FolderVisibilityLibraryGuard):Boolean =
    !guard.policy.unknownPending && guard.policy.pendingFolder==null &&
    guard.policy.excludedFolders.isEmpty() && guard.policy.snapshot.receipts.isEmpty() &&
    guard.policy.retiredPhoneLocators.isEmpty() && guard.policy.archiveBlockedIds.isEmpty() &&
    guard.policy.archiveBlockedUris.isEmpty() && guard.policy.archiveBlockedAliases.isEmpty() &&
    guard.external.none{it.visibilityManaged}

/** Deterministic length-prefixed digest. The access epoch and simple-archive
 * revision are process fences, not persisted identity; archive membership is hashed.
 * No raw history or private aliases are persisted in the presentation DB tag.
 */
internal fun galleryStartupFence(stamp:PhoneStoreStamp,basis:GalleryStartupBasis):String {
    val digest=MessageDigest.getInstance("SHA-256")
    val length=ByteBuffer.allocate(4)
    fun field(value:String?) {
        val bytes=value?.toByteArray(Charsets.UTF_8)
        length.clear();length.putInt(bytes?.size?:-1);digest.update(length.array())
        if(bytes!=null)digest.update(bytes)
    }
    fun row(row:DownloadEntity) {
        field(row.id);field(row.providerId);field(row.originalName);field(row.mediaType.name)
        field(row.state.name);field(row.savedUri);field(row.sizeBytes?.toString())
        field(row.createdAtEpochMillis.toString());field(row.hidden.toString());field(row.isPrivate.toString())
        field(row.privateSourceUri);field(row.groupId);field(row.bulkMediaKey);field(row.durationMs?.toString())
        field(row.previewUrl);field(row.derivedFromId)
    }
    field("startup-gallery-v3");field(stamp.versions);field(stamp.generation)
    field(basis.archive.size.toString());basis.archive.sortedBy{it.catalogId}.forEach {
        field(it.catalogId);field(it.savedUri);field(it.mediaType.name)
        field(it.fileSizeBytes?.toString());field(it.archivedAtMillis.toString())
        field(it.displayName);field(it.source.name);field(it.group?.kind?.name)
        field(it.group?.key);field(it.group?.name)
    }
    field(basis.privacyGeneration.toString());field(basis.privacy.size.toString());basis.privacy.sorted().forEach(::field)
    field(basis.history.rows.size.toString());basis.history.rows.toSortedMap().values.forEach(::row)
    field(basis.folders.size.toString());basis.folders.forEach {
        field(it.id);field(it.name);field(it.nameKey);field(it.createdAtEpochMillis.toString())
    }
    field(basis.visibility.assignments.size.toString());basis.visibility.assignments.forEach {
        field(it.downloadId);field(it.folderId);field(it.isFavorite.toString())
    }
    field(basis.visibility.external.size.toString());basis.visibility.external.forEach {
        field(it.ref.key);field(it.ref.appDownloadId);row(it.ref.item);field(it.ref.deviceAlbumId);field(it.ref.deviceAlbumName)
        field(it.ref.aliases.size.toString());it.ref.aliases.sorted().forEach(::field)
        field(it.folderId);field(it.isFavorite.toString());field(it.visibilityManaged.toString())
    }
    return PersistentProjectionCache.hex(digest.digest())
}

/** Bounded first-screen warmup: quick access covers, album covers, and
 * the first grid page. Stable deduplication by the committed media ID. */
internal fun startupThumbnailCandidates(rows: List<StartupMedia>, albums: List<StartupAlbum>): List<StartupMedia> {
    val byId = rows.associateBy { it.id }
    val first = rows.take(36)
    val coverRows = albums.mapNotNull { it.coverId?.let(byId::get) }
    val recent = listOfNotNull(rows.maxByOrNull { it.date },
        rows.filter { it.type == com.domenota.medialoader.core.model.MediaType.VIDEO }.maxByOrNull { it.date },
        rows.filter { it.favorite }.maxByOrNull { it.date })
    return (recent + coverRows.take(12) + first).asSequence()
        .filter { it.version != null && it.physical != null }
        .distinctBy { it.id }.take(48).toList()
}

@Composable
internal fun rememberGalleryStartupDisplay(source:LibrarySource,foreground:Boolean,model:LibraryViewModel,
    privacy:Set<String>?,visibility:FolderVisibilityLibraryGuard?,history:CollectionHistorySnapshot?,
    folders:List<CatalogFolderEntity>,archive:List<SimpleArchiveRecord>?,epoch:Long,pictures:PhoneLibraryState,
    inventory:GalleryBrowseInventory,complete:Boolean,appComplete:Boolean,refs:List<LibraryMediaRef>):GalleryStartupDisplay? {
    val context=LocalContext.current.applicationContext
    val cache=remember(context){GalleryStartupCatalog(context)}
    val generation by DuplicatePrivacyGuard.changes.collectAsStateWithLifecycle()
    val moving by model.galleryStartupPrivateMoves.collectAsStateWithLifecycle()
    val recovering by HistoricalRecoverySignals.isRunning.collectAsStateWithLifecycle()
    val scanning by model.galleryScanInProgress.collectAsStateWithLifecycle()
    val revision=SimpleArchiveStore.revision()
    val basis=remember(privacy,visibility,history,folders,archive,epoch,generation,moving,recovering,revision){
        if(privacy!=null&&visibility!=null&&history!=null&&archive!=null&&moving==0&&!recovering&&
            galleryStartupEligible(visibility))GalleryStartupBasis(privacy,visibility,history,folders,epoch,generation,revision,archive)
        else null
    }
    // Report why the independent SQLite route is unavailable, rather than
    // silently falling back to the full shared index. No names/URIs in logs.
    val basisStatus = when {
        privacy == null -> "PRIVACY_PENDING"
        visibility == null -> "VISIBILITY_PENDING"
        history == null -> "HISTORY_PENDING"
        archive == null -> "ARCHIVE_PENDING"
        moving != 0 -> "PRIVATE_MOVE"
        recovering -> "RECOVERY"
        !galleryStartupEligible(visibility) -> "VISIBILITY_NOT_ELIGIBLE"
        else -> "ELIGIBLE"
    }
    LaunchedEffect(foreground,source,basisStatus) {
        if (foreground && basisStatus != "ELIGIBLE")
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache deferred · source=$source · reason=$basisStatus")
    }
    val latestBasis by rememberUpdatedState(basis)
    val latestInventory by rememberUpdatedState(inventory)
    val latestComplete by rememberUpdatedState(complete)
    val latestSource by rememberUpdatedState(source)
    val latestRevision by rememberUpdatedState(pictures.revision)
    val latestForeground by rememberUpdatedState(foreground)
    var display by remember(basis,source,pictures.revision,foreground,complete){mutableStateOf<GalleryStartupDisplay?>(null)}
    LaunchedEffect(basis,source,pictures.revision,foreground,complete) {
        val expected=basis?:return@LaunchedEffect
        if(!foreground||complete)return@LaunchedEffect
        val expectedRevision=pictures.revision
        val started=android.os.SystemClock.elapsedRealtime()
        val proof=model.galleryStartupProof(expected,false)?:return@LaunchedEffect
        fun valid()=latestBasis==expected&&latestSource==source&&latestRevision==expectedRevision&&
            latestForeground&&!latestComplete&&model.galleryStartupStillAllowed(expected)
        val snapshot=cache.read(source,proof.fence,::valid)
        if(snapshot==null) {
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache miss · source=$source · reason=NO_EXACT_SNAPSHOT_OR_REVOKED · ms=${android.os.SystemClock.elapsedRealtime()-started}")
            return@LaunchedEffect
        }
        if(!valid()||!model.galleryStartupProofCurrent(expected,proof)) {
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache miss · source=$source · reason=PROOF_CHANGED")
            return@LaunchedEffect
        }
        display=GalleryStartupDisplay(snapshot,::valid,verify={ media->
            valid()&&model.galleryStartupVerifyMedia(expected,proof,media)&&valid()
        },page={ selection,offset->
            if(!valid()||!model.galleryStartupProofCurrent(expected,proof))null
            else cache.readPage(source,proof.fence,selection,offset,::valid)
                ?.takeIf{valid()&&model.galleryStartupProofCurrent(expected,proof)}
        })
        com.domenota.medialoader.core.logging.AppLog.i("Library",
            "Gallery startup cache ready · source=$source · albums=${snapshot.albums.size} · media=${snapshot.total} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
    }
    LaunchedEffect(basis,source,pictures.revision,inventory,complete,appComplete,scanning,foreground) {
        val expected=basis?:return@LaunchedEffect
        if(!foreground||!complete||!appComplete||scanning)return@LaunchedEffect
        // Never contend with first paint. The canonical catalogue remains the
        // source of truth; the independent disk table is only a projection.
        delay(400L)
        val proof=model.galleryStartupProof(expected,true)?:return@LaunchedEffect
        fun valid()=latestBasis==expected&&latestSource==source&&latestInventory===inventory&&latestComplete&&
            model.galleryStartupStillAllowed(expected)
        val payload=withContext(Dispatchers.Default) {
            val byId=refs.associateBy{it.item.id}
            val archivedByUri=expected.archive.groupBy{it.savedUri}
            val rows=inventory.media.mapNotNull { row ->
                val uri=row.savedUri?:return@mapNotNull null
                if(row.isPrivate||row.hidden||SimpleArchivePolicy.isArchived(archivedByUri[uri].orEmpty(),
                    SimpleArchiveCandidate(row.id,uri,row.mediaType,row.sizeBytes)))return@mapNotNull null
                val ref=byId[row.id]?.takeIf{it.item.savedUri==uri}?:return@mapNotNull null
                if(collectionRefBlocked(ref,expected.privacy))return@mapNotNull null
                val physical=ref.aliases.singleOrNull{it.startsWith("file-stat:")}
                val version=galleryThumbnailVersion(row,pictures.fingerprints[uri],physical)
                StartupMedia(row.id,uri,row.originalName,row.mediaType,row.sizeBytes,row.createdAtEpochMillis,
                    inventory.catalog[row.id]?.folderId,inventory.buckets[row.id]?.id,
                    inventory.catalog[row.id]?.isFavorite==true,version,physical)
            }
            if(rows.size!=inventory.media.size)null else rows to inventory.albums.map {
                StartupAlbum(it.key,it.name,it.origin,it.count,it.cover?.id)
            }
        }
        if(payload==null) {
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache write skipped · source=$source · reason=INCOMPLETE_PUBLIC_PAYLOAD")
            return@LaunchedEffect
        }
        if(valid()&&model.galleryStartupProofCurrent(expected,proof)) {
            val written=cache.write(source,proof.fence,payload.first,payload.second,::valid)
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache write · source=$source · committed=$written · albums=${payload.second.size} · media=${payload.first.size}")
            // Prime only a small, useful window for the next process start.
            // No full-library decoding, no high-resolution prefetch, no
            // bypass of live physical identity or the thumbnail disk fence.
            if (written && foreground) {
                delay(700L)
                withTimeoutOrNull(2_000L) {
                    val candidates = withContext(Dispatchers.Default) {
                        startupThumbnailCandidates(payload.first, payload.second)
                    }
                    for (row in candidates) {
                        if (!valid() || !latestForeground) break
                        val version = row.version ?: continue
                        if (!model.galleryStartupVerifyMedia(expected, proof, row) || !valid()) continue
                        prepareGalleryQuickThumbnail(context, row.uri, row.row().toUi().kind, version)
                    }
                }
            }
        }
    }
    return display?.takeIf{foreground&&!complete&&it.valid()}
}
