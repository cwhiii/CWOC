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
import com.cwoc.app.ui.components.SoundToggleButton
import com.cwoc.app.ui.components.AlarmDayColors
import com.cwoc.app.ui.components.AlertCardColors
import com.cwoc.app.ui.components.AlertCardControls
import com.cwoc.app.ui.components.AlertNameField
import com.cwoc.app.ui.components.AlertDeleteButton
import com.cwoc.app.ui.components.AlertEphemeralButton
import com.cwoc.app.ui.components.AlarmDayCircle
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

// ─── Theme Colors ───────────────────────────────────────────────────────────────

private val EnabledGreen = Color(0xFF2E7D32)
private val DisabledGray = Color(0xFF9E9E9E)
/** "Off" text on the light On/Off pill (darker than DisabledGray for contrast) */
private val OffPillText = Color(0xFF5F5F5F)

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
    modifier: Modifier = Modifier,
    /** Odd position in its section: use the alternate (darker) shade */
    alternate: Boolean = false
) {
    val context = LocalContext.current
    val gson = remember { Gson() }

    // Parse the data JSON
    val alarmData = remember(alert.data) {
        try {
            val type = object : TypeToken<Map<String, Any>>() {}.type
            // "null" data (e.g. a just-created alarm) parses to null: treat it as empty
            gson.fromJson<Map<String, Any>?>(alert.data, type) ?: emptyMap()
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
    // "" until the user picks a time (new alarms start without one)
    val time = (effectiveData["time"] as? String) ?: ""
    val days = remember(effectiveData) {
        @Suppress("UNCHECKED_CAST")
        (effectiveData["days"] as? List<String>) ?: emptyList()
    }
    val enabled = (effectiveData["enabled"] as? Boolean) ?: true
    // Ephemeral Alarm: the alarm deletes itself once dismissed; never with repeat days
    val ephemeral = (effectiveData["ephemeral"] as? Boolean) ?: false

    // Settings from ViewModel
    val timeFormat by viewModel.timeFormat.collectAsState()
    val weekStartDay by viewModel.weekStartDay.collectAsState()

    // Local state for name editing
    var nameText by remember(alert.name) { mutableStateOf(alert.name ?: "") }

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
    // Time box: exactly wide enough for "22:22" (same width in 12-hour mode);
    // the name field gets the rest of the row
    val timeStyle = MaterialTheme.typography.titleLarge.copy(
        fontWeight = FontWeight.Bold,
        color = AlertCardColors.Content
    )
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val timeBoxWidth = remember(timeStyle, density) {
        with(density) { textMeasurer.measure("22:22", timeStyle).size.width.toDp() } + 2.dp
    }
    // This alarm's sound picker is hidden behind the 🔊 button
    var soundOpen by remember { mutableStateOf(false) }

    // Opens the time picker pre-set to the current alarm time.
    val openTimePicker: () -> Unit = {
        // No time yet: open the picker at the current time
        val parts = time.split(":")
        val nowTime = java.time.LocalTime.now()
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: nowTime.hour
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: nowTime.minute
        TimePickerDialog(
            context,
            { _, selectedHour, selectedMinute ->
                val newTime = "%02d:%02d".format(selectedHour, selectedMinute)
                // Setting a time never adds a repeat day: no days = rings at the next occurrence
                saveAlarm(viewModel, alert.id, nameText, newTime, days, enabled, effectiveData)
            },
            hour,
            minute,
            timeFormat == "24hour" // Use 24h view if setting is "24hour"
        ).show()
    }

    // Just created with the + button: open the time picker once the card is shown
    val openPickerForId by viewModel.openTimePickerForId.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openPickerForId) {
        if (openPickerForId == alert.id) {
            viewModel.consumeOpenTimePicker()
            openTimePicker()
        }
    }
    // Compact layout: two rows inside a tight card.
    //   Row 1: time · name · On/Off · delete
    //   Row 2: seven tappable day letters
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = AlertCardColors.background(alternate, enabled),
            contentColor = AlertCardColors.Content
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, AlertCardColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Three lines: (1) On/Off · time · 🔊 · … · delete, (2) name, (3) days
            // ─── Line 1: [On/Off · 🔊] · time (centered) · [❌ at the right] ───
            // The two sides take equal width, so the time sits in the middle of the row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // On/Off pill (control height, text centered)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .height(AlertCardControls.ControlHeight)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AlertCardColors.Content)
                            .clickable { saveAlarm(viewModel, alert.id, nameText, time, days, !enabled, effectiveData) }
                            .padding(horizontal = 10.dp)
                    ) {
                        Text(
                            text = if (enabled) "On" else "Off",
                            color = if (enabled) EnabledGreen else OffPillText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    // Sound: grey = default, colored = this alarm has its own sound
                    SoundToggleButton(
                        soundId = effectiveData["sound"] as? String,
                        open = soundOpen,
                        onToggle = { soundOpen = !soundOpen }
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(timeBoxWidth)
                        .height(AlertCardControls.ControlHeight)
                        .alpha(contentAlpha)
                        .clickable(onClick = openTimePicker)
                ) {
                    Text(
                        text = displayTime,
                        style = timeStyle,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        textAlign = TextAlign.Center
                    )
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Ephemeral Alarm (🗑), between the time and delete
                        AlertEphemeralButton(
                            on = ephemeral,
                            locked = days.isNotEmpty(),
                            onToggle = {
                                val withEphemeral = LinkedHashMap<String, Any?>(effectiveData)
                                withEphemeral["ephemeral"] = !ephemeral
                                saveAlarm(viewModel, alert.id, nameText, time, days, enabled, withEphemeral)
                            }
                        )
                        // Delete
                        AlertDeleteButton(onClick = { viewModel.deleteStandaloneAlert(alert.id) })
                    }
                }
            }
            // ─── Line 2: the alarm name on its own line ───────────────────
            AlertNameField(
                value = nameText,
                onValueChange = { nameText = it },
                placeholder = "Alarm name",
                onCommit = { committed ->
                    if (committed != (alert.name ?: "")) {
                        saveAlarm(viewModel, alert.id, committed, time, days, enabled, effectiveData)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(contentAlpha)
            )
            // ─── Line 3: day circles (initial letter; tap to toggle) ──────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(contentAlpha),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                orderedDays.forEach { day ->
                    val isSelected = days.contains(day)
                    AlarmDayCircle(
                        day = day,
                        selected = isSelected,
                        onClick = {
                            val updatedDays = if (isSelected) days - day else days + day
                            // A repeating alarm can't be ephemeral
                            val base = if (updatedDays.isNotEmpty() && ephemeral) {
                                LinkedHashMap<String, Any?>(effectiveData).also { it["ephemeral"] = false }
                            } else effectiveData
                            saveAlarm(viewModel, alert.id, nameText, time, updatedDays, enabled, base)
                        }
                    )
                }
            }
            // ─── Below the days, while open: sound picker (sound library, category "alarm") ───
            if (soundOpen) SoundPicker(
                category = SoundCategory.ALARM,
                soundId = effectiveData["sound"] as? String,
                onSoundChange = { newSound ->
                    val withSound = LinkedHashMap<String, Any?>(effectiveData)
                    if (newSound.isNullOrBlank()) withSound.remove("sound") else withSound["sound"] = newSound
                    saveAlarm(viewModel, alert.id, nameText, time, days, enabled, withSound)
                },
                label = null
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
    // No time set yet — show a placeholder (tap it to pick a time)
    if (time.isBlank()) return "--:--"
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
