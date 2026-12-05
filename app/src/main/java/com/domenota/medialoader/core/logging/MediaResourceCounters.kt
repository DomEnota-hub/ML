package com.domenota.medialoader.core.logging

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Counts known owned resources; native heap is process-wide, not attributable per decoder. */
internal object MediaResourceCounters {
    private val galleryPlayers = AtomicInteger()
    private val posterDecodes = AtomicInteger()
    private val ocrBitmapBytes = AtomicLong()
    fun playerOpened() { galleryPlayers.incrementAndGet() }
    fun playerClosed() { galleryPlayers.decrementAndGet() }
    fun posterStarted() { posterDecodes.incrementAndGet() }
    fun posterFinished() { posterDecodes.decrementAndGet() }
    fun ocrAllocated(bytes: Long) { ocrBitmapBytes.addAndGet(bytes) }
    fun ocrReleased(bytes: Long) { ocrBitmapBytes.addAndGet(-bytes) }
    fun snapshot() = "galleryPlayers=${galleryPlayers.get()} posterDecodes=${posterDecodes.get()} ocrBitmapBytes=${ocrBitmapBytes.get()}"
}
