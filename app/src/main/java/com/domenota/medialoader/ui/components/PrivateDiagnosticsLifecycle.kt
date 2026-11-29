package com.domenota.medialoader.ui.components

import android.app.Activity
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticEvent
import com.domenota.medialoader.data.privatevault.privateDiagnosticSession

/** Lifecycle for opt-in numeric diagnostics only. Never changes private access or window flags. */
@Composable
internal fun PrivateDiagnosticsLifecycle(activity:Activity?,owner:LifecycleOwner,prefs:SharedPreferences,
    journalUnlocked:Boolean,privateScope:Boolean,unlocked:Boolean) {
    val session=privateDiagnosticSession
    DisposableEffect(owner,activity,prefs) {
        session.setAutoDisable(prefs.getBoolean("private_admin_auto_disable",true))
        session.setForeground(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer=LifecycleEventObserver { _,event->
            when(event){
                Lifecycle.Event.ON_RESUME->session.setForeground(true)
                Lifecycle.Event.ON_PAUSE->session.setForeground(false)
                Lifecycle.Event.ON_STOP->if(activity?.isChangingConfigurations!=true)session.background()
                else->Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer);session.setForeground(false)}
    }
    LaunchedEffect(journalUnlocked){if(!journalUnlocked)session.deactivate()}
    LaunchedEffect(privateScope,unlocked){
        if(privateScope)session.record(if(unlocked)PrivateDiagnosticEvent.ACCESS_OPEN else PrivateDiagnosticEvent.ACCESS_LOCKED)
    }
}
