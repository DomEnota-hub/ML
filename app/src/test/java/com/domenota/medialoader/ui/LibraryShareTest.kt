package com.domenota.medialoader.ui

import android.content.Intent
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class LibraryShareTest {
    @Test fun repeatedOpenTapsShareOneAdmissionUntilItCompletes() {
        val gate=MediaOpenGate()
        val first=requireNotNull(gate.begin("a"))
        repeat(20){assertNull(gate.begin("a"))}
        val next=requireNotNull(gate.begin("b"))
        gate.complete(first)
        assertNull(gate.begin("b"))
        gate.complete(next)
        assertNotNull(gate.begin("b"))
    }
    @Test fun mixedSelectionHasOneChooserPayloadAndGrantsEveryUri() {
        val a=Uri.parse("content://media/external/images/media/1")
        val b=Uri.parse("content://media/external/video/media/2")
        val intent=mediaShareIntent(listOf(a to "image/jpeg",b to "video/mp4"))
        assertEquals(Intent.ACTION_SEND_MULTIPLE,intent.action)
        assertEquals("*/*",intent.type)
        assertEquals(listOf(a,b),intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM))
        assertEquals(2,intent.clipData!!.itemCount)
        assertEquals(b,intent.clipData!!.getItemAt(1).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
        assertEquals("image/*",mediaShareIntent(listOf(a to "image/jpeg",b to "image/png")).type)
        assertEquals(Intent.ACTION_SEND,mediaShareIntent(listOf(a to "image/jpeg")).action)
    }
}
