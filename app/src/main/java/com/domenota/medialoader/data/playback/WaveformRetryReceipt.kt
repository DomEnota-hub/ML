package com.domenota.medialoader.data.playback

/** Persist only the existing hashed source version and timestamp. A failed version
 * is not a cache hit and does not become eligible merely because time has passed. */
internal object WaveformRetryReceipt {
    fun key(trackKey:String)="retry:$trackKey"
    fun encode(trackKey:String,now:Long)="${key(trackKey)}|$now"
    fun failed(trackKey:String,receipts:Map<String,String>):Boolean =
        receipts[key(trackKey)]?.substringAfter('|',"")?.toLongOrNull()?.let{it>=0}==true
    fun eligible(manual:Boolean,retryOnly:Boolean,periodic:Boolean,failed:Boolean,prepared:Boolean):Boolean = when {
        manual && retryOnly -> failed
        manual -> true
        failed -> false
        periodic -> true
        else -> !prepared
    }
}
