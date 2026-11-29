package com.domenota.medialoader.ui.screens.gallery

import android.content.pm.ActivityInfo

/**
 * Manual gallery rotate action enters sensor landscape, allowing BOTH
 * 90° and 270° viewing, even when the system's auto-rotate is disabled.
 * The reverse action returns to portrait. Locking player controls does
 * not affect orientation.
 */
internal fun galleryViewerRequestedOrientation(isLandscape: Boolean): Int =
    if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

/** Rotation relative to the decoded, orientation-normalized photo. */
internal fun nextGalleryPhotoRotation(current:Int):Int = ((current+90)%360+360)%360

/** Fit the rotated rectangle inside the actual viewport, without cropping. */
internal fun galleryPhotoFitCorrection(width:Int,height:Int,viewportWidth:Int,viewportHeight:Int,rotation:Int):Float {
    if(width<=0||height<=0||viewportWidth<=0||viewportHeight<=0||rotation%180==0)return 1f
    val normal=minOf(viewportWidth.toFloat()/width,viewportHeight.toFloat()/height)
    val turned=minOf(viewportWidth.toFloat()/height,viewportHeight.toFloat()/width)
    return turned/normal
}
