package com.cwoc.app.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.cwoc.app.data.local.dao.ChitDao
import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.domain.recurrence.RecurrenceEngine
import com.cwoc.app.domain.recurrence.RecurrenceException
import com.cwoc.app.domain.recurrence.RecurrenceRule
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Data model for a parsed chit alert, used internally by the scheduler.
 */
data class ChitAlert(
    val chitId: String,
    val chitTitle: String,
    val alertType: AlertType,
    val triggerTimeMillis: Long,
    val alertIndex: Int
)

enum class AlertType {
    ALARM,
    REMINDER,
    TIMER
}

/**
 * Schedules and cancels local notifications via AlarmManager exact alarms.
 */
interface NotificationScheduler {
    suspend fun scheduleAlarms(chit: ChitEntity)
    suspend fun cancelAlarms(chitId: String)
    suspend fun rescheduleAll()
    suspend fun rescheduleAllWithReport(): String
    fun hasExactAlarmPermission(): Boolean
}

/**
 * Implementation of [NotificationScheduler] using AlarmManager.
 *
 * - Parses alert data from ChitEntity.alerts JSON
 * - Schedules exact alarms for future, non-snoozed alerts
 * - Falls back to inexact alarms when exact alarm permission is not granted (API 31+)
 * - PendingIntent request code is derived from hash of "chitId:alertIndex" for uniqueness
 */
@Singleton
class NotificationSchedulerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chitDao: ChitDao
) : NotificationScheduler {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    companion object {
        private const val TAG = "CWOC_NOTIF_SCHED"
        const val ACTION_ALARM_TRIGGER = "com.cwoc.app.ALARM_TRIGGER"
        const val EXTRA_CHIT_ID = "chit_id"
        const val EXTRA_CHIT_TITLE = "chit_title"
        const val EXTRA_ALERT_TYPE = "alert_type"
        const val EXTRA_ALERT_INDEX = "alert_index"
    }

    override suspend fun scheduleAlarms(chit: ChitEntity) {
        Log.d(TAG, "scheduleAlarms called: chitId=${chit.id}, title=${chit.title}, " +
            "alerts=${chit.alerts?.take(200)}")

        // Cancel existing alarms for this chit first
        cancelAlarms(chit.id)

        // Parse alerts from chit
        val alerts = parseAlerts(chit)
        if (alerts.isEmpty()) {
            Log.d(TAG, "scheduleAlarms: no schedulable alerts for chit ${chit.id}")
            return
        }

        val now = System.currentTimeMillis()
        var scheduledCount = 0
        alerts.forEach { alert ->
            if (alert.triggerTimeMillis > now) {
                scheduleExactAlarm(alert)
                scheduledCount++
                Log.d(TAG, "Scheduled alarm: chit=${alert.chitId}, type=${alert.alertType}, " +
                    "fires at ${java.time.Instant.ofEpochMilli(alert.triggerTimeMillis)} " +
                    "(in ${(alert.triggerTimeMillis - now) / 1000}s)")
            } else {
                Log.d(TAG, "Skipped past alarm: chit=${alert.chitId}, type=${alert.alertType}, " +
                    "was at ${java.time.Instant.ofEpochMilli(alert.triggerTimeMillis)} " +
                    "(${(now - alert.triggerTimeMillis) / 1000}s ago)")
            }
        }
        Log.d(TAG, "scheduleAlarms complete: chit=${chit.id}, scheduled=$scheduledCount/${alerts.size}")
    }

    override suspend fun cancelAlarms(chitId: String) {
        val chit = chitDao.getById(chitId) ?: return
        val alerts = parseAlerts(chit)
        alerts.forEachIndexed { index, _ ->
            val requestCode = getRequestCode(chitId, index)
            val intent = createAlarmIntent(chitId, index, "", "")
            val pendingIntent = PendingIntent.getBroadcast(
                context, requestCode, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            pendingIntent?.let { alarmManager.cancel(it) }
        }
    }

    override suspend fun rescheduleAll() {
        val chitsWithAlerts = chitDao.getChitsWithAlertsLight()
        Log.d(TAG, "rescheduleAll: found ${chitsWithAlerts.size} chits with alerts")
        val now = System.currentTimeMillis()
        chitsWithAlerts.forEach { proj ->
            val alerts = parseAlertsFromProjection(proj)
            alerts.forEach { alert ->
                if (alert.triggerTimeMillis > now) {
                    scheduleExactAlarm(alert)
                }
            }
        }
        Log.d(TAG, "rescheduleAll: complete")
    }

    /**
     * Same as rescheduleAll but returns a diagnostic report string
     * for clipboard debugging (no logcat needed).
     */
    override suspend fun rescheduleAllWithReport(): String {
        val report = StringBuilder()
        report.appendLine("CWOC ${com.cwoc.app.BuildConfig.VERSION_NAME}")
        report.appendLine("=== CWOC Notification Diagnostic ===")
        report.appendLine("Time: ${java.time.Instant.now()}")
        report.appendLine("Exact alarm permission: ${hasExactAlarmPermission()}")
        report.appendLine("Android SDK: ${android.os.Build.VERSION.SDK_INT}")
        report.appendLine()

        val chitsWithAlerts = chitDao.getChitsWithAlertsLight()
        report.appendLine("Chits with non-empty alerts field: ${chitsWithAlerts.size}")
        report.appendLine()

        if (chitsWithAlerts.isEmpty()) {
            report.appendLine("NO CHITS WITH ALERTS FOUND IN DATABASE.")
            report.appendLine("This means either:")
            report.appendLine("  - Sync hasn't completed yet")
            report.appendLine("  - No chits on the server have alerts")
            report.appendLine("  - The alerts field is stored as null/empty/[]")
            return report.toString()
        }

        val now = System.currentTimeMillis()
        var totalScheduled = 0

        chitsWithAlerts.take(10).forEachIndexed { idx, proj ->
            report.appendLine("--- Chit ${idx + 1}: ${proj.title} (${proj.id.take(8)}...) ---")
            report.appendLine("  alerts raw: ${proj.alerts?.take(300)}")
            report.appendLine("  startDatetime: ${proj.startDatetime}")
            report.appendLine("  dueDatetime: ${proj.dueDatetime}")
            report.appendLine("  endDatetime: ${proj.endDatetime}")
            report.appendLine("  pointInTime: ${proj.pointInTime}")
            report.appendLine("  timezone: ${proj.timezone}")
            report.appendLine("  status: ${proj.status}")

            val alerts = parseAlertsFromProjection(proj)
            report.appendLine("  parsed alerts: ${alerts.size}")

            alerts.forEach { alert ->
                val fireInstant = java.time.Instant.ofEpochMilli(alert.triggerTimeMillis)
                val isFuture = alert.triggerTimeMillis > now
                val diffSec = (alert.triggerTimeMillis - now) / 1000
                report.appendLine("    [${alert.alertType}] fires at $fireInstant " +
                    "(${if (isFuture) "in ${diffSec}s" else "${-diffSec}s AGO"}) " +
                    if (isFuture) "→ SCHEDULED" else "→ SKIPPED (past)")
                if (isFuture) {
                    scheduleExactAlarm(alert)
                    totalScheduled++
                }
            }
            report.appendLine()
        }

        if (chitsWithAlerts.size > 10) {
            report.appendLine("... and ${chitsWithAlerts.size - 10} more chits (showing first 10)")
            // Still schedule the rest silently
            chitsWithAlerts.drop(10).forEach { proj ->
                val alerts = parseAlertsFromProjection(proj)
                alerts.forEach { alert ->
                    if (alert.triggerTimeMillis > now) {
                        scheduleExactAlarm(alert)
                        totalScheduled++
                    }
                }
            }
        }

        report.appendLine("=== TOTAL ALARMS SCHEDULED: $totalScheduled ===")
        return report.toString()
    }

    override fun hasExactAlarmPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            // Pre-API 31 doesn't need the permission
            true
        }
    }

    private fun scheduleExactAlarm(alert: ChitAlert) {
        val requestCode = getRequestCode(alert.chitId, alert.alertIndex)
        val intent = createAlarmIntent(
            alert.chitId,
            alert.alertIndex,
            alert.chitTitle,
            alert.alertType.name
        )

        val pendingIntent = PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (hasExactAlarmPermission()) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                alert.triggerTimeMillis,
                pendingIntent
            )
            Log.d(TAG, "setExactAndAllowWhileIdle: requestCode=$requestCode, " +
                "triggerAt=${java.time.Instant.ofEpochMilli(alert.triggerTimeMillis)}")
        } else {
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                alert.triggerTimeMillis,
                pendingIntent
            )
            Log.w(TAG, "Exact alarm permission NOT granted — using inexact alarm. " +
                "requestCode=$requestCode")
        }
    }

    private fun createAlarmIntent(
        chitId: String,
        alertIndex: Int,
        chitTitle: String,
        alertType: String
    ): Intent {
        return Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_ALARM_TRIGGER
            putExtra(EXTRA_CHIT_ID, chitId)
            putExtra(EXTRA_ALERT_INDEX, alertIndex)
            putExtra(EXTRA_CHIT_TITLE, chitTitle)
            putExtra(EXTRA_ALERT_TYPE, alertType)
        }
    }

    /**
     * Deterministic request code from "chitId:alertIndex" hash.
     * Ensures uniqueness per chit + alert combination.
     */
    private fun getRequestCode(chitId: String, alertIndex: Int): Int {
        return "$chitId:$alertIndex".hashCode() and Int.MAX_VALUE
    }

    /**
     * Parses the alerts JSON from a ChitEntity and computes absolute trigger times.
     *
     * The server sends alerts in two formats:
     *
     * 1. Alarms: {"_type": "alarm", "time": "HH:MM", "days": ["Mon","Tue",...], "enabled": true, "name": "..."}
     *    - Recurring time-of-day alarms. We compute the next occurrence from now.
     *
     * 2. Notifications/Reminders: {"_type": "notification", "value": 15, "unit": "minutes",
     *    "afterTarget": false, "atTarget": false, "targetType": "start", "only_if_undone": true}
     *    - Offset-based reminders relative to the chit's start/due/end/point datetime.
     *    - We compute: target_datetime ± (value * unit) to get the absolute fire time.
     *
     * Weather notifications (unit == "weather") are skipped — they're server-side only.
     *
     * 3. Notify flags: {"_type": "_notify_flags", "at_start": true, "at_due": true}
     *    - Simple flags indicating "fire a notification at start time" and/or "at due time".
     *    - We compute the absolute fire time from the chit's startDatetime / dueDatetime.
     */
    private fun parseAlerts(chit: ChitEntity): List<ChitAlert> {
        val alertsJson = chit.alerts ?: return emptyList()
        return try {
            val gson = Gson()
            val alertList: List<Map<String, Any>> = gson.fromJson(
                alertsJson, object : TypeToken<List<Map<String, Any>>>() {}.type
            )
            val results = mutableListOf<ChitAlert>()

            alertList.forEachIndexed { index, alertMap ->
                val alertType = alertMap["_type"] as? String ?: return@forEachIndexed

                when (alertType) {
                    "alarm" -> parseAlarmAlert(chit, alertMap, index)?.let { results.add(it) }
                    "notification" -> parseNotificationAlert(chit, alertMap, index)?.let { results.add(it) }
                    "_notify_flags" -> parseNotifyFlagsAlert(chit, alertMap, index).let { results.addAll(it) }
                }
            }

            Log.d(TAG, "parseAlerts: chitId=${chit.id}, title=${chit.title}, " +
                "raw alerts count=${alertList.size}, scheduled=${results.size}")
            results
        } catch (e: Exception) {
            Log.e(TAG, "parseAlerts failed for chit ${chit.id}: ${e.message}")
            emptyList()
        }
    }

    /**
     * Parses an alarm-type alert and computes the next trigger time.
     * Alarms fire at a specific HH:MM on specified days of the week.
     * We find the next occurrence from now (today if the time hasn't passed yet,
     * otherwise the next matching day).
     */
    private fun parseAlarmAlert(chit: ChitEntity, alertMap: Map<String, Any>, index: Int): ChitAlert? {
        // Timezone: chit's own if set, otherwise device local
        val zoneId = getChitZoneId(chit)
        val trigger = AlarmTimeCalculator.nextTriggerMillis(alertMap, zoneId) ?: return null
        Log.d(TAG, "Alarm alert: chit=${chit.id}, time=${alertMap["time"]}, " +
            "next fire=${java.time.Instant.ofEpochMilli(trigger)}, zone=$zoneId")
        return ChitAlert(
            chitId = chit.id,
            chitTitle = chit.title ?: "CWOC Alarm",
            alertType = AlertType.ALARM,
            triggerTimeMillis = trigger,
            alertIndex = index
        )
    }

    /**
     * When a notification alert fires (epoch millis), or null if it isn't a timed
     * notification, the chit is complete (only_if_undone), or there's no target date.
     * One implementation for both the full-entity and projection paths, mirroring
     * the web's cwocNotificationFireTime (shared-alarms.js):
     *   - timed units: minutes / hours / days / weeks ("weather" is checked on the
     *     server; "on_desktop" means "fire when a desktop page opens" — not on the phone)
     *   - atTarget = exactly at the target; otherwise Before/After by value × unit
     *   - targetType start / end / due / point; when missing: due (if only due),
     *     else start, else due, else point in time
     *   - old Quick Reminder alerts ({time, no value/unit}) read as "At point in time"
     *     (the server also rewrites stored ones)
     */
    private fun notificationFireMillis(
        alertMap: Map<String, Any>,
        status: String?,
        start: String?,
        end: String?,
        due: String?,
        point: String?,
        zoneId: ZoneId,
        chitId: String,
        habit: Boolean = false,
        habitGoal: Int? = null,
        habitSuccess: Int? = null,
        recurrenceRule: String? = null,
        recurrenceExceptions: String? = null
    ): Long? {
        val rawUnit = alertMap["unit"] as? String
        val rawValue = alertMap["value"]
        val legacyReminder = rawUnit.isNullOrBlank() &&
            (rawValue == null || (rawValue is String && rawValue.isBlank())) &&
            !(alertMap["time"] as? String).isNullOrBlank()
        val unit = if (legacyReminder) "minutes" else rawUnit ?: return null
        val unitSeconds = when (unit) {
            "minutes" -> 60L
            "hours" -> 3600L
            "days" -> 86400L
            "weeks" -> 604800L
            else -> return null // weather, on_desktop, or malformed
        }
        // "only_if_undone" (default true) — skip if the chit is already complete
        val checkUndone = when (val onlyIfUndone = alertMap["only_if_undone"]) {
            is Boolean -> onlyIfUndone
            is String -> onlyIfUndone.equals("true", ignoreCase = true)
            else -> true
        }
        if (checkUndone) {
            // Habits: skip once this cycle's goal is met (like web); others: skip when complete
            if (habit) {
                if ((habitSuccess ?: 0) >= (habitGoal ?: 1)) return null
            } else if (status == "Complete") {
                return null
            }
        }
        fun flag(key: String): Boolean = when (val v = alertMap[key]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }
        val atTarget = legacyReminder || flag("atTarget")
        val afterTarget = !legacyReminder && flag("afterTarget")
        val offsetSeconds = if (atTarget) 0L else {
            val amount = when (rawValue) {
                is Number -> rawValue.toLong()
                is String -> rawValue.toLongOrNull() ?: return null
                else -> return null
            }
            if (amount < 0) return null
            amount * unitSeconds
        }
        // Habit "will be missed within": count back from the end of the current
        // habit cycle (or the next cycle once this one's reminder time has passed)
        if (!legacyReminder && alertMap["targetType"] == "cycle" && habit) {
            val freq = habitCycleFreq(recurrenceRule)
            val now = java.time.ZonedDateTime.now(ZoneId.systemDefault())
            var cycleEnd = habitCycleEnd(freq, now)
            var fire = cycleEnd.toInstant().toEpochMilli() - offsetSeconds * 1000
            if (fire <= System.currentTimeMillis()) {
                cycleEnd = habitCycleEnd(freq, cycleEnd)
                fire = cycleEnd.toInstant().toEpochMilli() - offsetSeconds * 1000
            }
            Log.d(TAG, "Notification alert (habit cycle): chit=$chitId, freq=$freq, cycleEnd=$cycleEnd, " +
                "offsetSeconds=$offsetSeconds, fireMillis=$fire (${java.time.Instant.ofEpochMilli(fire)})")
            return fire
        }
        val targetType = (if (legacyReminder) "point" else alertMap["targetType"] as? String)
            ?: when {
                due != null && start == null -> "due"
                start != null -> "start"
                due != null -> "due"
                else -> "point"
            }
        val targetStr = when (targetType) {
            "due" -> due ?: start
            "end" -> end ?: start
            "point" -> point
            else -> start ?: due // "start" (and "cycle" on a non-habit chit) count from start
        } ?: return null
        val targetMillis = parseDatetimeToMillis(targetStr, zoneId) ?: return null
        fun fireFor(target: Long): Long = when {
            atTarget -> target
            afterTarget -> target + offsetSeconds * 1000
            else -> target - offsetSeconds * 1000
        }
        var fireMillis = fireFor(targetMillis)
        // Recurring chits: once the first occurrence has passed, aim at the next one
        // (the receiver re-queues alerts after a reminder rings, so each occurrence gets its turn)
        if (!habit && fireMillis <= System.currentTimeMillis() && !recurrenceRule.isNullOrBlank()) {
            nextRecurringFireMillis(
                recurrenceRule, recurrenceExceptions, baseStr = start ?: due ?: point ?: targetStr,
                targetStr = targetStr, zoneId = zoneId, skipCompleted = checkUndone, fireFor = ::fireFor
            )?.let { fireMillis = it }
        }
        Log.d(TAG, "Notification alert: chit=$chitId, targetType=$targetType, unit=$unit, " +
            "atTarget=$atTarget, afterTarget=$afterTarget, legacy=$legacyReminder, offsetSeconds=$offsetSeconds, " +
            "targetStr=$targetStr, fireMillis=$fireMillis (${java.time.Instant.ofEpochMilli(fireMillis)})")
        return fireMillis
    }

    /** Habit cycle frequency from the chit's recurrence rule JSON (default DAILY). */
    /**
     * Fire time for the first upcoming occurrence of a recurring chit.
     * Every occurrence shifts the target datetime by the same amount as the occurrence
     * moved from the base (start, else due, else point in time), then [fireFor] applies
     * the alert's offset. Broken-off occurrences are skipped by the engine; completed
     * ones are skipped when [skipCompleted] (the alert's "only if undone").
     */
    private fun nextRecurringFireMillis(
        ruleJson: String,
        exceptionsJson: String?,
        baseStr: String,
        targetStr: String,
        zoneId: ZoneId,
        skipCompleted: Boolean,
        fireFor: (Long) -> Long
    ): Long? {
        return try {
            val gson = Gson()
            val rule = gson.fromJson(ruleJson, RecurrenceRule::class.java) ?: return null
            if (rule.freq.isBlank()) return null
            val exceptions: List<RecurrenceException> =
                if (exceptionsJson.isNullOrBlank() || exceptionsJson == "null") emptyList()
                else gson.fromJson(exceptionsJson, object : TypeToken<List<RecurrenceException>>() {}.type) ?: emptyList()
            val baseLdt = parseToLocalDateTime(baseStr, zoneId) ?: return null
            val targetLdt = parseToLocalDateTime(targetStr, zoneId) ?: return null
            val today = LocalDate.now(zoneId)
            // The engine walks from the base one occurrence at a time (365 max), so jump an
            // old plain series forward first (counted series must start from the real base)
            var walkBase = baseLdt
            if (rule.count == null && rule.byDay.isNullOrEmpty() && walkBase.toLocalDate().isBefore(today.minusDays(3))) {
                val interval = rule.interval.coerceAtLeast(1).toLong()
                val gap = when (rule.freq.uppercase()) {
                    "DAILY" -> java.time.temporal.ChronoUnit.DAYS.between(walkBase.toLocalDate(), today.minusDays(3))
                    "WEEKLY" -> java.time.temporal.ChronoUnit.WEEKS.between(walkBase.toLocalDate(), today.minusDays(3))
                    "MONTHLY" -> java.time.temporal.ChronoUnit.MONTHS.between(walkBase.toLocalDate(), today.minusDays(3))
                    "YEARLY" -> java.time.temporal.ChronoUnit.YEARS.between(walkBase.toLocalDate(), today.minusDays(3))
                    else -> 0L
                }
                val steps = (gap / interval) * interval
                if (steps > 0) {
                    walkBase = when (rule.freq.uppercase()) {
                        "DAILY" -> walkBase.plusDays(steps)
                        "WEEKLY" -> walkBase.plusWeeks(steps)
                        "MONTHLY" -> walkBase.plusMonths(steps)
                        else -> walkBase.plusYears(steps)
                    }
                }
            }
            val now = System.currentTimeMillis()
            RecurrenceEngine().expand(
                rule = rule,
                baseStart = walkBase,
                baseEnd = null,
                rangeStart = today.minusDays(2),
                rangeEnd = today.plusDays(120),
                exceptions = exceptions,
                timezone = zoneId.id
            ).firstNotNullOfOrNull { instance ->
                val occurrence = instance.startDatetime ?: return@firstNotNullOfOrNull null
                if (skipCompleted && instance.isCompleted) return@firstNotNullOfOrNull null
                val shifted = targetLdt.plus(java.time.Duration.between(baseLdt, occurrence))
                fireFor(shifted.atZone(zoneId).toInstant().toEpochMilli()).takeIf { it > now }
            }
        } catch (e: Exception) {
            Log.w(TAG, "nextRecurringFireMillis failed: ${e.message}")
            null
        }
    }
    /** Stored datetime string to a wall-clock LocalDateTime in [zoneId] (offset forms are converted). */
    private fun parseToLocalDateTime(dateStr: String, zoneId: ZoneId): LocalDateTime? {
        val millis = parseDatetimeToMillis(dateStr, zoneId) ?: return null
        return java.time.Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDateTime()
    }
    private fun habitCycleFreq(recurrenceRule: String?): String {
        if (recurrenceRule.isNullOrBlank()) return "DAILY"
        return try {
            val type = object : com.google.gson.reflect.TypeToken<Map<String, Any?>>() {}.type
            val rule: Map<String, Any?> = com.google.gson.Gson().fromJson(recurrenceRule, type) ?: emptyMap()
            (rule["freq"] as? String)?.uppercase()?.takeIf { it.isNotBlank() } ?: "DAILY"
        } catch (e: Exception) {
            Log.e(TAG, "Bad recurrence rule for habit cycle: ${e.message} rule=${recurrenceRule.take(200)}")
            "DAILY"
        }
    }

    /**
     * End of the habit cycle containing [from] — the same boundaries as the web's
     * _cwocGetHabitCycleEnd (shared-utils.js): next midnight (DAILY), the coming
     * Sunday 00:00 (WEEKLY), the 1st of next month (MONTHLY), Jan 1 (YEARLY).
     */
    private fun habitCycleEnd(freq: String, from: java.time.ZonedDateTime): java.time.ZonedDateTime {
        val midnight = from.toLocalDate().atStartOfDay(from.zone)
        return when (freq) {
            "WEEKLY" -> midnight.plusDays((7 - (from.dayOfWeek.value % 7)).toLong())
            "MONTHLY" -> midnight.withDayOfMonth(1).plusMonths(1)
            "YEARLY" -> midnight.withDayOfYear(1).plusYears(1)
            else -> midnight.plusDays(1)
        }
    }

    /**
     * Parses a notification/reminder-type alert and computes the absolute trigger time.
     * Notifications use an offset (value + unit) relative to a target datetime on the chit.
     *
     * targetType: "start" | "due" | "end" | "point"
     * afterTarget: true = fire AFTER target, false = fire BEFORE target
     * atTarget: true = fire exactly AT target (offset = 0)
     */
    private fun parseNotificationAlert(chit: ChitEntity, alertMap: Map<String, Any>, index: Int): ChitAlert? {
        val fireMillis = notificationFireMillis(
            alertMap, chit.status,
            start = chit.startDatetime, end = chit.endDatetime, due = chit.dueDatetime, point = chit.pointInTime,
            zoneId = getChitZoneId(chit), chitId = chit.id,
            habit = chit.habit, habitGoal = chit.habitGoal, habitSuccess = chit.habitSuccess,
            recurrenceRule = chit.recurrenceRule, recurrenceExceptions = chit.recurrenceExceptions
        ) ?: return null
        return ChitAlert(
            chitId = chit.id,
            chitTitle = chit.title ?: "CWOC Reminder",
            alertType = AlertType.REMINDER,
            triggerTimeMillis = fireMillis,
            alertIndex = index
        )
    }

    /**
     * Parses a _notify_flags alert entry and returns 0-2 ChitAlerts.
     *
     * _notify_flags format: {"_type": "_notify_flags", "at_start": true, "at_due": true}
     * - at_start: fire a reminder at the chit's startDatetime
     * - at_due: fire a reminder at the chit's dueDatetime
     *
     * Uses sub-indices (index*100 + 0 for start, index*100 + 1 for due) to avoid
     * request code collisions with other alerts on the same chit.
     */
    private fun parseNotifyFlagsAlert(chit: ChitEntity, alertMap: Map<String, Any>, index: Int): List<ChitAlert> {
        val results = mutableListOf<ChitAlert>()
        val zoneId = getChitZoneId(chit)

        val atStart = when (val v = alertMap["at_start"]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }
        val atDue = when (val v = alertMap["at_due"]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }

        if (atStart) {
            val startStr = chit.startDatetime ?: chit.pointInTime
            if (startStr != null) {
                val millis = parseDatetimeToMillis(startStr, zoneId)
                if (millis != null) {
                    results.add(ChitAlert(
                        chitId = chit.id,
                        chitTitle = chit.title ?: "CWOC Reminder",
                        alertType = AlertType.REMINDER,
                        triggerTimeMillis = millis,
                        alertIndex = index * 100  // sub-index for start
                    ))
                    Log.d(TAG, "_notify_flags at_start: chit=${chit.id}, fires at ${java.time.Instant.ofEpochMilli(millis)}")
                }
            }
        }

        if (atDue) {
            val dueStr = chit.dueDatetime
            if (dueStr != null) {
                val millis = parseDatetimeToMillis(dueStr, zoneId)
                if (millis != null) {
                    results.add(ChitAlert(
                        chitId = chit.id,
                        chitTitle = chit.title ?: "CWOC Reminder",
                        alertType = AlertType.REMINDER,
                        triggerTimeMillis = millis,
                        alertIndex = index * 100 + 1  // sub-index for due
                    ))
                    Log.d(TAG, "_notify_flags at_due: chit=${chit.id}, fires at ${java.time.Instant.ofEpochMilli(millis)}")
                }
            }
        }

        return results
    }

    /**
     * Gets the ZoneId for a chit. Uses the chit's stored timezone if available,
     * otherwise falls back to the device's default timezone.
     */
    private fun getChitZoneId(chit: ChitEntity): ZoneId {
        val tz = chit.timezone
        if (!tz.isNullOrBlank()) {
            return try {
                ZoneId.of(tz)
            } catch (e: Exception) {
                ZoneId.systemDefault()
            }
        }
        return ZoneId.systemDefault()
    }

    /**
     * Parses a datetime string to epoch millis. Handles:
     * - ISO 8601 with timezone: "2024-01-15T10:30:00+05:00"
     * - ISO 8601 with Z: "2024-01-15T10:30:00Z"
     * - ISO 8601 naive (no timezone): "2024-01-15T10:30:00" — interpreted in [zoneId]
     * - Date only: "2024-01-15" — interpreted as start of day in [zoneId]
     */
    private fun parseDatetimeToMillis(dateStr: String, zoneId: ZoneId): Long? {
        return try {
            // Try parsing as ZonedDateTime first (has timezone info)
            val cleaned = dateStr.replace("Z", "+00:00")
            if (cleaned.contains("+") || (cleaned.contains("-") && cleaned.lastIndexOf("-") > 9)) {
                // Has timezone offset
                val zdt = ZonedDateTime.parse(cleaned, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                zdt.toInstant().toEpochMilli()
            } else if (cleaned.contains("T")) {
                // Naive datetime — interpret in chit's timezone
                val ldt = LocalDateTime.parse(cleaned, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                ldt.atZone(zoneId).toInstant().toEpochMilli()
            } else {
                // Date only — start of day
                val ld = LocalDate.parse(cleaned, DateTimeFormatter.ISO_LOCAL_DATE)
                ld.atStartOfDay(zoneId).toInstant().toEpochMilli()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse datetime: $dateStr — ${e.message}")
            null
        }
    }

    /**
     * Converts a day-of-week string (as sent by the server) to a [DayOfWeek].
     * Handles: "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"
     * Also handles full names: "Monday", "Tuesday", etc.
     */
    private fun dayStringToDayOfWeek(day: String): DayOfWeek? {
        return AlarmTimeCalculator.dayStringToDayOfWeek(day)
    }

    // ─── Projection-based parsing (lightweight, avoids CursorWindow overflow) ───

    /**
     * Parses alerts from a lightweight ChitAlertProjection.
     * Same logic as parseAlerts(ChitEntity) but uses the projection fields.
     */
    private fun parseAlertsFromProjection(proj: com.cwoc.app.data.local.entity.ChitAlertProjection): List<ChitAlert> {
        val alertsJson = proj.alerts ?: return emptyList()
        return try {
            val gson = Gson()
            val alertList: List<Map<String, Any>> = gson.fromJson(
                alertsJson, object : TypeToken<List<Map<String, Any>>>() {}.type
            )
            val results = mutableListOf<ChitAlert>()

            alertList.forEachIndexed { index, alertMap ->
                val alertType = alertMap["_type"] as? String ?: return@forEachIndexed

                when (alertType) {
                    "alarm" -> parseAlarmAlertProj(proj, alertMap, index)?.let { results.add(it) }
                    "notification" -> parseNotificationAlertProj(proj, alertMap, index)?.let { results.add(it) }
                    "_notify_flags" -> parseNotifyFlagsAlertProj(proj, alertMap, index).let { results.addAll(it) }
                }
            }
            results
        } catch (e: Exception) {
            Log.e(TAG, "parseAlertsFromProjection failed for chit ${proj.id}: ${e.message}")
            emptyList()
        }
    }

    private fun parseAlarmAlertProj(proj: com.cwoc.app.data.local.entity.ChitAlertProjection, alertMap: Map<String, Any>, index: Int): ChitAlert? {
        val trigger = AlarmTimeCalculator.nextTriggerMillis(alertMap, getZoneId(proj.timezone)) ?: return null
        return ChitAlert(
            chitId = proj.id,
            chitTitle = proj.title ?: "CWOC Alarm",
            alertType = AlertType.ALARM,
            triggerTimeMillis = trigger,
            alertIndex = index
        )
    }

    private fun parseNotificationAlertProj(proj: com.cwoc.app.data.local.entity.ChitAlertProjection, alertMap: Map<String, Any>, index: Int): ChitAlert? {
        val fireMillis = notificationFireMillis(
            alertMap, proj.status,
            start = proj.startDatetime, end = proj.endDatetime, due = proj.dueDatetime, point = proj.pointInTime,
            zoneId = getZoneId(proj.timezone), chitId = proj.id,
            habit = proj.habit, habitGoal = proj.habitGoal, habitSuccess = proj.habitSuccess,
            recurrenceRule = proj.recurrenceRule, recurrenceExceptions = proj.recurrenceExceptions
        ) ?: return null
        return ChitAlert(
            chitId = proj.id,
            chitTitle = proj.title ?: "CWOC Reminder",
            alertType = AlertType.REMINDER,
            triggerTimeMillis = fireMillis,
            alertIndex = index
        )
    }

    /**
     * Projection-based version of parseNotifyFlagsAlert.
     * Handles {"_type": "_notify_flags", "at_start": true, "at_due": true}.
     */
    private fun parseNotifyFlagsAlertProj(proj: com.cwoc.app.data.local.entity.ChitAlertProjection, alertMap: Map<String, Any>, index: Int): List<ChitAlert> {
        val results = mutableListOf<ChitAlert>()
        val zoneId = getZoneId(proj.timezone)

        val atStart = when (val v = alertMap["at_start"]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }
        val atDue = when (val v = alertMap["at_due"]) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            else -> false
        }

        if (atStart) {
            val startStr = proj.startDatetime ?: proj.pointInTime
            if (startStr != null) {
                val millis = parseDatetimeToMillis(startStr, zoneId)
                if (millis != null) {
                    results.add(ChitAlert(
                        chitId = proj.id,
                        chitTitle = proj.title ?: "CWOC Reminder",
                        alertType = AlertType.REMINDER,
                        triggerTimeMillis = millis,
                        alertIndex = index * 100
                    ))
                }
            }
        }

        if (atDue) {
            val dueStr = proj.dueDatetime
            if (dueStr != null) {
                val millis = parseDatetimeToMillis(dueStr, zoneId)
                if (millis != null) {
                    results.add(ChitAlert(
                        chitId = proj.id,
                        chitTitle = proj.title ?: "CWOC Reminder",
                        alertType = AlertType.REMINDER,
                        triggerTimeMillis = millis,
                        alertIndex = index * 100 + 1
                    ))
                }
            }
        }

        return results
    }

    private fun getZoneId(timezone: String?): ZoneId {
        if (!timezone.isNullOrBlank()) {
            return try { ZoneId.of(timezone) } catch (_: Exception) { ZoneId.systemDefault() }
        }
        return ZoneId.systemDefault()
    }
}
