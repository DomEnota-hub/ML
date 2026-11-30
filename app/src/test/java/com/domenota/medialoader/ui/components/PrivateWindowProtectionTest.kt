package com.domenota.medialoader.ui.components

import android.app.Activity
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
    private fun assertSecure(activity:Activity,value:Boolean) {
        assertEquals(value,activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }
}
