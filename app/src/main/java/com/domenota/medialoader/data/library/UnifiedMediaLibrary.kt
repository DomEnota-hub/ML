package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.model.DownloadState

/** Linear identity grouping: duplicate names or file sizes are deliberately not identities. */
object UnifiedMediaLibrary {
    internal val order = compareByDescending<LibraryMediaRef> { it.item.createdAtEpochMillis }.thenBy { it.key }

    fun merge(app: List<LibraryMediaRef>, phone: List<LibraryMediaRef>, privateKeys: Set<String>): List<LibraryMediaRef> =
        components(app + phone).mapNotNull { resolve(it, privateKeys) }.sortedWith(order)

    internal fun components(refs: List<LibraryMediaRef>): List<List<LibraryMediaRef>> {
        val parents = IntArray(refs.size) { it }
        fun root(index: Int): Int {
            var current = index
            while (parents[current] != current) {
                parents[current] = parents[parents[current]]
                current = parents[current]
            }
            return current
        }
        val owners = HashMap<String, Int>()
        refs.forEachIndexed { index, ref ->
            fun connect(alias: String) {
                val previous = owners.putIfAbsent(alias, index)
                if (previous != null) parents[root(index)] = root(previous)
            }
            ref.aliases.forEach(::connect)
            if (ref.key !in ref.aliases) connect(ref.key)
            if (ref.item.id != ref.key && ref.item.id !in ref.aliases) connect(ref.item.id)
        }
        return refs.indices.groupBy(::root).values.map { indices -> indices.map { refs[it] } }
    }

    internal fun identities(group: List<LibraryMediaRef>): Set<String> =
        buildSet { group.forEach { addAll(it.aliases); add(it.key); add(it.item.id) } }

    internal fun resolve(group: List<LibraryMediaRef>, privateKeys: Set<String>,
        aliases: Set<String> = identities(group)): LibraryMediaRef? {
        if (group.any { it.item.isPrivate } || aliases.any { it in privateKeys }) return null
        val primary = group.asSequence().filter { !it.item.hidden && it.item.state == DownloadState.COMPLETED && !it.item.savedUri.isNullOrBlank() }
            .minWithOrNull(compareBy<LibraryMediaRef> { it.appDownloadId == null }.thenBy { it.key })
            ?: return null
        return primary.copy(aliases = aliases,
            deviceAlbumId = group.firstNotNullOfOrNull { it.deviceAlbumId },
            deviceAlbumName = group.firstNotNullOfOrNull { it.deviceAlbumName })
    }
}
