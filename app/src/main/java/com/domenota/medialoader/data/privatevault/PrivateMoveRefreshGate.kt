package com.domenota.medialoader.data.privatevault

/** Provider work is deferred; invalidating a public read is never deferred. Main-thread owner. */
internal class PrivateMoveRefreshGate<M>(
    private val moving: () -> Boolean,
    private val invalidate: (M) -> Unit,
    private val refresh: (M) -> Unit,
) {
    private val pending = linkedSetOf<M>()
    fun defer(mode: M): Boolean {
        if (!moving()) return false
        if (pending.add(mode)) invalidate(mode)
        return true
    }
    fun flush() {
        if (moving()) return
        val ready = pending.toList()
        pending.clear()
        // A new owner can acquire the batch while a refresh is being dispatched.
        ready.forEach { mode -> if (!defer(mode)) refresh(mode) }
    }
}
