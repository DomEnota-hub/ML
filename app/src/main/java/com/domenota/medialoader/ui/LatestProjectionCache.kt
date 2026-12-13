package com.domenota.medialoader.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Retains one immutable source generation, never a visibility-filtered/public result. */
internal class LatestProjectionCache<K, V> {
    private data class Entry<K, V>(val key: K, val value: V)
    private val mutex = Mutex()
    private var entry: Entry<K, V>? = null
    suspend fun get(key: K, build: suspend () -> V): V = mutex.withLock {
        entry?.takeIf { it.key == key }?.let { return@withLock it.value }
        build().also { entry = Entry(key, it) }
    }
}

/** A kind owns its worker, not the combined-index collector. A new audio
 * generation cannot cancel a matching visual task. Only the exact requested
 * key may be awaited; a new key cancels the previous task for THIS kind. */
internal class LatestKindTask<K, V>(private val scope: CoroutineScope) {
    private data class Entry<K, V>(val key: K, val task: Deferred<V>)
    private val mutex = Mutex()
    private var entry: Entry<K, V>? = null

    suspend fun get(key: K, onReuse: () -> Unit = {}, build: suspend () -> V): V {
        val task = mutex.withLock {
            val current = entry
            if (current != null && current.key == key && !current.task.isCancelled) {
                onReuse()
                current.task
            } else {
                current?.task?.cancel()
                scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { build() }
                    .also { entry = Entry(key, it) }
            }
        }
        return task.await()
    }

    suspend fun clear() = mutex.withLock {
        entry?.task?.cancel()
        entry = null
    }
}
