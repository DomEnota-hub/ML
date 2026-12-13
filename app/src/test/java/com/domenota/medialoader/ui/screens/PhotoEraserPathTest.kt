package com.domenota.medialoader.ui.screens

import androidx.compose.ui.geometry.Offset
import com.domenota.medialoader.data.editor.PhotoPoint
import org.junit.Assert.*
import org.junit.Test

class PhotoEraserPathTest {
    @Test fun drawingViewportKeepsImagePointUnderFingersAndBoundsPan() {
        val base = photoCanvasRect(400f, 600f, 400, 600)
        val start = Offset(160f, 240f)
        val target = Offset(180f, 270f)
        val zoomed = PhotoDrawingViewport().transform(base, 400f, 600f, start, target, 2f)
        assertEquals(2f, zoomed.zoom, 0f)
        val point = zoomed.rect(base).normalize(target.x, target.y)
        assertEquals(.4f, point.x, .0001f)
        assertEquals(.4f, point.y, .0001f)
        val moved = zoomed.transform(base, 400f, 600f, target, target + Offset(1000f, -1000f), 1f)
        assertEquals(Offset(200f, -300f), moved.offset)
        val capped = moved.transform(base, 400f, 600f, target, target, 100f)
        assertEquals(8f, capped.zoom, 0f)
        val reset = capped.transform(base, 400f, 600f, target, target, .01f)
        assertEquals(PhotoDrawingViewport(), reset)
        assertEquals(reset, reset.transform(base, 400f, 600f, target, target, Float.NaN))
        val letterbox = photoCanvasRect(400f, 600f, 400, 100)
        val letterboxZoom = PhotoDrawingViewport().transform(letterbox, 400f, 600f, target, target + Offset(10f, 80f), 2f)
        assertEquals(0f, letterboxZoom.offset.y, 0f)
    }
    @Test fun secondFingerLatchesTransformUntilGestureEnds() {
        val stroke = PhotoDrawingGestureLatch()
        assertFalse(stroke.observe(1))
        assertTrue(stroke.observe(2))
        assertTrue(stroke.observe(1))
        assertTrue(stroke.observe(0))
        assertFalse(PhotoDrawingGestureLatch().observe(1))
    }
    @Test fun clipsAtBoundaryAndNeverConnectsOutsideSegments() {
        val rect=PhotoCanvasRect(100f,50f,200f,400f)
        assertNull(rect.clipSegment(Offset(20f,10f),Offset(80f,400f)))
        val entry=requireNotNull(rect.clipSegment(Offset(50f,250f),Offset(200f,250f)))
        assertEquals(PhotoPoint(0f,.5f),entry.first)
        assertEquals(PhotoPoint(.5f,.5f),entry.second)
        val exit=requireNotNull(rect.clipSegment(Offset(200f,250f),Offset(350f,250f)))
        assertEquals(PhotoPoint(1f,.5f),exit.second)
    }
}
