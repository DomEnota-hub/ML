package com.domenota.medialoader.ui.components

/** All calls are on the Activity thread. An admitted public snapshot survives
 * ordinary focus loss; any protected surface revokes it synchronously. A late
 * frame from an older route must never re-enable task screenshots. */
internal class RecentsSnapshotGate(
    private val safe:()->Boolean,
    private val foreground:()->Boolean,
    private val afterFrame:(()->Unit)->Boolean,
    private val setEnabled:(Boolean)->Unit,
) {
    private var enabled=false
    private var generation=0L
    private var pending:Long?=null
    private var ready=false
    fun refresh(settled:Boolean=ready){
        ready=settled
        if(!safe()){
            generation++;pending=null
            if(enabled){setEnabled(false);enabled=false}
            return
        }
        if(!foreground()){
            generation++;pending=null
            return
        }
        if(!ready){
            generation++;pending=null
            if(enabled){setEnabled(false);enabled=false}
            return
        }
        if(enabled||pending!=null)return
        val request=++generation
        pending=request
        if(!afterFrame {
            if(pending==request){
                pending=null
                if(generation==request&&safe()&&foreground()&&ready){
                    setEnabled(true);enabled=true
                }
            }
        })pending=null
    }
}
