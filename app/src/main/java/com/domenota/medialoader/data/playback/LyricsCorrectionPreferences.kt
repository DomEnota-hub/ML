package com.domenota.medialoader.data.playback

import android.content.Context

internal class LyricsCorrectionPreferences(context:Context) {
    private val prefs=context.applicationContext.getSharedPreferences("music_lyrics_ui",Context.MODE_PRIVATE)
    fun read():Long=LyricsCorrectionSteps.normalize(runCatching{prefs.getLong("correction_step_ms",LyricsCorrectionSteps.DEFAULT_MS)}.getOrDefault(LyricsCorrectionSteps.DEFAULT_MS))
    fun save(step:Long) {
        prefs.edit().putLong("correction_step_ms",LyricsCorrectionSteps.normalize(step)).apply()
    }
}
