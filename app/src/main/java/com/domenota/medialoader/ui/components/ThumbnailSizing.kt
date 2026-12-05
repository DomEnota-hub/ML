package com.domenota.medialoader.ui.components

/** onSizeChanged is already in physical pixels; multiplying by density or 2
 * decoded oversized images for every small gallery cell. */
internal fun thumbnailSideForPixels(width:Int,height:Int):Int =
    (((maxOf(width,height).coerceIn(0,640)+63)/64)*64).coerceIn(320,640)

/** Decode a square cell from the short side of the original, not the long side.
 * Bound the intermediate decoder dimensions even for unusually long panoramas. */
internal data class GallerySquareDecode(val width:Int,val height:Int,val side:Int) {
    val left:Int get()=(width-side)/2
    val top:Int get()=(height-side)/2
}

internal fun gallerySquareDecode(width:Int,height:Int,requestedSide:Int):GallerySquareDecode? {
    if(width<=0 || height<=0 || requestedSide<=0)return null
    val short=minOf(width,height)
    val long=maxOf(width,height)
    val scale=minOf(1.0,requestedSide.coerceAtMost(640).toDouble()/short,4096.0/long)
    val w=(width*scale).toInt().coerceAtLeast(1)
    val h=(height*scale).toInt().coerceAtLeast(1)
    return GallerySquareDecode(w,h,minOf(w,h))
}
