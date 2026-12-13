package com.domenota.medialoader.ui.components

import android.app.Activity
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import com.domenota.medialoader.data.privatevault.PrivateAccessManager
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticEvent
import com.domenota.medialoader.data.privatevault.privateDiagnosticSession

@Composable
internal fun PrivateDiagnosticsLifecycle(activity:Activity?,owner:LifecycleOwner,
    privateScope:Boolean,access:PrivateAccessManager,
    navController:androidx.navigation.NavHostController, publicRecentsCandidate:Boolean, publicRecentsSettled:Boolean) {
    val session=privateDiagnosticSession
    val state by session.state.collectAsState()
    val unlocked by access.state.collectAsState()
    val protection=remember(activity,access){activity?.let {
        PrivateWindowProtection(it,{access.state.value.unlocked},{session.state.value})
    }}
    SideEffect{
        protection?.update(privateScope,unlocked.unlocked,state)
        protection?.setPublicRecentsCandidate(publicRecentsCandidate,publicRecentsSettled)
    }
    DisposableEffect(navController,protection){
        val listener=androidx.navigation.NavController.OnDestinationChangedListener { _,_,_->
            protection?.invalidateRecents()
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener);protection?.invalidateRecents() }
    }
    DisposableEffect(owner,activity) {
        val resumed=owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        session.setForeground(resumed)
        protection?.setResumed(resumed)
        protection?.setFocused(activity?.hasWindowFocus()==true)
        val observer=LifecycleEventObserver { _,event->
            when(event){
                Lifecycle.Event.ON_RESUME->{session.setForeground(true);protection?.setResumed(true)}
                Lifecycle.Event.ON_PAUSE->{protection?.setResumed(false);session.setForeground(false)}
                Lifecycle.Event.ON_STOP->session.background()
                else->Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        // Main.immediate observes revocation in the same main-thread call, before recomposition.
        val authJob=owner.lifecycleScope.launch(Dispatchers.Main.immediate){
            access.state.collect { protection?.authorizationChanged(it.unlocked) }
        }
        val diagnosticJob=owner.lifecycleScope.launch(Dispatchers.Main.immediate){
            session.state.collect { protection?.diagnosticsChanged(it) }
        }
        onDispose{authJob.cancel();diagnosticJob.cancel();owner.lifecycle.removeObserver(observer);protection?.close();session.setForeground(false)}
    }
    LaunchedEffect(privateScope,unlocked){
        session.technical("navigation","STATE","privateScope=$privateScope unlocked=${unlocked.unlocked}")
        if(privateScope)session.record(if(unlocked.unlocked)PrivateDiagnosticEvent.ACCESS_OPEN else PrivateDiagnosticEvent.ACCESS_LOCKED)
    }
}
