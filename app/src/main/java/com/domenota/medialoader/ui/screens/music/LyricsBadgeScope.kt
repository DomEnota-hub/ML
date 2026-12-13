package com.domenota.medialoader.ui.screens.music

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.DownloadState
import com.domenota.medialoader.core.model.MediaType
import com.domenota.medialoader.data.library.LibraryMediaRef
import com.domenota.medialoader.data.playback.PublicMediaIdentity

/** Access is supplied only by the live, public catalog projection. */
internal class LyricsBadgeScope(
    private val refs:Map<String,LibraryMediaRef>,private val blocked:Set<String>,
    val privacyEpoch:Long,val accessEpoch:Long,val scanEpoch:Int,
    val archiveRevision:Long
) {
    fun ref(track:DownloadEntity):LibraryMediaRef? {
        val uri=track.savedUri ?: return null
        if(track.isPrivate||track.hidden||track.state!=DownloadState.COMPLETED||track.mediaType!=MediaType.AUDIO)return null
        val ref=refs[track.id]?.takeIf{it.item.savedUri==uri&&!it.item.isPrivate&&!it.item.hidden&&
            it.item.mediaType==MediaType.AUDIO&&it.item.state==DownloadState.COMPLETED} ?: return null
        if((ref.aliases+ref.key+track.id+listOfNotNull(ref.appDownloadId)+PublicMediaIdentity.uriKeys(uri)).any{it in blocked})return null
        return ref
    }
    companion object {
        /** Build the lookup once per current guarded generation, on a worker.
         * Canonical item IDs have the same precedence as the former map union. */
        fun build(aliases:Map<String,LibraryMediaRef>,publicRefs:List<LibraryMediaRef>,blocked:Set<String>,
            privacyEpoch:Long,accessEpoch:Long,scanEpoch:Int,archiveRevision:Long):LyricsBadgeScope =
            LyricsBadgeScope((aliases+publicRefs.associateBy{it.item.id}).filterValues{it.item.mediaType==MediaType.AUDIO},
                blocked,privacyEpoch,accessEpoch,scanEpoch,archiveRevision)
    }
}
