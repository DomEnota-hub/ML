package com.domenota.medialoader.data.playback.alignment

import android.content.Context
import android.content.SharedPreferences
import com.domenota.medialoader.BuildConfig
import com.domenota.medialoader.ui.navigation.JournalAccess

/** Opt-in for this build only. Developer mode alone never starts research work. */
internal object ExperimentalLyricsAccess {
    const val KEY="experimental_lyrics_version"
    fun preferences(context:Context):SharedPreferences=context.getSharedPreferences("ui",Context.MODE_PRIVATE)
    fun allowed(prefs:SharedPreferences):Boolean = JournalAccess.allowed(prefs) &&
        prefs.getInt(KEY,-1)==BuildConfig.VERSION_CODE
    fun allowed(context:Context):Boolean=allowed(preferences(context))
    fun setEnabled(context:Context,enabled:Boolean) {
        val prefs=preferences(context)
        if(enabled && JournalAccess.allowed(prefs))prefs.edit().putInt(KEY,BuildConfig.VERSION_CODE).apply()
        else {
            prefs.edit().remove(KEY).apply()
            LyricsAlignmentCoordinator.revoke(context)
        }
        if(allowed(prefs))LyricsAlignmentCoordinator.initialize(context)
    }
}
