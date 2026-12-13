package com.domenota.medialoader.ui.components

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticState
import java.util.WeakHashMap

internal fun privateCaptureAllowed(sdk:Int,scope:Boolean,authorized:Boolean,resumed:Boolean,
    activityFocused:Boolean,ownedDialogFocused:Boolean,locked:Boolean,inheritedSecure:Boolean,
    state:PrivateDiagnosticState):Boolean =
    sdk>=33&&scope&&authorized&&resumed&&(activityFocused||ownedDialogFocused)&&!locked&&
        !inheritedSecure&&state.active&&state.screenshots&&state.foreground

/** One owner of the private window policy. Pause/focus loss apply synchronously, before composition.
 * Only explicitly registered private dialog windows may substitute for activity focus. */
internal class PrivateWindowProtection(private val activity:Activity,
    private val liveAuthorized:(()->Boolean)?=null,
    private val liveDiagnostic:(()->PrivateDiagnosticState)?=null) {
    private val inheritedSecure=activity.window.isSecure()
    private var privateScope=false
    private var unlocked=false
    private var resumed=false
    private var focused=false
    private var diagnostic=PrivateDiagnosticState()
    private val dialogs=mutableSetOf<Window>()
    private var lastDecision:String?=null
    private var closed=false
    private var publicRecentsCandidate=false
    private var publicRecentsSettled=false
    private var lastRecentsDecision:String?=null
    private val protectedSurfaces=mutableSetOf<Any>()
    private val recents=RecentsSnapshotGate(::recentsSafe,{resumed&&focused},::afterRenderedFrame) { enabled ->
        if(Build.VERSION.SDK_INT>=33)activity.setRecentsScreenshotEnabled(enabled)
        AppLog.d("Privacy","RECENTS_CAPTURE enabled=$enabled")
    }
    init {
        owners[activity]=this
        if(Build.VERSION.SDK_INT>=33)activity.setRecentsScreenshotEnabled(false)
    }
    // Route changes revoke synchronously. A later safe composition may enable
    // only after a public frame has actually been submitted to the renderer.
    fun invalidateRecents(){publicRecentsCandidate=false;publicRecentsSettled=false;refreshRecents(false)}
    fun setPublicRecentsCandidate(value:Boolean,settled:Boolean=value){publicRecentsCandidate=value;publicRecentsSettled=settled;refreshRecents(settled)}
    fun protectRecents(token:Any){protectedSurfaces.add(token);refreshRecents()}
    fun releaseRecents(token:Any){protectedSurfaces.remove(token);refreshRecents()}
    private fun recentsBlockReason():String?=when{
        Build.VERSION.SDK_INT<33->"SDK"
        closed->"CLOSED"
        privateScope->"PRIVATE_SCOPE"
        (liveAuthorized?.invoke()?:unlocked)->"PRIVATE_AUTHORIZED"
        dialogs.isNotEmpty()->"PRIVATE_DIALOG"
        protectedSurfaces.isNotEmpty()->"PROTECTED_SURFACE"
        inheritedSecure||activity.window.isSecure()->"SECURE_WINDOW"
        !publicRecentsCandidate->"ROUTE_NOT_ADMITTED"
        else->null
    }
    private fun recentsSafe():Boolean=recentsBlockReason()==null
    private fun refreshRecents(settled:Boolean=publicRecentsSettled){
        val reason=recentsBlockReason()?:when{
            !resumed||!focused->"BACKGROUND_OR_FOCUS"
            !settled->"TRANSITION"
            else->"PUBLIC_FRAME"
        }
        if(reason!=lastRecentsDecision){
            AppLog.d("Privacy","RECENTS_POLICY reason=$reason resumed=$resumed focused=$focused settled=$settled")
            lastRecentsDecision=reason
        }
        recents.refresh(settled)
    }
    private fun afterRenderedFrame(callback:()->Unit):Boolean {
        if(Build.VERSION.SDK_INT<33)return false
        val decor=activity.window.decorView
        if(!decor.isAttachedToWindow||!decor.isHardwareAccelerated||!decor.viewTreeObserver.isAlive)return false
        decor.viewTreeObserver.registerFrameCommitCallback { decor.post { callback() } }
        decor.invalidate()
        return true
    }
    fun update(scope:Boolean,authorized:Boolean,state:PrivateDiagnosticState) {
        privateScope=scope;unlocked=authorized;diagnostic=state;apply()
    }
    fun authorizationChanged(value:Boolean){unlocked=value;apply()}
    fun diagnosticsChanged(value:PrivateDiagnosticState){diagnostic=value;apply()}
    fun setResumed(value:Boolean){resumed=value;apply()}
    fun setFocused(value:Boolean){focused=value;apply()}
    fun registerDialog(window:Window){
        if(window===activity.window)return
        window.setSecure(true)
        if(closed)return
        dialogs.add(window)
        apply()
    }
    fun refreshDialog(window:Window){if(window in dialogs)apply()}
    fun unregisterDialog(window:Window){
        if(window in dialogs){window.setSecure(true);dialogs.remove(window);apply()}
    }
    private fun apply() {
        if(closed)return
        val locked=activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
        val state=liveDiagnostic?.invoke()?:diagnostic
        val authorized=liveAuthorized?.invoke()?:unlocked
        // Read real platform focus on every transition; no stale remembered dialog focus.
        val focusedDialogs=dialogs.filter { it.decorView.isAttachedToWindow&&it.decorView.hasWindowFocus() }
        val capture=privateCaptureAllowed(Build.VERSION.SDK_INT,privateScope,authorized,resumed,
            focused,focusedDialogs.isNotEmpty(),locked,inheritedSecure,state)
        activity.window.setSecure(inheritedSecure||((privateScope||dialogs.isNotEmpty())&&!capture))
        dialogs.forEach { it.setSecure(!capture||it !in focusedDialogs) }
        refreshRecents()
        // Diagnostic evidence contains policy booleans only, never names, paths, or private IDs.
        if((privateScope||dialogs.isNotEmpty())&&(state.active||lastDecision!=null)){
            val decision="scope=$privateScope unlocked=$authorized resumed=$resumed activityFocus=$focused dialogFocus=${focusedDialogs.isNotEmpty()} locked=$locked inherited=$inheritedSecure active=${state.active} screenshots=${state.screenshots} foreground=${state.foreground} sdk=${Build.VERSION.SDK_INT} allowed=$capture secure=${activity.window.isSecure()} dialogSecure=${focusedDialogs.all { it.isSecure() }}"
            if(decision!=lastDecision)AppLog.i("Privacy","CAPTURE_POLICY $decision")
            lastDecision=if(state.active)decision else null
        }else lastDecision=null
    }
    fun close(){
        closed=true
        refreshRecents()
        if(owners[activity]===this)owners.remove(activity)
        // Disposal may happen while private content is still the last rendered frame.
        if(privateScope||inheritedSecure||dialogs.isNotEmpty())activity.window.setSecure(true)
        dialogs.forEach { it.setSecure(true) };dialogs.clear()
    }
    companion object {
        private val owners=WeakHashMap<Activity,PrivateWindowProtection>()
        fun owner(activity:Activity?)=activity?.let(owners::get)
        fun pause(activity:Activity){owners[activity]?.setResumed(false)}
        fun focus(activity:Activity,value:Boolean){owners[activity]?.setFocused(value)}
    }
}

/** Opt in from inside a known private dialog, not from arbitrary focus-loss events. */
@Composable
internal fun PrivateCaptureDialogWindow(){
    val view=LocalView.current
    val window=(view.parent as? DialogWindowProvider)?.window
    val owner=PrivateWindowProtection.owner(privateDialogActivity(view.context))
    DisposableEffect(window,owner,view){
        if(window!=null){
            window.setSecure(true)
            owner?.registerDialog(window)
        }
        val focusListener=ViewTreeObserver.OnWindowFocusChangeListener { window?.let { owner?.refreshDialog(it) } }
        val attachListener=object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){window?.let { owner?.registerDialog(it) }}
            override fun onViewDetachedFromWindow(v:View){window?.setSecure(true);window?.let { owner?.unregisterDialog(it) }}
        }
        val observer=view.viewTreeObserver
        observer.addOnWindowFocusChangeListener(focusListener)
        view.addOnAttachStateChangeListener(attachListener)
        onDispose {
            if(observer.isAlive)observer.removeOnWindowFocusChangeListener(focusListener)
            val current=view.viewTreeObserver
            if(current!==observer&&current.isAlive)current.removeOnWindowFocusChangeListener(focusListener)
            view.removeOnAttachStateChangeListener(attachListener)
            window?.setSecure(true);window?.let { owner?.unregisterDialog(it) }
        }
    }
    // Compose's inherited secure flag can be refreshed on recomposition as well.
    SideEffect { window?.let { if(owner==null)it.setSecure(true) else owner.refreshDialog(it) } }
}

/** Same-window sensitive surfaces (including the journal) never become a task snapshot. */
@Composable
internal fun ProtectRecentsSurface(){
    val owner=PrivateWindowProtection.owner(privateDialogActivity(LocalView.current.context))
    val token=androidx.compose.runtime.remember { Any() }
    DisposableEffect(owner,token){
        owner?.protectRecents(token)
        onDispose { owner?.releaseRecents(token) }
    }
}

private tailrec fun privateDialogActivity(context:Context):Activity?=when(context){
    is Activity->context
    is ContextWrapper->privateDialogActivity(context.baseContext)
    else->null
}
private fun Window.isSecure()=attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0
private fun Window.setSecure(secure:Boolean){
    if(secure!=isSecure()){
        if(secure)addFlags(WindowManager.LayoutParams.FLAG_SECURE)else clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}
