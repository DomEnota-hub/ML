package com.domenota.medialoader.data.playback

/** A failed attempt is not a cache hit. Bound retries for the same source version,
 * including process restarts; priority user requests still bypass this bulk-only backoff.
 * Only the existing hashed source-version key and a timestamp are retained. */
internal object WaveformRetryReceipt {
    const val RETRY_MS=30*60*1000L
    fun key(trackKey:String)="retry:$trackKey"
    fun encode(trackKey:String,now:Long)="${key(trackKey)}|$now"
    fun deferred(trackKey:String,receipts:Map<String,String>,now:Long):Boolean {
        val at=receipts[key(trackKey)]?.substringAfter('|',"")?.toLongOrNull()?:return false
        return at>=0 && now>=at && now-at<RETRY_MS
    }
}
