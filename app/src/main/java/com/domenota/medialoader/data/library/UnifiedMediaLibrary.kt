package com.domenota.medialoader.data.library

import com.domenota.medialoader.core.model.DownloadState

/** Linear identity grouping: duplicate names or file sizes are deliberately not identities. */
object UnifiedMediaLibrary {
    internal val order = compareByDescending<LibraryMediaRef> { it.item.createdAtEpochMillis }.thenBy { it.key }
    private val primaryOrder = compareBy<LibraryMediaRef> { it.appDownloadId == null }.thenBy { it.key }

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
        // Build component lists directly in the original first-seen order.
        // Avoid boxed index lists followed by a second list per component.
        val groups=LinkedHashMap<Int,MutableList<LibraryMediaRef>>()
        for(index in refs.indices)groups.getOrPut(root(index)){ArrayList(1)}.add(refs[index])
        return groups.values.toList()
    }

    internal fun identities(group: List<LibraryMediaRef>): Set<String> {
        val single=group.singleOrNull()
        if(single!=null&&single.key in single.aliases&&single.item.id in single.aliases)return single.aliases
        return buildSet { group.forEach { addAll(it.aliases); add(it.key); add(it.item.id) } }
    }

    internal fun resolve(group: List<LibraryMediaRef>, privateKeys: Set<String>,
        aliases: Set<String> = identities(group)): LibraryMediaRef? {
        if (aliases.any { it in privateKeys } || group.any { it.item.isPrivate }) return null
        val single=group.singleOrNull()
        if(single!=null) {
            if(single.item.hidden||single.item.state!=DownloadState.COMPLETED||single.item.savedUri.isNullOrBlank())return null
            return if(single.aliases===aliases||single.aliases==aliases)single else single.copy(aliases=aliases)
        }
        val primary = group.asSequence().filter { !it.item.hidden && it.item.state == DownloadState.COMPLETED && !it.item.savedUri.isNullOrBlank() }
            .minWithOrNull(primaryOrder)
            ?: return null
        return primary.copy(aliases = aliases,
            deviceAlbumId = group.firstNotNullOfOrNull { it.deviceAlbumId },
            deviceAlbumName = group.firstNotNullOfOrNull { it.deviceAlbumName })
    }
}
