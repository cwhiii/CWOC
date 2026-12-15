package com.cwoc.app.util

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Parses a stored chit datetime into device-local wall-clock time.
 *
 * The web editor saves instants as UTC ISO strings ("...Z"). A string with a Z or numeric
 * offset is converted to the device time zone; a naive string is already wall-clock and
 * is parsed as-is. Date-only strings become midnight.
 */
fun parseStoredDateTime(dateStr: String?): LocalDateTime? {
    if (dateStr.isNullOrBlank()) return null
    return try {
        when {
            dateStr.endsWith("Z", ignoreCase = true) ->
                Instant.parse(dateStr).atZone(ZoneId.systemDefault()).toLocalDateTime()
            Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(dateStr) && dateStr.contains("T") ->
                OffsetDateTime.parse(dateStr).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
            dateStr.contains("T") ->
                LocalDateTime.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            else -> LocalDate.parse(dateStr).atStartOfDay()
        }
    } catch (_: Exception) { null }
}
