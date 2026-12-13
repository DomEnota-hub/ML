package com.domenota.medialoader.data.library

/**
 * One independently maintained media-kind index. Inputs are complete immutable
 * generations supplied by the existing access/visibility pipeline, never raw
 * MediaStore notifications. All identities, including suppressed components,
 * participate in collision detection. This cache is RAM-only and is not an
 * access certificate.
 */
internal class IncrementalMediaIndex {
    internal enum class Work { FULL, DELTA, UNCHANGED }
    internal data class Result(
        val refs: List<LibraryMediaRef>, val identities: Set<String>,
        val work: Work, val rebuiltRows: Int,
    )
    private class Component(val rows: List<LibraryMediaRef>, val aliases: Set<String>, val resolved: LibraryMediaRef?)
    private data class Snapshot(
        val raw: List<LibraryMediaRef>, val privacy: Set<String>, val fence: Any,
        val components: List<Component>, val owners: Map<String, Component>, val result: Result,
        val rawByKey: Map<String,LibraryMediaRef>?,
    )
    private fun uniqueKeys(rows:List<LibraryMediaRef>):Map<String,LibraryMediaRef>? {
        val keyed=rows.associateBy { it.key }
        return keyed.takeIf{it.size==rows.size}
    }
    private var previous: Snapshot? = null

    /** A cancellation or a guard change cannot mutate an already returned generation. */
    @Synchronized
    fun update(raw: List<LibraryMediaRef>, privacy: Set<String>, fence: Any): Result {
        val old = previous?.takeIf { it.privacy == privacy && it.fence == fence }
        if (old != null && old.raw == raw) return old.result.copy(work = Work.UNCHANGED, rebuiltRows = 0)
        if (old == null) return full(raw, privacy, fence)

        // A one-row MediaStore delta must not hash every alias set and
        // DownloadEntity twice. For unique stable keys, compare exact rows
        // by key and check the unchanged relative order; duplicates keep
        // the original full-row set algorithm.
        val beforeKeys=old.rawByKey
        val afterKeys=uniqueKeys(raw)
        val removed:Set<LibraryMediaRef>
        val added:Set<LibraryMediaRef>
        val addedKeys:Set<String>?
        if(beforeKeys!=null&&afterKeys!=null) {
            removed=old.raw.filterTo(HashSet()){afterKeys[it.key]!=it}
            added=raw.filterTo(HashSet()){beforeKeys[it.key]!=it}
            if(removed.size+added.size>maxOf(32,raw.size/4))return full(raw,privacy,fence)
            val removedKeys=removed.mapTo(HashSet()){it.key}
            val newKeys=added.mapTo(HashSet()){it.key}
            addedKeys=newKeys
            val retainedBefore=old.raw.asSequence().filterNot{it.key in removedKeys}.map{it.key}.iterator()
            val retainedAfter=raw.asSequence().filterNot{it.key in newKeys}.map{it.key}.iterator()
            while(retainedBefore.hasNext()&&retainedAfter.hasNext()) {
                if(retainedBefore.next()!=retainedAfter.next())return full(raw,privacy,fence)
            }
            if(retainedBefore.hasNext()||retainedAfter.hasNext())return full(raw,privacy,fence)
        } else {
            val before=old.raw.toHashSet()
            val after=raw.toHashSet()
            // Duplicate records and order-sensitive first-cover selection
            // still require exactly the original merge semantics.
            if(before.size!=old.raw.size||after.size!=raw.size)return full(raw,privacy,fence)
            removed=before-after
            added=after-before
            addedKeys=null
            if(removed.size+added.size>maxOf(32,raw.size/4)||
                old.raw.filterNot{it in removed}!=raw.filterNot{it in added})return full(raw,privacy,fence)
        }

        val touched = HashSet<Component>()
        for (row in removed + added) {
            for (identity in UnifiedMediaLibrary.identities(listOf(row)))
                old.owners[identity]?.let(touched::add)
        }
        // Every old connected component touching an added/deleted identity
        // is rebuilt in full. Deleting a bridge may split it; adding a bridge
        // may join several. Previously private groups are included too.
        val affected = raw.filter { (addedKeys?.contains(it.key) ?: (it in added)) || old.owners[it.key]?.let(touched::contains) == true }
        val kept = old.components.filterNot { it in touched }
        val rebuilt = components(affected, privacy)
        val owners = HashMap(old.owners)
        for (component in touched) component.aliases.forEach { owners.remove(it) }
        for (component in rebuilt) component.aliases.forEach { owners[it] = component }
        val retainedRefs = old.result.refs.filterNot { old.owners[it.key]?.let(touched::contains) == true }
        val freshRefs = rebuilt.mapNotNull { it.resolved }.sortedWith(UnifiedMediaLibrary.order)
        return publish(raw, privacy, fence, kept + rebuilt, owners, Work.DELTA, affected.size,
            mergeSortedMediaRefs(retainedRefs, freshRefs))
    }

    @Synchronized fun clear() { previous = null }

    private fun components(raw: List<LibraryMediaRef>, privacy: Set<String>) =
        UnifiedMediaLibrary.components(raw).map { rows ->
            val aliases = UnifiedMediaLibrary.identities(rows)
            Component(rows, aliases, UnifiedMediaLibrary.resolve(rows, privacy, aliases))
        }

    private fun full(raw: List<LibraryMediaRef>, privacy: Set<String>, fence: Any): Result {
        val components = components(raw, privacy)
        val owners = buildMap { components.forEach { component ->
            component.aliases.forEach { put(it, component) }
        } }
        return publish(raw, privacy, fence, components, owners, Work.FULL, raw.size)
    }

    private fun publish(raw: List<LibraryMediaRef>, privacy: Set<String>, fence: Any,
        components: List<Component>, owners: Map<String, Component>, work: Work, rebuiltRows: Int,
        prepared: List<LibraryMediaRef>? = null): Result {
        val refs = prepared ?: components.mapNotNull { it.resolved }.sortedWith(UnifiedMediaLibrary.order)
        val result = Result(refs, owners.keys, work, rebuiltRows)
        previous = Snapshot(raw, privacy, fence, components, owners, result, uniqueKeys(raw))
        return result
    }
}

/** Separate kinds can be joined only after checking ALL raw identity groups,
 * including groups suppressed by privacy. Any cross-kind alias needs the
 * original mixed merge, with its exact original app/phone ordering. */
internal fun joinIndependentMediaKinds(visual: IncrementalMediaIndex.Result,
    audio: IncrementalMediaIndex.Result): List<LibraryMediaRef>? {
    val small = if (visual.identities.size <= audio.identities.size) visual.identities else audio.identities
    val large = if (small === visual.identities) audio.identities else visual.identities
    if (small.any(large::contains)) return null
    return mergeSortedMediaRefs(visual.refs, audio.refs)
}

/** The unaffected groups are already sorted. Sort only the changed groups,
 * then merge the two sorted sequences in linear time. */
private fun mergeSortedMediaRefs(left: List<LibraryMediaRef>, right: List<LibraryMediaRef>): List<LibraryMediaRef> {
    if (left.isEmpty()) return right
    if (right.isEmpty()) return left
    val combined = ArrayList<LibraryMediaRef>(left.size + right.size)
    var l = 0
    var r = 0
    while (l < left.size && r < right.size) {
        if (UnifiedMediaLibrary.order.compare(left[l], right[r]) <= 0) combined.add(left[l++])
        else combined.add(right[r++])
    }
    while (l < left.size) combined.add(left[l++])
    while (r < right.size) combined.add(right[r++])
    return combined
}

/** Test raw audio groups, even if their public representative is suppressed. */
internal fun visualKindIsIndependent(visual: IncrementalMediaIndex.Result, audio: List<LibraryMediaRef>): Boolean =
    audio.none { ref -> ref.key in visual.identities || ref.item.id in visual.identities ||
        ref.aliases.any(visual.identities::contains) }
