package com.domenota.medialoader.data.playback

/** Correction is per open track; only the chosen step is a shared preference. */
internal object LyricsCorrectionSteps {
    const val DEFAULT_MS=250L
    private const val LIMIT_MS=60_000L
    val options=listOf(100L,250L,500L,1000L)
    fun normalize(step:Long)=if(step in options)step else DEFAULT_MS
    fun label(step:Long)=when(normalize(step)) {
        100L->"0,1 с"
        500L->"0,5 с"
        1000L->"1 с"
        else->"0,25 с"
    }
    fun adjust(current:Long,step:Long,forward:Boolean):Long {
        val safe=current.coerceIn(-LIMIT_MS,LIMIT_MS)
        val delta=normalize(step)
        return (safe+if(forward)delta else -delta).coerceIn(-LIMIT_MS,LIMIT_MS)
    }
}
