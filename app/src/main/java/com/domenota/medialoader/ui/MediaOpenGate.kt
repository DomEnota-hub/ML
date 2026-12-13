package com.domenota.medialoader.ui

/** Coalesce repeated taps while the same viewer admission is still running.
 * A new target supersedes the old token; an old completion cannot release it. */
internal class MediaOpenGate {
    private var serial=0L
    private var active:Pair<Any,Long>?=null
    @Synchronized fun begin(key:Any):Long? {
        if(active?.first==key)return null
        return (++serial).also{active=key to it}
    }
    @Synchronized fun complete(token:Long) {if(active?.second==token)active=null}
}
