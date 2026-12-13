package com.domenota.medialoader.data.playback.alignment

import android.content.Context
import android.content.SharedPreferences

/** Stable feature: retain the legacy API/key for callers and installed data migration.
 * Media admission, explicit user start, cancellation and model verification remain independent. */
@Suppress("UNUSED_PARAMETER")
internal object ExperimentalLyricsAccess {
    const val KEY="experimental_lyrics_version"
    fun preferences(context:Context):SharedPreferences=context.getSharedPreferences("ui",Context.MODE_PRIVATE)
    fun allowed(prefs:SharedPreferences):Boolean=true
    fun allowed(context:Context):Boolean=true
    fun setEnabled(context:Context,enabled:Boolean) {
        preferences(context).edit().remove(KEY).apply()
        LyricsAlignmentCoordinator.initialize(context)
    }
}
