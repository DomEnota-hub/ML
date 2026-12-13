package com.domenota.medialoader.ui.components

import android.app.Activity
import android.app.Dialog
import android.view.WindowManager
import com.domenota.medialoader.data.privatevault.PrivateDiagnosticState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class PrivateWindowProtectionTest {
    @Test fun authorizedDiagnosticCaptureRestoresProtectionOnPauseAndManualDisable() {
        val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
        val guard=PrivateWindowProtection(activity)
        val active=PrivateDiagnosticState(active=true,detailed=true,screenshots=true,foreground=true)
        guard.setResumed(true);guard.setFocused(true)
        guard.update(true,false,active)
        assertSecure(activity,true)
        guard.update(true,true,active)
        assertSecure(activity,false)
        guard.setFocused(false);assertSecure(activity,true)
        guard.setFocused(true);assertSecure(activity,false)
        guard.setResumed(false);assertSecure(activity,true)
        guard.setResumed(true);guard.update(true,true,PrivateDiagnosticState())
        assertSecure(activity,true)
        guard.update(false,false,PrivateDiagnosticState());assertSecure(activity,false)
        guard.close()
    }
    @Test fun defaultAndLockedScreensStaySecureAndUnrelatedSecureOwnerSurvives() {
        val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val guard=PrivateWindowProtection(activity)
        guard.setResumed(true);guard.setFocused(true)
        guard.update(true,true,PrivateDiagnosticState(active=true,screenshots=true,foreground=true))
        assertSecure(activity,true)
        guard.close();assertSecure(activity,true)
    }
    @Test @Config(sdk=[28]) fun olderAndroidKeepsCaptureProtectionWithoutRecentsApi() {
        val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
        val guard=PrivateWindowProtection(activity)
        guard.setResumed(true);guard.setFocused(true)
        guard.update(true,true,PrivateDiagnosticState(active=true,screenshots=true,foreground=true))
        assertSecure(activity,true)
        guard.close()
    }
    @Test fun liveRevocationCannotBeOverriddenByStaleFocusState() {
        val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
        var authorized=true
        var state=PrivateDiagnosticState(active=true,screenshots=true,foreground=true)
        val guard=PrivateWindowProtection(activity,{authorized},{state})
        guard.setResumed(true);guard.setFocused(true);guard.update(true,true,state)
        assertSecure(activity,false)
        authorized=false
        guard.authorizationChanged(false)
        assertSecure(activity,true)
        guard.setFocused(true);assertSecure(activity,true)
        authorized=true;guard.authorizationChanged(true);assertSecure(activity,false)
        state=PrivateDiagnosticState()
        guard.diagnosticsChanged(state);assertSecure(activity,true)
        guard.setFocused(true);assertSecure(activity,true)
        guard.close()
    }
    @Test fun onlyKnownForegroundDialogMaySubstituteForActivityFocus() {
        val active=PrivateDiagnosticState(active=true,detailed=true,screenshots=true,foreground=true)
        fun permitted(sdk:Int=34,scope:Boolean=true,authorized:Boolean=true,resumed:Boolean=true,
            activityFocused:Boolean=false,dialogFocused:Boolean=true,locked:Boolean=false,
            inherited:Boolean=false,state:PrivateDiagnosticState=active)=privateCaptureAllowed(
            sdk,scope,authorized,resumed,activityFocused,dialogFocused,locked,inherited,state)
        assertTrue(permitted())
        assertTrue(permitted(activityFocused=true,dialogFocused=false))
        assertFalse(permitted(dialogFocused=false))
        assertFalse(permitted(sdk=28))
        assertFalse(permitted(scope=false))
        assertFalse(permitted(authorized=false))
        assertFalse(permitted(resumed=false))
        assertFalse(permitted(locked=true))
        assertFalse(permitted(inherited=true))
        assertFalse(permitted(state=active.copy(active=false)))
        assertFalse(permitted(state=active.copy(screenshots=false)))
        assertFalse(permitted(state=active.copy(foreground=false)))
    }
    @Test fun registeredDialogsAreSecuredOnRevocationAndDisposal() {
        val activity=Robolectric.buildActivity(Activity::class.java).setup().get()
        val guard=PrivateWindowProtection(activity)
        val window=requireNotNull(Dialog(activity).window)
        val active=PrivateDiagnosticState(active=true,screenshots=true,foreground=true)
        guard.setResumed(true);guard.setFocused(true);guard.update(true,true,active)
        guard.registerDialog(window)
        // A registered but unattached window must not be a focus substitute.
        guard.setFocused(false)
        assertSecure(activity,true)
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
        guard.setFocused(true);guard.authorizationChanged(false)
        assertSecure(activity,true)
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
        guard.update(false,false,PrivateDiagnosticState())
        assertSecure(activity,true) // The private dialog has not yet been disposed.
        guard.unregisterDialog(window)
        assertSecure(activity,false)
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
        guard.close()
        guard.registerDialog(window) // Stale composition must not re-open capture.
        assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
    }
    @Test fun publicRecentsRequiresRenderedFrameAndRevokesImmediatelyOnSensitiveTransition() {
        var safe=false
        var foreground=true
        var enabled=false
        val frames=mutableListOf<()->Unit>()
        val gate=RecentsSnapshotGate({safe},{foreground},{frames.add(it);true},{enabled=it})
        gate.refresh(false);assertFalse(enabled);assertTrue(frames.isEmpty())
        safe=true;gate.refresh(true);assertFalse(enabled)
        val stale=frames.removeAt(0)
        safe=false;gate.refresh();stale();assertFalse(enabled)
        safe=true;gate.refresh(true);frames.removeAt(0)();assertTrue(enabled)
        foreground=false;gate.refresh(false);assertTrue(enabled) // opening Recents itself
        safe=false;gate.refresh();assertFalse(enabled)
        safe=true;gate.refresh(true);assertTrue(frames.isEmpty())
        foreground=true;gate.refresh(true);val old=frames.removeAt(0)
        foreground=false;gate.refresh();old();assertFalse(enabled)
        foreground=true;gate.refresh();frames.removeAt(0)();assertTrue(enabled)
        safe=false;gate.refresh();assertFalse(enabled)
    }
    @Test fun unsettledForegroundNeverEnablesAndBackgroundScopeRevocationStillWins() {
        var safe=true
        var foreground=true
        var enabled=false
        val frames=mutableListOf<()->Unit>()
        val gate=RecentsSnapshotGate({safe},{foreground},{frames.add(it);true},{enabled=it})
        gate.refresh(false);assertTrue(frames.isEmpty())
        gate.refresh(true);frames.removeAt(0)();assertTrue(enabled)
        foreground=false;gate.refresh(false);assertTrue(enabled)
        safe=false;gate.refresh(false);assertFalse(enabled)
        safe=true;gate.refresh(true);assertFalse(enabled)
        foreground=true;gate.refresh(true);frames.removeAt(0)();assertTrue(enabled)
        gate.refresh(false);assertFalse(enabled)
    }
    private fun assertSecure(activity:Activity,value:Boolean) {
        assertEquals(value,activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
}
