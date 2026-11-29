package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PrivateDiagnosticState(val active:Boolean=false,val detailed:Boolean=false,
    val autoDisable:Boolean=true,val foreground:Boolean=false)
internal enum class PrivateDiagnosticEvent { ACCESS_OPEN,ACCESS_LOCKED,MOVE_PHASE,MOVE_FINISHED,RESTORE,DELETE,FINISH_MOVE }

/** Opt-in diagnostic switch, never an authentication credential or a file-access permit.
 * Only allowlisted numeric operation metrics can be retained. No private content,
 * path, URI, media identifier, authentication data or exception strings are accepted. */
internal class PrivateDiagnosticSession(private val clock:()->Long=android.os.SystemClock::elapsedRealtime) {
    private val lock=Any()
    private val mutableState=MutableStateFlow(PrivateDiagnosticState())
    val state=mutableState.asStateFlow()
    private val entries=ArrayDeque<String>()
    private val mutableCount=MutableStateFlow(0)
    val count=mutableCount.asStateFlow()

    fun activate(code:String,journalAllowed:Boolean):Boolean=synchronized(lock){
        if(!journalAllowed||!state.value.foreground||code!="23813217")return@synchronized false
        mutableState.value=state.value.copy(active=true)
        true
    }
    fun deactivate():Unit=synchronized(lock){
        mutableState.value=state.value.copy(active=false,detailed=false)
    }
    fun setForeground(value:Boolean):Unit=synchronized(lock){
        mutableState.value=state.value.copy(foreground=value)
    }
    fun background():Unit=synchronized(lock){
        val s=state.value
        mutableState.value=if(s.autoDisable)s.copy(active=false,detailed=false,foreground=false)
            else s.copy(foreground=false)
    }
    fun setAutoDisable(value:Boolean):Unit=synchronized(lock){
        mutableState.value=state.value.copy(autoDisable=value)
    }
    fun setDetailed(value:Boolean):Unit=synchronized(lock){
        if(state.value.active&&state.value.foreground)mutableState.value=state.value.copy(detailed=value)
    }
    fun record(event:PrivateDiagnosticEvent,phase:PrivateMovePhase?=null,count:Int=0,elapsedMs:Long=0,failed:Boolean=false):Unit=synchronized(lock){
        val s=state.value
        if(!s.active||!s.detailed||!s.foreground)return@synchronized
        if(entries.size>=512)entries.removeFirst()
        entries.addLast("t=${clock()}ms event=${event.name} phase=${phase?.name?:"-"} count=${count.coerceAtLeast(0)} elapsedMs=${elapsedMs.coerceAtLeast(0)} failed=$failed")
        mutableCount.value=entries.size
    }
    fun export():String?=synchronized(lock){
        if(!state.value.active||!state.value.foreground)return@synchronized null
        "# MediaLoader — дополнительная диагностика личного\n\n"+
            "Обезличенные события текущего процесса. t — монотонные миллисекунды.\n\n"+entries.joinToString("\n")
    }
    fun clear():Unit=synchronized(lock){
        if(state.value.active&&state.value.foreground){entries.clear();mutableCount.value=0}
    }
}
internal val privateDiagnosticSession=PrivateDiagnosticSession()
