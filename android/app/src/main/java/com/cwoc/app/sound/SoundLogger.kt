package com.cwoc.app.sound

import android.util.Log
import com.cwoc.app.data.remote.CwocApiService
import com.cwoc.app.data.remote.dto.ClientLogRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Logs sound-library events to logcat and to the server's client log
 * (/api/client-log) — the user has no logcat, so the client log is their window.
 *
 * Deliberately depends only on the API service. SyncEngine.reportLog does the same
 * job but SyncEngine → EmailNotificationHelper → sound classes, so injecting
 * SyncEngine here would make a Hilt cycle.
 */
@Singleton
class SoundLogger @Inject constructor(
    private val apiService: CwocApiService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        remote(message, "info")
    }

    fun w(tag: String, message: String, t: Throwable? = null) {
        Log.w(tag, message, t)
        remote(withThrowable(message, t), "warn")
    }

    fun e(tag: String, message: String, t: Throwable? = null) {
        Log.e(tag, message, t)
        remote(withThrowable(message, t), "error")
    }

    private fun withThrowable(message: String, t: Throwable?): String =
        if (t == null) message else "$message — ${t.javaClass.simpleName}: ${t.message}\n${Log.getStackTraceString(t).take(1500)}"

    private fun remote(message: String, level: String) {
        scope.launch {
            try {
                apiService.postClientLog(
                    ClientLogRequest(
                        message = "[Sounds] " + message.replace('\n', ' ').replace('\r', ' '),
                        level = level,
                        source = "android-sync",
                        timestamp = Instant.now().toString()
                    )
                )
            } catch (ex: Exception) {
                Log.w("CWOC_SOUNDS", "Client log POST failed: ${ex.message}")
            }
        }
    }
}
