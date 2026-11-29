package com.domenota.medialoader.ui.components

/** onSizeChanged is already in physical pixels; multiplying by density or 2
 * decoded oversized images for every small gallery cell. */
internal fun thumbnailSideForPixels(width:Int,height:Int):Int =
    (((maxOf(width,height).coerceIn(0,640)+63)/64)*64).coerceIn(320,640)
