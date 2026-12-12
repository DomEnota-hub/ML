package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.database.DownloadEntity
import com.domenota.medialoader.core.model.MediaType

/** Volumes and counters must be comparable before any row identity is reused. */
internal fun providerGenerationFloor(before: String?, after: String?): Long? {
    fun parse(value: String?): Map<String, Long>? {
        if (value == null) return null
        val result = linkedMapOf<String, Long>()
        for (entry in value.split('|')) {
            val volume = entry.substringBeforeLast(':', "")
            val generation = entry.substringAfterLast(':', "").toLongOrNull() ?: return null
            if (volume.isBlank() || generation < 0 || result.put(volume, generation) != null) return null
        }
        return result
    }
    val old = parse(before) ?: return null
    val next = parse(after) ?: return null
    if (old.keys != next.keys || old.any { (volume, generation) -> next.getValue(volume) < generation }) return null
    // A minimum may over-query old rows on another volume, but cannot omit changes.
    return old.values.minOrNull()
}

/** Generation queries cover additions/updates. Counts detect unaddressed deletions. */
internal fun mergeVisualProviderDelta(previous: PhoneMediaSnapshot, changed: PhoneMediaSnapshot,
    removed: Set<String>, counts: Map<MediaType, Long>): PhoneMediaSnapshot? {
    val kinds = setOf(MediaType.PHOTO, MediaType.VIDEO)
    if (counts.keys != kinds || counts.values.any { it < 0 }) return null
    fun indexed(rows: List<DownloadEntity>): LinkedHashMap<String, DownloadEntity>? {
        val result = linkedMapOf<String, DownloadEntity>()
        for (row in rows) {
            val uri = row.savedUri ?: return null
            if (row.mediaType !in kinds || result.put(uri, row) != null) return null
        }
        return result
    }
    val old = indexed(previous.items) ?: return null
    val updates = indexed(changed.items) ?: return null
    if (!previous.identities.keys.containsAll(old.keys) || !changed.identities.keys.containsAll(updates.keys)) return null
    if (removed.any { it !in old || it in updates }) return null
    for (uri in removed) old.remove(uri)
    old.putAll(updates)
    if (kinds.any { kind -> old.values.count { it.mediaType == kind }.toLong() != counts.getValue(kind) }) return null
    val addresses = old.keys
    return PhoneMediaSnapshot(old.values.sortedWith(compareByDescending<DownloadEntity> { it.createdAtEpochMillis }.thenBy { it.id }),
        (previous.identities + changed.identities).filterKeys { it in addresses },
        (previous.fingerprints + changed.fingerprints).filterKeys { it in addresses })
}
