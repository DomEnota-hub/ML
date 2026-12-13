package com.domenota.medialoader.data.playback

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WaveformWorkPolicyTest {
    @Test fun librarySweepRunsWithoutDozeAndStillRequiresHealthyBattery() {
        assertFalse(WaveformWorkPolicy.bulkConstraints().requiresDeviceIdle())
        assertTrue(WaveformWorkPolicy.bulkConstraints().requiresBatteryNotLow())
        assertFalse(WaveformWorkPolicy.priorityConstraints().requiresDeviceIdle())
        val manual=WaveformControl()
        assertFalse(manual.allows(0,null,false))
        assertFalse(manual.allows(0,null,true))
        val changed=WaveformControl(WaveformMode.CHANGED,4)
        assertTrue(changed.allows(4,null,false))
        assertFalse(changed.allows(4,null,true))
        assertFalse(changed.allows(3,null,false))
        assertTrue(changed.copy(mode=WaveformMode.PERIODIC).allows(4,null,true))
        val user=manual.copy(generation=5,manual="request")
        assertTrue(user.allows(5,"request",false))
        assertFalse(user.allows(5,null,false))
        assertFalse(user.allows(5,"other",false))
        assertFalse(user.copy(generation=6,manual=null).allows(5,"request",false))
    }
}
