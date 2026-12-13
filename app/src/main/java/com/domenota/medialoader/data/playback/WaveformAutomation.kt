package com.domenota.medialoader.data.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.domenota.medialoader.data.tasks.*

internal enum class WaveformMode(val label:String) {
    MANUAL("Только вручную"), CHANGED("Новые и изменённые"), PERIODIC("Периодически")
}
internal data class WaveformControl(val mode:WaveformMode=WaveformMode.MANUAL, val generation:Long=0, val manual:String?=null, val retryOnly:Boolean=false) {
    fun allows(epoch:Long, request:String?, periodic:Boolean):Boolean = epoch==generation &&
        if(request!=null) request==manual else manual==null && mode!=WaveformMode.MANUAL && (!periodic || mode==WaveformMode.PERIODIC)
}
/** Durable admission fence for bulk work, including already enqueued workers. Editor cache misses are separate. */
internal object WaveformAutomation {
    private val mutable=MutableStateFlow(WaveformControl())
    val state=mutable.asStateFlow()
    private var loaded=false
    @Synchronized fun read(context:Context):WaveformControl {
        if(!loaded) {
            val p=context.applicationContext.getSharedPreferences("waveform-control-v1",Context.MODE_PRIVATE)
            mutable.value=WaveformControl(WaveformMode.entries.firstOrNull{it.name==p.getString("mode",null)}?:WaveformMode.MANUAL,
                p.getLong("generation",0),TaskCorrelation.parse(p.getString("manual",null))?.value,p.getBoolean("retryOnly",false))
            loaded=true
        }
        return mutable.value
    }
    private fun save(context:Context,next:WaveformControl):Boolean {
        val ok=context.applicationContext.getSharedPreferences("waveform-control-v1",Context.MODE_PRIVATE).edit()
            .putString("mode",next.mode.name).putLong("generation",next.generation).putString("manual",next.manual)
            .putBoolean("retryOnly",next.retryOnly).commit()
        if(ok)mutable.value=next
        return ok
    }
    @Synchronized fun change(context:Context,mode:WaveformMode):Boolean {
        val old=read(context)
        if(old.mode==mode)return true
        // A running explicit request is not revoked by a change of automatic policy.
        val next=if(old.manual!=null)old.copy(mode=mode) else old.copy(mode=mode,generation=old.generation+1)
        if(!save(context,next))return false
        if(old.manual==null)cancel(context)
        AudioWaveformPrecompute.schedule(context)
        return true
    }
    @Synchronized fun begin(context:Context,retryOnly:Boolean):Boolean {
        val old=read(context)
        if(old.manual!=null)return false
        val next=old.copy(generation=old.generation+1,manual=TaskCorrelation.create().value,retryOnly=retryOnly)
        if(!save(context,next))return false
        cancel(context)
        AudioWaveformPrecompute.enqueueManual(context,next,replace=true)
        return true
    }
    @Synchronized fun stop(context:Context):Boolean {
        val old=read(context)
        if(!save(context,old.copy(generation=old.generation+1,manual=null,retryOnly=false)))return false
        cancel(context)
        return true
    }
    @Synchronized fun stopIfCurrent(context:Context,epoch:Long,request:String?,periodic:Boolean,taskId:String,operation:TaskCorrelation) {
        if(read(context).allows(epoch,request,periodic)&&TaskCenter.registry.liveTasks.value.any{
            it.id==taskId&&it.details?.correlation==operation&&!it.status.terminal&&TaskCommand.CANCEL in it.commands
        })check(stop(context)){"Cannot persist waveform stop"}
    }
    private fun cancel(context:Context) {
        AudioWaveformPrecompute.cancelBulk(context)
        TaskCenter.registry.liveTasks.value.filter{it.kind==TaskKind.WAVEFORM&&!it.idle&&!it.status.terminal}.forEach { row ->
            TaskCenter.registry.record(TaskOwner.WAVEFORM,row.copy(status=TaskStatus.CANCELLED,wait=null,commands=emptySet(),updatedAt=System.currentTimeMillis()))
        }
    }
    @Synchronized fun publish(context:Context,epoch:Long,request:String?,periodic:Boolean,action:()->Unit) {
        if(read(context).allows(epoch,request,periodic))action()
    }
    @Synchronized fun finish(context:Context,epoch:Long,request:String?):Boolean {
        val old=read(context)
        return request==null || !old.allows(epoch,request,false) || save(context,old.copy(manual=null,retryOnly=false))
    }
}
