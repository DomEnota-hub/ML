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
import com.domenota.medialoader.ui.components.readCachedGalleryQuickThumbnail
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import com.domenota.medialoader.ui.model.toUi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import java.nio.ByteBuffer
import java.security.MessageDigest

internal data class GalleryStartupBasis(
    val privacy:Set<String>,val visibility:FolderVisibilityLibraryGuard,
    val history:CollectionHistorySnapshot,val folders:List<CatalogFolderEntity>,
    val epoch:Long,val privacyGeneration:Long,val archiveRevision:Long,
    val archive:List<SimpleArchiveRecord> = emptyList(),
)
internal data class GalleryStartupProof(val fence:String,val stamp:PhoneStoreStamp)
internal data class PreparedStartupThumbnail(val bitmap:Bitmap,val epoch:Long?,val verifiedAt:Long)
internal class GalleryStartupDisplay(val snapshot:StartupGallery,
    val valid:()->Boolean,val verify:suspend (StartupMedia)->Boolean,
    val page:suspend (String,Int)->List<StartupMedia>? = {_,_->null},
    val hasAlbumSummary: Boolean = true,
    val excludedFromMedia:Set<String> = emptySet(),
    val preparedQuick:Map<StartupMedia,PreparedStartupThumbnail> = emptyMap())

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
    canonicalComplete: Boolean = false,
): GalleryStartupDisplay? {
    val context = LocalContext.current.applicationContext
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
        archiveRevision, privacyGeneration, active, canonicalComplete) {
        if (!active || canonicalComplete || privacy == null || visibility == null || archive == null) return@LaunchedEffect
        val admittedGeneration = privacyGeneration
        fun valid() = model.visualProviderPreviewAllowed(
            pictures, privacy, visibility, admittedGeneration, archiveRevision
        )
        if (!valid()) return@LaunchedEffect
        if (!model.visualProviderPreviewJournalReady() || !valid()) return@LaunchedEffect
        val started = android.os.SystemClock.elapsedRealtime()
        val excluded = withContext(Dispatchers.IO) {
            com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSettingsStore(context)
                .load(LibrarySource.PHONE.name).excludedFromMedia
        }
        val first = withContext(Dispatchers.Default) {
            visualProviderPreviewRows(pictures, privacy, visibility, archive, excluded)
        }
        if (first.isEmpty() || !valid()) {
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-provider-preview-empty",
                "Gallery provider preview · result=EMPTY_OR_REVOKED · excluded=${excluded.size} · logicalExcluded=${excluded.count{it.startsWith("folder:")}} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
            return@LaunchedEffect
        }
        val snapshot = StartupGallery(emptyList(), 0, 0, 0, null, null, null, first, null, emptyList())
        display = GalleryStartupDisplay(snapshot, ::valid, verify = { media ->
            valid() && model.verifyVisualProviderPreviewRow(media, privacy, visibility, archive) && valid()
        }, hasAlbumSummary = false, excludedFromMedia = excluded)
        com.domenota.medialoader.core.logging.AppLog.i("Library",
            "Gallery provider preview · result=READY · rows=${first.size} · excluded=${excluded.size} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
    }
    return display?.takeIf { active && it.valid() }
}

internal fun visualProviderPreviewRows(
    pictures: PhoneLibraryState,
    privacy: Set<String>,
    visibility: FolderVisibilityLibraryGuard,
    archive: List<SimpleArchiveRecord>,
    excludedFromMedia: Set<String> = emptySet(),
): List<StartupMedia> {
    if (visibility.policy.unknownPending) return emptyList()
    // Raw provider rows cannot prove the eventual logical ML assignment.
    // Preserve exclusions by waiting for the durable/canonical projection in that case.
    if (excludedFromMedia.any { !it.startsWith("device:") }) return emptyList()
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
        val bucket = row.bulkMediaKey ?: row.groupId
        if (excludedFromMedia.isNotEmpty() && (bucket == null || "device:$bucket" in excludedFromMedia))
            return@mapNotNull null
        val ref = LibraryMediaRef(row.id, aliases + row.id, row, null, bucket, row.groupId)
        if (visibility.excluded(ref) || collectionRefBlocked(ref, privacy) ||
            SimpleArchivePolicy.isArchived(archiveByUri[uri].orEmpty(),
                SimpleArchiveCandidate(row.id, uri, row.mediaType, row.sizeBytes))) return@mapNotNull null
        val physical = aliases.singleOrNull { it.startsWith("file-stat:") } ?: return@mapNotNull null
        if (!seen.add(row.id)) return@mapNotNull null
        StartupMedia(row.id, uri, row.originalName, row.mediaType, row.sizeBytes,
            row.createdAtEpochMillis, null, bucket, false,
            galleryThumbnailVersion(row, pictures.fingerprints[uri], physical), physical)
    }.take(36).toList()
}

/** Stable exclusions are part of the proof, not a reason to disable public
 * presentation. Unknown visibility and unfinished transfers remain fail-closed. */
internal fun galleryStartupEligible(guard:FolderVisibilityLibraryGuard):Boolean =
    !guard.policy.unknownPending && guard.policy.pendingFolder==null &&
        guard.policy.pendingMembers.isEmpty()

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
    fun stringSet(label:String,values:Set<String>) {
        field(label);field(values.size.toString());values.sorted().forEach(::field)
    }
    fun receipt(record:com.domenota.medialoader.data.catalog.visibility.VisibilityMoveRecord) {
        field(record.operationId);field(record.folderId);field(record.downloadId);field(record.direction.name)
        field(record.sourceUri);field(record.sourceName);field(record.sourceModifiedMillis?.toString())
        field(record.fingerprint.bytes.toString());field(record.fingerprint.sha256);field(record.destinationToken)
        field(record.destinationUri);field(record.phase.name);field(record.catalogSourceUri)
        val origin=record.publicOrigin
        field((origin!=null).toString())
        if(origin!=null) {
            field(origin.uri);field(origin.volume);field(origin.relativePath);field(origin.name);field(origin.mime)
            field(origin.physicalPath);field(origin.bytes.toString());field(origin.modifiedSeconds.toString())
            field(origin.addedSeconds.toString());field(origin.takenMillis?.toString());field(origin.owner)
        }
    }
    // Generation is freshness, not authorization. The database identity and
    // durable public scope still fence the last-known presentation.
    field("startup-gallery-v5");field(stamp.versions)
    val policy=basis.visibility.policy
    field("visibility-policy");field(policy.unknownPending.toString());field(policy.pendingFolder)
    stringSet("hidden",policy.snapshot.hiddenFolders)
    stringSet("nomedia",policy.nomediaHiddenFolders)
    stringSet("retired",policy.snapshot.retiredLocators)
    stringSet("archive-id",policy.archiveBlockedIds)
    stringSet("archive-uri",policy.archiveBlockedUris)
    stringSet("archive-alias",policy.archiveBlockedAliases)
    field(policy.snapshot.receipts.size.toString());policy.snapshot.receipts.sortedBy{it.downloadId}.forEach(::receipt)
    field(policy.pendingMembers.size.toString());policy.pendingMembers.forEach(::receipt)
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

/** Read last-known public counts through ordinary provider changes. Only
 * commits must represent the exact current canonical generation. */
internal fun galleryStartupStampCompatible(expected:PhoneStoreStamp,current:PhoneStoreStamp,writing:Boolean):Boolean =
    expected.versions!=null && expected.versions==current.versions &&
        (!writing || (expected.generation!=null && expected.generation==current.generation))

/** Bounded first-screen warmup: quick access covers, album covers, and
 * the first grid page. Stable deduplication by the committed media ID. */
internal fun startupThumbnailCandidates(rows: List<StartupMedia>, albums: List<StartupAlbum>,
    settings: com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSettings? = null): List<StartupMedia> {
    val byId = rows.associateBy { it.id }
    val excluded = settings?.excludedFromMedia.orEmpty()
    val visible = rows.filter { row ->
        (row.folder == null || "folder:${row.folder}" !in excluded) &&
            (row.bucket == null || "device:${row.bucket}" !in excluded)
    }
    val first = visible.take(36)
    val ordered = if (settings == null) albums else {
        val byKey = albums.associateBy { it.key }
        com.domenota.medialoader.ui.screens.gallery.orderedGalleryAlbums(albums.map {
            com.domenota.medialoader.ui.screens.gallery.GalleryAlbum(it.key,it.name,it.origin,it.count,null)
        },settings).filter { it.key !in settings.hiddenAlbums }
            .sortedBy { it.key !in settings.quickAlbums }.mapNotNull { byKey[it.key] }
    }
    val coverRows = ordered.mapNotNull { it.coverId?.let(byId::get) }
    val recent = listOfNotNull(visible.maxByOrNull { it.date },
        rows.filter { it.type == com.domenota.medialoader.core.model.MediaType.VIDEO }.maxByOrNull { it.date },
        rows.filter { it.favorite }.maxByOrNull { it.date })
    return (first + recent + coverRows.take(12)).asSequence()
        .filter { it.version != null && it.physical != null }
        .distinctBy { it.id }.take(48).toList()
}

/** Only the already-admitted public slice can enter the persistent preview.
 * Scoped/hidden album summaries may contain legitimate explicit-only counts,
 * but are deliberately excluded rather than persisted as public metadata. */
internal data class GalleryStartupPayload(val rows:List<StartupMedia>,val albums:List<StartupAlbum>,val complete:Boolean)

internal fun galleryStartupPublicPayload(inventory:GalleryBrowseInventory,refs:List<LibraryMediaRef>,
    basis:GalleryStartupBasis,pictures:PhoneLibraryState):GalleryStartupPayload {
    val byId=refs.associateBy{it.item.id}
    val archivedByUri=basis.archive.groupBy{it.savedUri}
    val excluded=basis.visibility.policy.excludedFolders
    val rows=inventory.media.mapNotNull { row ->
        val uri=row.savedUri?:return@mapNotNull null
        val folder=inventory.catalog[row.id]?.folderId
        if(row.isPrivate||row.hidden||folder in excluded||
            SimpleArchivePolicy.isArchived(archivedByUri[uri].orEmpty(),
                SimpleArchiveCandidate(row.id,uri,row.mediaType,row.sizeBytes)))return@mapNotNull null
        val ref=byId[row.id]?.takeIf{it.item==row}?:return@mapNotNull null
        if(collectionRefBlocked(ref,basis.privacy)||basis.visibility.excluded(ref))return@mapNotNull null
        val physical=ref.aliases.singleOrNull{it.startsWith("file-stat:")}
        val version=galleryThumbnailVersion(row,pictures.fingerprints[uri],physical)
        StartupMedia(row.id,uri,row.originalName,row.mediaType,row.sizeBytes,row.createdAtEpochMillis,
            folder,inventory.buckets[row.id]?.id,inventory.catalog[row.id]?.isFavorite==true,version,physical)
    }
    val albums=inventory.albums.filterNot {
        it.key.startsWith("folder:")&&it.key.removePrefix("folder:") in excluded
    }.map { StartupAlbum(it.key,it.name,it.origin,it.count,it.cover?.id) }
    val ids=rows.mapTo(HashSet()){it.id}
    val complete=rows.size==inventory.media.size&&ids.size==rows.size&&
        albums.all{it.count in 0..rows.size&&(it.coverId==null||it.coverId in ids)}
    return GalleryStartupPayload(rows,albums,complete)
}

@Composable
internal fun rememberGalleryStartupDisplay(source:LibrarySource,foreground:Boolean,model:LibraryViewModel,
    privacy:Set<String>?,visibility:FolderVisibilityLibraryGuard?,history:CollectionHistorySnapshot?,
    folders:List<CatalogFolderEntity>,archive:List<SimpleArchiveRecord>?,epoch:Long,pictures:PhoneLibraryState,
    inventory:GalleryBrowseInventory,complete:Boolean,appComplete:Boolean,refs:List<LibraryMediaRef>,
    prepareInitialGrid:Boolean=false):GalleryStartupDisplay? {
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
        visibility.policy.unknownPending -> "VISIBILITY_UNKNOWN"
        visibility.policy.pendingFolder!=null||visibility.policy.pendingMembers.isNotEmpty() -> "VISIBILITY_TRANSFER_PENDING"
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
    val latestScanning by rememberUpdatedState(scanning)
    val latestAppComplete by rememberUpdatedState(appComplete)
    val latestPrepareInitialGrid by rememberUpdatedState(prepareInitialGrid)
    // Provider refreshes must not cancel an already-admitted public preview.
    var display by remember(basis,source,foreground){mutableStateOf<GalleryStartupDisplay?>(null)}
    var admittedProof by remember(basis,source,foreground){mutableStateOf<GalleryStartupProof?>(null)}
    // Keep an admitted preview through the catalogue -> prepared-grid handoff.
    // The screen stops displaying it as soon as the canonical grid can draw.
    var lastCommitted by remember(cache,source,basis){mutableStateOf<Pair<GalleryStartupProof,GalleryBrowseInventory>?>(null)}
    // A provider revision retries a missed early read, but does not discard an
    // admitted frame or repeat the snapshot query on a routine refresh.
    LaunchedEffect(basis,source,foreground,complete) {
        val expected=basis?:return@LaunchedEffect
        if(!foreground||complete)return@LaunchedEffect
        // Sequential revision observation: a provider notification retries a
        // miss, but cannot cancel a valid in-flight first-screen SQL read.
        snapshotFlow { latestRevision }.collect {
            val prior=admittedProof
            if(display?.valid()==true&&prior!=null&&model.galleryStartupProofCurrent(expected,prior))
                return@collect
            display=null
            admittedProof=null
            val started=android.os.SystemClock.elapsedRealtime()
            fun valid()=latestBasis==expected&&latestSource==source&&
                latestForeground&&model.galleryStartupStillAllowed(expected)
            val prepared=coroutineScope {
                val settings=async(Dispatchers.IO) {
                    com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSettingsStore(context)
                        .load(source.name).excludedFromMedia
                }
                val proof=model.galleryStartupProof(expected,false)
                if(proof==null) { settings.cancel(); null } else proof to settings.await()
            }?:return@collect
            val (proof,excluded)=prepared
            val snapshot=cache.read(source,proof.fence,excluded,::valid)
            if(snapshot==null) {
                com.domenota.medialoader.core.logging.AppLog.i("Library",
                    "Gallery startup cache miss · source=$source · reason=NO_EXACT_SNAPSHOT_OR_REVOKED · ms=${android.os.SystemClock.elapsedRealtime()-started}")
                return@collect
            }
            // On a normal cached launch prepare the first viewport's small
            // frames before publishing the grid. Bounded and cache-only:
            // a missing frame never triggers an original decode here.
            val primed=java.util.concurrent.ConcurrentHashMap<StartupMedia,PreparedStartupThumbnail>()
            if(latestPrepareInitialGrid&&valid()) {
                val candidates=snapshot.first.take(32)
                val primeStart=SystemClock.elapsedRealtime()
                val gate=Semaphore(6)
                withTimeoutOrNull(180L) {
                    coroutineScope {
                        candidates.map { media -> async(Dispatchers.IO) {
                            gate.withPermit {
                                val version=media.version?:return@withPermit
                                val epoch=GalleryThumbnailDiskFence.generation(version)
                                try {
                                    if(valid()&&model.galleryStartupVerifyPublicMedia(expected,media)&&valid()) {
                                        val verifiedAt=SystemClock.elapsedRealtime()
                                        val frame=readCachedGalleryQuickThumbnail(context,media.uri,media.row().toUi().kind,version)
                                        if(frame!=null&&valid()&&GalleryThumbnailDiskFence.current(epoch))
                                            primed[media]=PreparedStartupThumbnail(frame,epoch,verifiedAt)
                                    }
                                }catch(e:CancellationException){throw e}
                                catch(_:Exception){ /* Normal cell verification and decoding remain available. */ }
                            }
                        }}.awaitAll()
                    }
                }
                com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-startup-prime",
                    "Gallery startup first screen prime · ready=${primed.size} · candidates=${candidates.size} · ms=${SystemClock.elapsedRealtime()-primeStart}")
            }
            if(!valid()||!model.galleryStartupProofCurrent(expected,proof)) {
                com.domenota.medialoader.core.logging.AppLog.i("Library",
                    "Gallery startup cache miss · source=$source · reason=PROOF_CHANGED")
                return@collect
            }
            admittedProof=proof
            display=GalleryStartupDisplay(snapshot,::valid,verify={ media->
                valid()&&model.galleryStartupVerifyPublicMedia(expected,media)&&valid()
            },page={ selection,offset->
                if(!valid()||!model.galleryStartupProofCurrent(expected,proof))null
                else cache.readPage(source,proof.fence,selection,offset,excluded,::valid)
                    ?.takeIf{valid()&&model.galleryStartupProofCurrent(expected,proof)}
            },excludedFromMedia=excluded,preparedQuick=primed.toMap())
            com.domenota.medialoader.core.logging.AppLog.i("Library",
                "Gallery startup cache ready · source=$source · albums=${snapshot.albums.size} · media=${snapshot.total} · ms=${android.os.SystemClock.elapsedRealtime()-started}")
        }
    }
    LaunchedEffect(basis,source,pictures.revision,inventory,complete,appComplete,scanning,foreground) {
        val expected=basis?:return@LaunchedEffect
        if(!foreground||!complete||!appComplete||scanning) {
            if(foreground)com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-startup-writer-wait",
                "Gallery startup writer deferred · complete=$complete · appComplete=$appComplete · scanning=$scanning")
            return@LaunchedEffect
        }
        // Restore the 267 first-paint quiet period. Don't start speculative
        // maintenance while the viewer or another mode is active.
        delay(400L)
        val expectedRevision=pictures.revision
        fun valid()=latestBasis==expected&&latestSource==source&&latestInventory===inventory&&latestComplete&&
            latestAppComplete&&latestForeground&&!latestScanning&&latestRevision==expectedRevision&&
            model.galleryStartupStillAllowed(expected)
        if(!valid())return@LaunchedEffect
        val previous=lastCommitted
        if(previous!=null&&previous.second===inventory&&model.galleryStartupProofCurrent(expected,previous.first,writing=true)) {
            com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-startup-write-reuse",
                "Gallery startup cache write skipped · source=$source · reason=UNCHANGED_COMMITTED")
            return@LaunchedEffect
        }
        val payload=withContext(Dispatchers.Default) {
            galleryStartupPublicPayload(inventory,refs,expected,pictures)
        }
        // Thumbnail preparation is a sibling of the snapshot writer. A failed
        // proof/transaction must not suppress otherwise verified public frames.
        coroutineScope {
            launch {
                delay(700L)
                val settings=withContext(Dispatchers.IO) {
                    com.domenota.medialoader.ui.screens.gallery.GalleryAlbumSettingsStore(context).load(source.name)
                }
                val candidates=withContext(Dispatchers.Default) {
                    startupThumbnailCandidates(payload.rows,payload.albums,settings)
                }
                val warmStarted=android.os.SystemClock.elapsedRealtime()
                var attempted=0
                var ready=0
                // Work in bounded batches instead of abandoning every
                // remaining cover when a two-second timer expires.
                for(batch in candidates.chunked(8)) {
                    if(!valid())break
                    for(row in batch) {
                        if(!valid())break
                        val version=row.version?:continue
                        if(!model.galleryStartupVerifyPublicMedia(expected,row)||!valid())continue
                        attempted++
                        if(prepareGalleryQuickThumbnail(context,row.uri,row.row().toUi().kind,version)!=null)ready++
                    }
                    delay(100L)
                }
                val completed=valid()
                if(valid())com.domenota.medialoader.core.logging.AppLog.i("Library",
                    "Gallery startup thumbnails · source=$source · candidates=${candidates.size} · attempted=$attempted · ready=$ready · completed=$completed · ms=${android.os.SystemClock.elapsedRealtime()-warmStarted}")
            }
            if(!payload.complete) {
                com.domenota.medialoader.core.logging.AppLog.i("Library",
                    "Gallery startup cache write skipped · source=$source · reason=INCOMPLETE_PUBLIC_PAYLOAD · rows=${payload.rows.size} · expectedRows=${inventory.media.size} · albums=${payload.albums.size}")
                return@coroutineScope
            }
            // A MediaStore generation can settle after the canonical screen
            // becomes ready. Retry only while the identical public inventory
            // and every existing guard remain current; never certify stale rows.
            for(attempt in 1..3) {
                if(!valid())break
                val proof=model.galleryStartupProof(expected,true)
                if(proof!=null&&valid()&&model.galleryStartupProofCurrent(expected,proof,writing=true)) {
                    val writeStarted=android.os.SystemClock.elapsedRealtime()
                    val written=cache.write(source,proof.fence,payload.rows,payload.albums,::valid)
                    if(written&&valid())lastCommitted=proof to inventory
                    com.domenota.medialoader.core.logging.AppLog.i("Library",
                        "Gallery startup cache write · source=$source · committed=$written · albums=${payload.albums.size} · media=${payload.rows.size} · ms=${android.os.SystemClock.elapsedRealtime()-writeStarted} · attempt=$attempt")
                    if(written)break
                }
                if(attempt<3&&valid()) {
                    com.domenota.medialoader.core.logging.AppLog.verboseSampled("Library","gallery-startup-write-retry",
                        "Gallery startup cache retry · source=$source · attempt=${attempt+1}")
                    delay(attempt*350L)
                }
            }
        }
    }
    return display?.takeIf{foreground&&it.valid()}
}
