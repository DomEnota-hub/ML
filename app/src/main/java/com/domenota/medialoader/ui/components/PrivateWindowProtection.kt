package com.domenota.medialoader.ui.components

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.view.WindowManager
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticState
import java.util.WeakHashMap

/** One owner of the private window policy. Pause/focus loss apply synchronously, before composition. */
internal class PrivateWindowProtection(private val activity:Activity,
    private val liveAuthorized:(()->Boolean)?=null,
    private val liveDiagnostic:(()->PrivateDiagnosticState)?=null) {
    private val inheritedSecure=activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    private var privateScope=false
    private var unlocked=false
    private var resumed=false
    private var focused=false
    private var diagnostic=PrivateDiagnosticState()
    init {
        owners[activity]=this
        if(Build.VERSION.SDK_INT>=33)activity.setRecentsScreenshotEnabled(false)
    }
    fun update(scope:Boolean,authorized:Boolean,state:PrivateDiagnosticState) {
        privateScope=scope;unlocked=authorized;diagnostic=state;apply()
    }
    fun authorizationChanged(value:Boolean){unlocked=value;apply()}
    fun diagnosticsChanged(value:PrivateDiagnosticState){diagnostic=value;apply()}
    fun setResumed(value:Boolean){resumed=value;apply()}
    fun setFocused(value:Boolean){focused=value;apply()}
    private fun apply() {
        val locked=activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        val state=liveDiagnostic?.invoke()?:diagnostic
        val authorized=liveAuthorized?.invoke()?:unlocked
        val capture=Build.VERSION.SDK_INT>=33&&authorized&&resumed&&focused&&!locked&&
            state.active&&state.screenshots&&state.foreground
        if(inheritedSecure||(privateScope&&!capture))activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    fun close(){
        if(owners[activity]===this)owners.remove(activity)
        // Disposal may happen while private content is still the last rendered frame.
        // The next owner can release the flag once it knows the actual route.
        if(privateScope||inheritedSecure)activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    companion object {
        private val owners=WeakHashMap<Activity,PrivateWindowProtection>()
        fun pause(activity:Activity){owners[activity]?.setResumed(false)}
        fun focus(activity:Activity,value:Boolean){owners[activity]?.setFocused(value)}
    }
}
