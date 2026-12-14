package com.cwoc.app.notification

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.cwoc.app.data.remote.CwocApiService
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

private const val TAG = "CWOC_ALERT_SYNC"

/**
 * Keeps alarm dismiss/snooze in step between the app and every web tab/device.
 *
 * Key format (shared with web, see main-alerts.js / shared-alarms.js):
 *   - snooze key:  "{chitId}-{alertIndex}"                 (per alarm)
 *   - trigger key: "{chitId}-{alertIndex}-{HH:MM}-{date}"  (one ring on one day)
 *   - independent: "ia-{id}" (snooze) / "ia-{id}-{HH:MM}-{date}" (trigger).
 *     The app rings these via IndependentAlarmScheduler with chitId="ia-{id}",
 *     alertIndex=0, so they map to the same notification id scheme.
 * The app identifies a ringing alarm by its notification id,
 * hash("{chitId}:{alertIndex}") — the same algorithm as AlarmReceiver /
 * NotificationSchedulerImpl — so a web key maps straight to it.
 *
 * Flow:
 *   - Dismiss/snooze on the phone → [report] → POST /api/alert-state → the server
 *     broadcasts alert_dismissed / alert_snoozed to every web tab and device.
 *   - Dismiss/snooze elsewhere → WebSocket message → [silence] here.
 *   - Missed messages (offline) → [reconcile] on reconnect via GET /api/alert-state.
 */
object AlertStateSync {

    private val TRIGGER_KEY = Regex("""^(.+)-(\d+)-\d{1,2}:\d{2}-.+$""")
    private val SNOOZE_KEY = Regex("""^(.+)-(\d+)$""")
    /** "ia-{uuid}" optionally followed by "-{HH:MM}-{date}". The uuid itself contains dashes. */
    private val INDEPENDENT_KEY = Regex("""^(ia-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:-.*)?$""")
    /** Fallback for non-uuid independent ids: "ia-{id}-{HH:MM}-{date}" or plain "ia-{id}". */
    private val INDEPENDENT_TRIGGER_KEY = Regex("""^(ia-.+?)-\d{1,2}:\d{2}-.+$""")

    /** Web-compatible per-alarm key. Independent alarms use "ia-{id}" with no index. */
    fun snoozeKeyFor(chitId: String, alertIndex: Int): String =
        if (IndependentAlarmScheduler.isIndependentKey(chitId)) chitId else "$chitId-$alertIndex"

    /**
     * Parse a web alert key into (chitId, alertIndex); null for unknown keys.
     * Independent keys come back as ("ia-{id}", 0).
     */
    fun parseChitAlertKey(key: String?): Pair<String, Int>? {
        if (key.isNullOrBlank()) return null
        if (IndependentAlarmScheduler.isIndependentKey(key)) {
            val m = INDEPENDENT_KEY.matchEntire(key) ?: INDEPENDENT_TRIGGER_KEY.matchEntire(key)
            val id = m?.groupValues?.get(1) ?: key
            return id to IndependentAlarmScheduler.ALERT_INDEX
        }
        val m = TRIGGER_KEY.matchEntire(key) ?: SNOOZE_KEY.matchEntire(key) ?: return null
        val index = m.groupValues[2].toIntOrNull() ?: return null
        return m.groupValues[1] to index
    }

    /** Same id AlarmReceiver uses for the alarm's notification. */
    fun notificationIdFor(chitId: String, alertIndex: Int): Int =
        "$chitId:$alertIndex".hashCode() and Int.MAX_VALUE

    /** Silence a ringing alarm on this phone because it was dismissed/snoozed elsewhere. */
    fun silence(context: Context, keys: List<String?>, source: String) {
        val targets = keys.mapNotNull { parseChitAlertKey(it) }.distinct()
        if (targets.isEmpty()) {
            Log.d(TAG, "silence($source): no alarm keys in $keys — nothing to do")
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        targets.forEach { (chitId, index) ->
            val id = notificationIdFor(chitId, index)
            nm.cancel(id)
            Log.i(TAG, "silence($source): cancelled alarm notification chit=$chitId index=$index id=$id")
            // Stop the sound only if it belongs to this alarm (key = notification id)
            AlarmSoundPlayer.stop(context, id.toString())
        }
    }

    /** Report a dismiss/snooze made on this phone so the server tells everyone else. */
    suspend fun report(api: CwocApiService, chitId: String, alertIndex: Int, state: String, untilMillis: Long? = null) {
        val key = snoozeKeyFor(chitId, alertIndex)
        val body = mutableMapOf<String, Any?>("alert_key" to key, "state" to state)
        if (untilMillis != null) body["until_ts"] = Instant.ofEpochMilli(untilMillis).toString()
        try {
            val resp = api.setAlertState(body)
            if (resp.isSuccessful) {
                Log.i(TAG, "report: $state $key sent")
            } else {
                Log.e(TAG, "report: $state $key failed HTTP ${resp.code()} ${resp.errorBody()?.string()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "report: $state $key failed: ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    /**
     * Catch up after reconnecting: silence any alarm notification still showing
     * whose dismiss/snooze was recorded on the server after it was posted.
     * The time check matters — dismissals are kept 24h under the per-alarm key,
     * so without it today's ring would be cancelled by yesterday's dismissal.
     */
    suspend fun reconcile(context: Context, api: CwocApiService) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val active = try { nm.activeNotifications.associateBy { it.id } } catch (e: Exception) {
            Log.e(TAG, "reconcile: can't read active notifications: ${e.message}")
            return
        }
        if (active.isEmpty()) return
        val states = try {
            val resp = api.getAlertStates()
            if (!resp.isSuccessful) {
                Log.e(TAG, "reconcile: GET alert-state HTTP ${resp.code()}")
                return
            }
            resp.body().orEmpty()
        } catch (e: Exception) {
            Log.e(TAG, "reconcile: GET alert-state failed: ${e.message}", e)
            return
        }
        var cancelled = 0
        val cancelledIds = mutableListOf<Int>()
        states.forEach { row ->
            val (chitId, index) = parseChitAlertKey(row["alert_key"] as? String) ?: return@forEach
            val id = notificationIdFor(chitId, index)
            val posted = active[id] ?: return@forEach
            val updatedMillis = parseServerUtc(row["updated_at"] as? String) ?: return@forEach
            if (updatedMillis >= posted.postTime - CLOCK_SKEW_MS) {
                nm.cancel(id)
                cancelledIds.add(id)
                cancelled++
                Log.i(TAG, "reconcile: cancelled chit=$chitId index=$index (state=${row["state"]})")
            }
        }
        // Silence the sound of each alarm that was cancelled (key = notification id)
        cancelledIds.forEach { id -> AlarmSoundPlayer.stop(context, id.toString()) }
        Log.d(TAG, "reconcile: ${states.size} server states, ${active.size} active notifications, cancelled=$cancelled")
    }

    /** Tolerate a difference between the phone's and the server's clocks. */
    private const val CLOCK_SKEW_MS = 2 * 60 * 1000L

    /** Server stores UTC like "2026-12-13T18:30:07.123456" (no zone). */
    private fun parseServerUtc(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        return try {
            LocalDateTime.parse(value.removeSuffix("Z")).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: Exception) {
            Log.w(TAG, "Bad updated_at '$value': ${e.message}")
            null
        }
    }
}
