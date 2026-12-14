package com.cwoc.app.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.cwoc.app.data.local.dao.StandaloneAlertDao
import com.cwoc.app.data.local.entity.StandaloneAlertEntity
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "CWOC_IA_ALARM"

/**
 * Rings independent alarms (the Alarms column of the independent alerts board)
 * on the phone, using the same AlarmReceiver path as chit alarms.
 *
 * Identity: an independent alarm is "ia-{id}" with alert index 0 — the same key
 * web uses ("ia-{id}"), so dismiss/snooze sync works both ways (AlertStateSync).
 *
 * Scheduling follows the local standalone_alerts table: [start] watches it and
 * reschedules on every change (create/edit/delete/sync), so nothing has to
 * remember to call this. Alarms that were scheduled but no longer exist or are
 * disabled are cancelled (ids are remembered in SharedPreferences). After an
 * alarm rings, AlarmReceiver calls [rescheduleOne] to queue its next occurrence.
 */
@Singleton
class IndependentAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val standaloneAlertDao: StandaloneAlertDao
) {
    companion object {
        /** Prefix that marks an independent alarm in the chit-id slot. */
        const val ID_PREFIX = "ia-"
        /** Independent alarms have a single alert slot. */
        const val ALERT_INDEX = 0
        private const val PREFS = "cwoc_prefs"
        private const val KEY_SCHEDULED = "scheduled_independent_alarm_ids"

        private const val SETTLE_MS = 1_000L
        private const val KEY_SNOOZE_PREFIX = "independent_alarm_snooze_"
        fun isIndependentKey(chitId: String?): Boolean = chitId?.startsWith(ID_PREFIX) == true
        /** Record a snooze made on this phone so [schedule] keeps it instead of the next occurrence. */
        fun rememberSnooze(context: Context, key: String, untilMillis: Long) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_SNOOZE_PREFIX + key.removePrefix(ID_PREFIX), untilMillis).apply()
            Log.d(TAG, "Snooze remembered for $key until ${java.time.Instant.ofEpochMilli(untilMillis)}")
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val gson = Gson()
    private var watchJob: Job? = null

    /** Start following the local independent alerts and keep alarms scheduled. Idempotent. */
    fun start() {
        if (watchJob?.isActive == true) return
        watchJob = scope.launch {
            // collectLatest + a short settle delay: a cache refresh is deleteAll()
            // then insertAll(), and the empty list in between must not cancel
            // every alarm (and clear pending snoozes)
            standaloneAlertDao.getAll().collectLatest { alerts ->
                delay(SETTLE_MS)
                try {
                    scheduleAll(alerts.filter { it.type == "alarm" })
                } catch (e: Exception) {
                    Log.e(TAG, "scheduleAll failed: ${e.message}", e)
                }
            }
        }
        Log.d(TAG, "Watching independent alarms")
    }

    /** Schedule every independent alarm now (boot), without waiting for the watcher. */
    suspend fun rescheduleAll() {
        try {
            scheduleAll(standaloneAlertDao.getAll().first().filter { it.type == "alarm" })
        } catch (e: Exception) {
            Log.e(TAG, "rescheduleAll failed: ${e.message}", e)
        }
    }

    /** Queue the next occurrence of one alarm (called right after it rings). */
    suspend fun rescheduleOne(key: String) {
        val id = key.removePrefix(ID_PREFIX)
        val alert = standaloneAlertDao.getAll().first().firstOrNull { it.id == id && it.type == "alarm" }
        if (alert == null) {
            Log.d(TAG, "rescheduleOne: $key no longer exists")
            return
        }
        schedule(alert)
    }

    private fun scheduleAll(alarms: List<StandaloneAlertEntity>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getStringSet(KEY_SCHEDULED, emptySet()).orEmpty()
        val scheduled = mutableSetOf<String>()
        alarms.forEach { alert -> if (schedule(alert)) scheduled.add(alert.id) }
        // Cancel alarms that were deleted or turned off since the last pass
        (previous - scheduled).forEach { id ->
            cancel(id)
            clearSnooze(id)
            Log.d(TAG, "Cancelled independent alarm $ID_PREFIX$id (deleted or disabled)")
        }
        prefs.edit().putStringSet(KEY_SCHEDULED, scheduled).apply()
        Log.d(TAG, "scheduleAll: ${scheduled.size}/${alarms.size} independent alarms scheduled")
    }

    /** @return true if a future occurrence was scheduled. */
    private fun schedule(alert: StandaloneAlertEntity): Boolean {
        val fields = parseData(alert)
        val next = AlarmTimeCalculator.nextTriggerMillis(fields, ZoneId.systemDefault())
        if (next == null) {
            cancel(alert.id)
            clearSnooze(alert.id)
            return false
        }
        // A pending snooze rings first; the next occurrence is queued after it rings
        val snoozeUntil = pendingSnooze(alert.id)
        val trigger = if (snoozeUntil != null && snoozeUntil < next) snoozeUntil else next
        val key = ID_PREFIX + alert.id
        val title = (fields["name"] as? String)?.takeIf { it.isNotBlank() }
            ?: alert.name?.takeIf { it.isNotBlank() }
            ?: "Independent Alarm"
        val pending = PendingIntent.getBroadcast(
            context, requestCode(key), alarmIntent(key, title),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (exact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, trigger, pending)
            Log.w(TAG, "Exact alarm permission not granted — inexact alarm for $key")
        }
        Log.d(TAG, "Scheduled $key \"$title\" at ${java.time.Instant.ofEpochMilli(trigger)}")
        return true
    }

    /** Snooze time still in the future, or null (expired entries are removed). */
    private fun pendingSnooze(id: String): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val until = prefs.getLong(KEY_SNOOZE_PREFIX + id, 0L)
        if (until > System.currentTimeMillis()) return until
        if (until != 0L) clearSnooze(id)
        return null
    }

    private fun clearSnooze(id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_SNOOZE_PREFIX + id).apply()
    }

    private fun cancel(id: String) {
        val key = ID_PREFIX + id
        val pending = PendingIntent.getBroadcast(
            context, requestCode(key), alarmIntent(key, ""),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        pending?.let { alarmManager.cancel(it); it.cancel() }
    }

    /** Same intent shape and request code as chit alarms, so AlarmReceiver handles both. */
    private fun alarmIntent(key: String, title: String): Intent =
        Intent(context, AlarmReceiver::class.java).apply {
            action = NotificationSchedulerImpl.ACTION_ALARM_TRIGGER
            putExtra(NotificationSchedulerImpl.EXTRA_CHIT_ID, key)
            putExtra(NotificationSchedulerImpl.EXTRA_ALERT_INDEX, ALERT_INDEX)
            putExtra(NotificationSchedulerImpl.EXTRA_CHIT_TITLE, title)
            putExtra(NotificationSchedulerImpl.EXTRA_ALERT_TYPE, AlertType.ALARM.name)
        }

    private fun requestCode(key: String): Int = AlertStateSync.notificationIdFor(key, ALERT_INDEX)

    /** Alert data JSON, handling the legacy nested {"data": {...}} shape. */
    private fun parseData(alert: StandaloneAlertEntity): Map<String, Any?> {
        return try {
            val type = object : TypeToken<Map<String, Any?>>() {}.type
            val parsed: Map<String, Any?> = gson.fromJson(alert.data, type) ?: emptyMap()
            @Suppress("UNCHECKED_CAST")
            val nested = parsed["data"] as? Map<String, Any?>
            if (nested != null && parsed["time"] == null) nested else parsed
        } catch (e: Exception) {
            Log.e(TAG, "Bad data for independent alarm ${alert.id}: ${e.message}")
            emptyMap()
        }
    }
}
