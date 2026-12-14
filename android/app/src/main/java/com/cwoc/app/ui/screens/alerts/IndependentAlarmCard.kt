package com.cwoc.app.ui.screens.alerts

import android.app.TimePickerDialog
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cwoc.app.data.local.entity.StandaloneAlertEntity
import com.cwoc.app.sound.SoundCategory
import com.cwoc.app.ui.components.SoundPicker
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

// ─── Theme Colors ───────────────────────────────────────────────────────────────

private val ParchmentBrown = Color(0xFF6B4E31)
private val ParchmentCardBg = Color(0xFFFFF8F0)
private val EnabledGreen = Color(0xFF2E7D32)
private val DisabledGray = Color(0xFF9E9E9E)
private val DimmedAlpha = 0.4f

// ─── Day abbreviations in canonical order (Sunday=0 through Saturday=6) ─────────

private val ALL_DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

/**
 * IndependentAlarmCard — displays an editable alarm with name, time picker,
 * day-of-week checkboxes, on/off toggle, and delete button.
 *
 * Parses the alert's `data` JSON to extract: time (String "HH:MM"),
 * days (List<String>), enabled (Boolean).
 *
 * Validates: Requirements 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8, 4.10, 4.11, 12.1, 12.2
 */
@Composable
fun IndependentAlarmCard(
    alert: StandaloneAlertEntity,
    viewModel: AlertsViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val gson = remember { Gson() }

    // Parse the data JSON
    val alarmData = remember(alert.data) {
        try {
            val type = object : TypeToken<Map<String, Any>>() {}.type
            gson.fromJson<Map<String, Any>>(alert.data, type)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    // Extract fields from parsed data — handle both flat format (correct)
    // and legacy nested format where fields are inside alarmData["data"]
    val effectiveData = remember(alarmData) {
        @Suppress("UNCHECKED_CAST")
        val nested = alarmData["data"] as? Map<String, Any>
        if (nested != null && alarmData["time"] == null) nested else alarmData
    }
    val time = (effectiveData["time"] as? String) ?: "00:00"
    val days = remember(effectiveData) {
        @Suppress("UNCHECKED_CAST")
        (effectiveData["days"] as? List<String>) ?: emptyList()
    }
    val enabled = (effectiveData["enabled"] as? Boolean) ?: true

    // Settings from ViewModel
    val timeFormat by viewModel.timeFormat.collectAsState()
    val weekStartDay by viewModel.weekStartDay.collectAsState()

    // Local state for name editing
    var nameText by remember(alert.name) { mutableStateOf(alert.name ?: "") }
    var hadFocus by remember { mutableStateOf(false) }

    // Compute ordered days based on week_start_day setting
    val orderedDays = remember(weekStartDay) {
        val startIndex = weekStartDay.coerceIn(0, 6)
        (0 until 7).map { i -> ALL_DAYS[(startIndex + i) % 7] }
    }

    // Format time for display based on time_format setting
    val displayTime = remember(time, timeFormat) {
        formatAlarmTime(time, timeFormat)
    }

    // Content opacity based on enabled state
    val contentAlpha = if (enabled) 1f else DimmedAlpha

    // Opens the time picker pre-set to the current alarm time.
    val openTimePicker: () -> Unit = {
        val parts = time.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        TimePickerDialog(
            context,
            { _, selectedHour, selectedMinute ->
                val newTime = "%02d:%02d".format(selectedHour, selectedMinute)
                // Auto-select today's day if no days selected
                val updatedDays = if (days.isEmpty()) {
                    val today = java.time.LocalDateTime.now().dayOfWeek
                        .getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)
                    listOf(today)
                } else days
                saveAlarm(viewModel, alert.id, nameText, newTime, updatedDays, enabled, effectiveData)
            },
            hour,
            minute,
            timeFormat == "24hour" // Use 24h view if setting is "24hour"
        ).show()
    }

    // Compact layout: two rows inside a tight card.
    //   Row 1: time · name · On/Off · delete
    //   Row 2: seven tappable day letters
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = ParchmentCardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // ─── Row 1: Time + name + On/Off + delete ──────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = displayTime,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        color = ParchmentBrown
                    ),
                    modifier = Modifier
                        .alpha(contentAlpha)
                        .clickable(onClick = openTimePicker)
                )

                // Name — BasicTextField avoids Material TextField's 56dp minimum height
                BasicTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = ParchmentBrown,
                        fontSize = 15.sp
                    ),
                    cursorBrush = SolidColor(ParchmentBrown),
                    modifier = Modifier
                        .weight(1f)
                        .alpha(contentAlpha)
                        .onFocusChanged { focusState ->
                            if (hadFocus && !focusState.isFocused && nameText != (alert.name ?: "")) {
                                // Save on focus loss
                                saveAlarm(viewModel, alert.id, nameText, time, days, enabled, effectiveData)
                            }
                            hadFocus = focusState.isFocused
                        },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (nameText.isEmpty()) {
                                Text("Alarm name", color = Color(0xFF8B7355), fontSize = 15.sp)
                            }
                            inner()
                        }
                    }
                )

                // On/Off pill
                Text(
                    text = if (enabled) "On" else "Off",
                    color = if (enabled) EnabledGreen else DisabledGray,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (enabled) EnabledGreen.copy(alpha = 0.15f) else DisabledGray.copy(alpha = 0.15f)
                        )
                        .clickable { saveAlarm(viewModel, alert.id, nameText, time, days, !enabled, effectiveData) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )

                // Delete
                Text(
                    text = "❌",
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { viewModel.deleteStandaloneAlert(alert.id) }
                        .padding(4.dp)
                )
            }

            // ─── Row 2: Day toggles (tap a letter to toggle that day) ──────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(contentAlpha),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                orderedDays.forEach { day ->
                    val isSelected = days.contains(day)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) ParchmentBrown else Color.Transparent)
                            .border(1.dp, if (isSelected) ParchmentBrown else DisabledGray, CircleShape)
                            .clickable {
                                val updatedDays = if (isSelected) days - day else days + day
                                saveAlarm(viewModel, alert.id, nameText, time, updatedDays, enabled, effectiveData)
                            }
                    ) {
                        Text(
                            text = day.take(1), // S, M, T, W, T, F, S
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) ParchmentCardBg else DisabledGray
                        )
                    }
                }
            }
            // ─── Row 3: sound (sound library, category "alarm") ────────────
            SoundPicker(
                category = SoundCategory.ALARM,
                soundId = effectiveData["sound"] as? String,
                onSoundChange = { newSound ->
                    val withSound = LinkedHashMap<String, Any?>(effectiveData)
                    if (newSound.isNullOrBlank()) withSound.remove("sound") else withSound["sound"] = newSound
                    saveAlarm(viewModel, alert.id, nameText, time, days, enabled, withSound)
                },
                label = "Sound"
            )
        }
    }
}

// ─── Helper: Format alarm time based on time_format setting ─────────────────────

/**
 * Formats "HH:MM" time string according to the time format setting.
 * "24hour" → "HH:MM", anything else → "h:MM AM/PM"
 */
private fun formatAlarmTime(time: String, timeFormat: String): String {
    val parts = time.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

    return if (timeFormat == "24hour") {
        "%02d:%02d".format(hour, minute)
    } else {
        val period = if (hour < 12) "AM" else "PM"
        val displayHour = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        "%d:%02d %s".format(displayHour, minute, period)
    }
}

// ─── Helper: Save alarm data via ViewModel ──────────────────────────────────────

/**
 * Constructs the update body and calls viewModel.updateStandaloneAlert.
 */
private fun saveAlarm(
    viewModel: AlertsViewModel,
    alertId: String,
    name: String,
    time: String,
    days: List<String>,
    enabled: Boolean,
    base: Map<String, Any?> = emptyMap()
) {
    // The server replaces the whole record, so start from the current fields (sound,
    // recurrence, ...) and overwrite the ones this card edits
    val body = LinkedHashMap<String, Any?>(base)
    body["_type"] = "alarm"
    body["name"] = name
    body["time"] = time
    body["days"] = days
    body["enabled"] = enabled
    viewModel.updateStandaloneAlert(alertId, body)
}
