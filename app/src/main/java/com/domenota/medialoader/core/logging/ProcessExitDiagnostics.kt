package com.domenota.medialoader.core.logging

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** Android process exit history survives a native crash that kills the VM before AppLog can flush. */
object ProcessExitDiagnostics {
    // The newer reason constants are compile-time integers, safe to compare
    // with an older Android process record after the API 30 history gate.
    @android.annotation.SuppressLint("InlinedApi")
    fun recordPreviousExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences("process_exit_diagnostics", Context.MODE_PRIVATE)
            val previous = prefs.getLong("latest_reported_exit", 0L)
            val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = manager.getHistoricalProcessExitReasons(app.packageName, 0, 12)
                .filter { it.timestamp > previous }
                .sortedBy { it.timestamp }
            exits.takeLast(6).forEach { info ->
                val kind = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "JAVA_CRASH"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                    ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN"
                    ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                    ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
                    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
                    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
                    ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
                    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
                    ApplicationExitInfo.REASON_OTHER -> "OTHER"
                    ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
                    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
                    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
                    else -> "reason_${info.reason}"
                }
                AppLog.w("ProcessExit",
                    "Previous process exit · type=$kind · at=${info.timestamp} · atLocal=${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z",java.util.Locale.US).format(java.util.Date(info.timestamp))} · status=${info.status} · pssKiB=${info.pss}")
            }
            exits.lastOrNull()?.let { prefs.edit().putLong("latest_reported_exit", it.timestamp).apply() }
        }.onFailure { AppLog.w("ProcessExit", "Exit history read unavailable: ${it.javaClass.simpleName}") }
    }
}
