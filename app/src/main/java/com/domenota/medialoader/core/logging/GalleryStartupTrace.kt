package com.domenota.medialoader.core.logging

import android.os.Process
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/** Aggregate timings only. First-paint markers are bounded to one per stage in a process. */
internal object GalleryStartupTrace {
    enum class Stage {
        FIRST_FRAME, PROVIDER_READ, PROVIDER_VALIDATE, VISUAL_INDEX, CATALOG,
        ALBUM_CONTENT, THUMBNAIL_DRAW, PREVIEW_DRAW, VIEWER_SELECTION, VIEWER_READY,
        PHOTO_FRAME, VIDEO_FRAME, ACTIONS_READY, ACTIONS_VERIFIED, QUICK_DRAW, DETAIL_DRAW, PREVIEW_DETAIL_DRAW, PREVIEW_VIEWPORT_READY,
    }
    private val first = ConcurrentHashMap.newKeySet<Stage>()
    fun report(stage: Stage, startedAt: Long = SystemClock.elapsedRealtime(), rows: Int = 0,
        once: Boolean = false) {
        if (!AppLog.isDetailedPerformance() || (once && !first.add(stage))) return
        val now = SystemClock.elapsedRealtime()
        AppLog.i("Library", "Gallery stage · stage=$stage · ms=${now - startedAt} · rows=$rows · processAgeMs=${now - Process.getStartElapsedRealtime()}")
    }
}
