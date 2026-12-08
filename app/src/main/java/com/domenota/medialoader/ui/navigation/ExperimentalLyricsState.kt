package com.domenota.medialoader.ui.navigation

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import com.domenota.medialoader.data.playback.alignment.ExperimentalLyricsAccess

@Composable
internal fun rememberExperimentalLyrics(context:Context):Boolean {
    val prefs=remember(context){ExperimentalLyricsAccess.preferences(context)}
    var enabled by remember(prefs){mutableStateOf(ExperimentalLyricsAccess.allowed(prefs))}
    DisposableEffect(prefs){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,_->enabled=ExperimentalLyricsAccess.allowed(prefs)}
        prefs.registerOnSharedPreferenceChangeListener(listener)
        enabled=ExperimentalLyricsAccess.allowed(prefs)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return enabled
}
