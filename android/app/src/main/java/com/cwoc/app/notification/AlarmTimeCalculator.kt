package com.cwoc.app.notification

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Next ring time for a time-of-day alarm — one implementation shared by chit
 * alarms (NotificationSchedulerImpl) and independent alarms
 * (IndependentAlarmScheduler). Same rules as web (shared-alarms.js):
 *   - "enabled" must be true
 *   - "time" is "HH:MM"
 *   - "days" lists 3-letter day names; empty/missing means every day
 */
object AlarmTimeCalculator {

    /**
     * @param fields alarm fields ("enabled", "time", "days") as parsed from JSON
     * @return epoch millis of the next occurrence strictly after [now], or null if
     *   disabled, malformed, or no matching day
     */
    fun nextTriggerMillis(
        fields: Map<String, Any?>,
        zoneId: ZoneId,
        now: ZonedDateTime = ZonedDateTime.now(zoneId)
    ): Long? {
        val isEnabled = when (val enabled = fields["enabled"]) {
            is Boolean -> enabled
            is String -> enabled.equals("true", ignoreCase = true)
            else -> false
        }
        if (!isEnabled) return null

        val parts = (fields["time"] as? String)?.split(":") ?: return null
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null

        val daysRaw = (fields["days"] as? List<*>)?.mapNotNull { it as? String }
        val targetDays = if (!daysRaw.isNullOrEmpty()) {
            daysRaw.mapNotNull { dayStringToDayOfWeek(it) }.toSet()
        } else {
            DayOfWeek.entries.toSet() // no days = every day
        }
        if (targetDays.isEmpty()) return null

        val alarmTime = LocalTime.of(hour, minute)
        val nowMillis = now.toInstant().toEpochMilli()
        for (i in 0..7) {
            val date = now.toLocalDate().plusDays(i.toLong())
            if (date.dayOfWeek !in targetDays) continue
            val candidate = ZonedDateTime.of(date, alarmTime, zoneId).toInstant().toEpochMilli()
            if (candidate > nowMillis) return candidate
        }
        return null
    }

    /** "Mon"/"monday"/… → DayOfWeek; null if unrecognized. */
    fun dayStringToDayOfWeek(day: String): DayOfWeek? = when (day.lowercase().take(3)) {
        "mon" -> DayOfWeek.MONDAY
        "tue" -> DayOfWeek.TUESDAY
        "wed" -> DayOfWeek.WEDNESDAY
        "thu" -> DayOfWeek.THURSDAY
        "fri" -> DayOfWeek.FRIDAY
        "sat" -> DayOfWeek.SATURDAY
        "sun" -> DayOfWeek.SUNDAY
        else -> null
    }
}
