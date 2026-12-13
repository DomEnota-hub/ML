package com.domenota.medialoader.ui.screens.gallery

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GalleryLandscapeOrientationTest {
    @Test fun landscapeRotateAllowsBothPhysicalLandscapeSides() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            galleryViewerRequestedOrientation(isLandscape = false),
        )
        assertNotEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            galleryViewerRequestedOrientation(isLandscape = false),
        )
        assertNotEquals(
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            galleryViewerRequestedOrientation(isLandscape = false),
        )
    }

    @Test fun photoRotationCyclesAllFourSidesAndFitsCurrentViewport() {
        assertEquals(listOf(90,180,270,0),generateSequence(0,::nextGalleryPhotoRotation).drop(1).take(4).toList())
        assertEquals(.5f,galleryPhotoFitCorrection(100,200,100,200,90),.001f)
        assertEquals(2f,galleryPhotoFitCorrection(100,200,200,100,270),.001f)
        assertEquals(1f,galleryPhotoFitCorrection(100,200,100,200,180),.001f)
    }

    @Test fun rotationBackToPortraitIsExplicit() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            galleryViewerRequestedOrientation(isLandscape = true),
        )
    }
}
