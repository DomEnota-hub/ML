package com.domenota.medialoader.data.privatevault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PrivateDiagnosticState(val active:Boolean=false,val detailed:Boolean=false,
    val screenshots:Boolean=false,val foreground:Boolean=false,val generation:Long=0)
internal enum class PrivateDiagnosticEvent { ACCESS_OPEN,ACCESS_LOCKED,MOVE_PHASE,MOVE_FINISHED,RESTORE,DELETE,FINISH_MOVE }

/** Explicit process-wide diagnostics; never an authentication credential or file-access permit.
 * Private identities stay in this bounded in-memory journal, never AppLog or public projections. */
internal class PrivateDiagnosticSession(private val clock:()->Long=android.os.SystemClock::elapsedRealtime) {
    private val lock=Any()
    private val mutableState=MutableStateFlow(PrivateDiagnosticState())
    val state=mutableState.asStateFlow()
    private val entries=ArrayDeque<String>()
    private var textSize=0
    private var sequence=0L
    private val mutableCount=MutableStateFlow(0)
    val count=mutableCount.asStateFlow()
    fun activate(code:String,journalAllowed:Boolean):Boolean=synchronized(lock){
        if(!journalAllowed||!state.value.foreground||code!="23813217")return@synchronized false
        if(!state.value.active)mutableState.value=state.value.copy(active=true,detailed=true,
            screenshots=false,generation=state.value.generation+1)
        true
    }
    fun deactivate():Unit=synchronized(lock){
        mutableState.value=state.value.copy(active=false,detailed=false,screenshots=false,
            generation=state.value.generation+1)
    }
    fun setForeground(value:Boolean):Unit=synchronized(lock){mutableState.value=state.value.copy(foreground=value)}
    fun background()=setForeground(false)
    fun setDetailed(value:Boolean):Unit=synchronized(lock){
        if(state.value.active&&state.value.foreground)mutableState.value=state.value.copy(detailed=value)
    }
    fun setScreenshots(value:Boolean):Unit=synchronized(lock){
        if(state.value.active&&state.value.foreground)mutableState.value=state.value.copy(screenshots=value)
    }
    fun canCompleteExport(generation:Long):Boolean=synchronized(lock){state.value.active&&state.value.generation==generation}
    fun record(event:PrivateDiagnosticEvent,phase:PrivateMovePhase?=null,count:Int=0,elapsedMs:Long=0,failed:Boolean=false):Unit=synchronized(lock){
        append("event=${event.name} phase=${phase?.name?:"-"} count=${count.coerceAtLeast(0)} elapsedMs=${elapsedMs.coerceAtLeast(0)} failed=$failed")
    }
    fun newOperation(kind:String):String=synchronized(lock){"$kind-${++sequence}"}
    fun technical(operation:String,stage:String,details:String="",error:Throwable?=null):Unit=synchronized(lock){
        if(!state.value.active||!state.value.detailed)return@synchronized
        // Bound before sanitizing. Stack frames/classes are useful; secret values are not.
        val stack=error?.stackTraceToString()?.take(6000).orEmpty()
        append("operation=$operation stage=$stage $details\n$stack".take(10000))
    }
    suspend fun <T> trace(operation:String,stage:String,details:String="",action:suspend ()->T):T {
        if(!state.value.active||!state.value.detailed)return action()
        val started=clock()
        technical(operation,"${stage}_BEGIN",details)
        try {
            val result=action()
            val outcome=if(result is Boolean) " result=$result" else ""
            technical(operation,"${stage}_END","elapsedMs=${(clock()-started).coerceAtLeast(0)}$outcome")
            return result
        } catch(error:Throwable) {
            technical(operation,"${stage}_ERROR","elapsedMs=${(clock()-started).coerceAtLeast(0)}",error)
            throw error
        }
    }
    private fun append(message:String) {
        if(!state.value.active||!state.value.detailed)return
        val line="t=${clock()}ms thread=${Thread.currentThread().name} "+sanitize(message)
        while(entries.isNotEmpty()&&(entries.size>=512||textSize+line.length>1_000_000))textSize-=entries.removeFirst().length
        entries.addLast(line);textSize+=line.length;mutableCount.value=entries.size
    }
    fun export():String?=synchronized(lock){
        if(!state.value.active||!state.value.foreground)return@synchronized null
        "# MediaLoader — техническая диагностика личного\n\n"+
            "Имена, идентификаторы и пути файлов. Только текущий процесс; t — монотонные миллисекунды.\n\n"+entries.joinToString("\n")
    }
    fun clear():Unit=synchronized(lock){
        if(state.value.active&&state.value.foreground){entries.clear();textSize=0;mutableCount.value=0}
    }
    fun writeExport(generation:Long,text:String,stillAllowed:()->Boolean,open:()->java.io.OutputStream) {
        open().bufferedWriter().use { writer ->
            for(chunk in text.chunked(4096)) {
                check(canCompleteExport(generation)&&stillAllowed()) { "Диагностическая сессия завершена" }
                writer.write(chunk)
            }
            check(canCompleteExport(generation)&&stillAllowed()) { "Диагностическая сессия завершена" }
        }
    }
    private fun sanitize(value:String):String {
        var clean=value.replace("23813217","<redacted>")
        clean=credentials.replace(clean){it.groupValues[1]+"=<redacted>"}
        clean=authorization.replace(clean){it.groupValues[1]+": <redacted>"}
        clean=userInfo.replace(clean,"$1<redacted>@")
        return apiKey.replace(clean,"<redacted>")
    }
    private companion object {
        val credentials=Regex("""(?i)["']?\b(pin|password|passwd|token|access_token|refresh_token|api[_-]?key|secret|key|code|sessionid|sapisid|apisid|sid|hsid|ssid|authorization|cookie|set-cookie)["']?\s*[:=]\s*(?:"[^"]*"|'[^']*'|[^\s;&,}]+)""")
        val authorization=Regex("""(?im)\b(authorization|cookie|set-cookie)\s*[:=]\s*[^\r\n]+""")
        val userInfo=Regex("""([A-Za-z][A-Za-z0-9+.-]*://)[^/\s:@]+:[^/\s@]+@""")
        val apiKey=Regex("""(?i)gapi_(?:live|test)_[A-Za-z0-9_-]+""")
    }
}
internal val privateDiagnosticSession=PrivateDiagnosticSession()
