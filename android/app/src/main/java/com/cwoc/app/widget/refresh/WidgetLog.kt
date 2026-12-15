package com.cwoc.app.widget.refresh

import android.content.BroadcastReceiver
import android.content.Context
import android.util.Log
import com.cwoc.app.data.sync.SyncEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Logging + async-work helper shared by every home screen widget provider.
 *
 * Every log line goes to Logcat AND the server's /api/client-log (via SyncEngine.reportLog),
 * because the user has no logcat access — the client log is the only way to see
 * what a widget did on the phone. Lines are prefixed "[Widget:<name>]" so they can be filtered.
 */
object WidgetLog {

    private const val TAG = "CWOC_WIDGET"

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetLogEntryPoint {
        fun syncEngine(): SyncEngine
    }

    private val logScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Log one step for [widget] to Logcat and the remote client log. */
    fun log(context: Context, widget: String, message: String, level: String = "info") {
        val line = "[Widget:$widget] $message"
        when (level) {
            "error" -> Log.e(TAG, line)
            "warn" -> Log.w(TAG, line)
            else -> Log.d(TAG, line)
        }
        val appContext = context.applicationContext
        logScope.launch {
            try {
                EntryPointAccessors.fromApplication(appContext, WidgetLogEntryPoint::class.java)
                    .syncEngine()
                    .reportLog(line, level)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to forward widget log to server: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** Log an exception with its full stack trace. */
    fun error(context: Context, widget: String, operation: String, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        log(
            context, widget,
            "$operation FAILED: ${throwable.javaClass.name}: ${throwable.message}\n$sw",
            "error"
        )
    }

    /**
     * Runs suspend widget-update work off the main thread while keeping the broadcast
     * alive via goAsync(). Without goAsync, Android may kill a cold-started process as soon
     * as onReceive returns — before the coroutine ever calls updateAppWidget — leaving the
     * widget stuck on its blank initial layout. Any exception is logged instead of crashing.
     *
     * Must be called from inside onReceive/onUpdate (goAsync only works on the receiving thread).
     * If goAsync was already claimed for this broadcast, the work still runs without it.
     */
    fun runAsync(
        receiver: BroadcastReceiver,
        context: Context,
        widget: String,
        operation: String,
        block: suspend () -> Unit
    ) {
        val pendingResult: BroadcastReceiver.PendingResult? = try {
            receiver.goAsync()
        } catch (e: Exception) {
            log(context, widget, "goAsync unavailable for $operation: ${e.message}", "warn")
            null
        }
        log(context, widget, "$operation started (goAsync=${pendingResult != null})")
        workScope.launch {
            val start = System.currentTimeMillis()
            try {
                block()
                log(context, widget, "$operation finished in ${System.currentTimeMillis() - start}ms")
            } catch (t: Throwable) {
                error(context, widget, operation, t)
            } finally {
                try {
                    pendingResult?.finish()
                } catch (e: Exception) {
                    log(context, widget, "pendingResult.finish failed: ${e.message}", "warn")
                }
            }
        }
    }
}
