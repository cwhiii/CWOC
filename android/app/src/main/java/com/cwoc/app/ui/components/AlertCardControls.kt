package com.cwoc.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared controls for the independent alert cards (alarm, timer, stopwatch), so
 * every card's top row and day circles have the same height — matching web's
 * --cwoc-alert-ctl-h (shared-alerts.css).
 */
object AlertCardControls {
    /** Height of every top-row control and of the day circles. */
    val ControlHeight: Dp = 30.dp
}

private val FieldBg = Color(0xFFFDF5E6)
private val FieldText = Color(0xFF1A1208)
private val FieldPlaceholder = Color(0xFF7A6650)
private val FieldBorder = Color(0xFFD4C4A0)

/**
 * Compact name field (light box, dark text — like web's name inputs). Calls
 * [onCommit] with the text when focus leaves the field, if it changed since focus.
 */
@Composable
fun AlertNameField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var hadFocus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(4.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = FieldText, fontSize = 15.sp),
        cursorBrush = SolidColor(FieldText),
        modifier = modifier
            .height(AlertCardControls.ControlHeight)
            .clip(shape)
            .background(FieldBg)
            .border(1.dp, FieldBorder, shape)
            .onFocusChanged { focus ->
                if (hadFocus && !focus.isFocused) onCommit(value)
                hadFocus = focus.isFocused
            },
        decorationBox = { inner ->
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.padding(horizontal = 6.dp)
            ) {
                if (value.isEmpty()) Text(placeholder, color = FieldPlaceholder, fontSize = 15.sp)
                inner()
            }
        }
    )
}

/** ❌ delete button at the control height. */
@Composable
fun AlertDeleteButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(AlertCardControls.ControlHeight)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Delete" }
    ) {
        Text("❌", fontSize = 14.sp)
    }
}

/**
 * Day-of-week circle with the day's initial. On: green with black bold text.
 * Off: grey with red text, faded and not bold (same as web's .cwoc-alarm-day).
 */
@Composable
fun AlarmDayCircle(day: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(AlertCardControls.ControlHeight)
            .alpha(if (selected) 1f else 0.5f)
            .clip(CircleShape)
            .background(if (selected) AlarmDayColors.OnBackground else AlarmDayColors.OffBackground)
            .border(1.dp, if (selected) AlarmDayColors.OnBorder else AlarmDayColors.OffBorder, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$day ${if (selected) "on" else "off"}" }
    ) {
        Text(
            text = day.take(1),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) AlarmDayColors.OnText else AlarmDayColors.OffText
        )
    }
}

/** 🔁 loop toggle at the control height: grey when off, gold when on (like the 🔊 button). */
@Composable
fun AlertLoopToggle(checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 40.dp, height = AlertCardControls.ControlHeight)
            .clip(shape)
            .background(if (checked) Color(0xFFF3C66B) else Color(0xFFE4E1DC))
            .border(1.dp, if (checked) Color(0xFF8B5A2B) else Color(0xFFB8B2A8), shape)
            .clickable(onClick = onToggle)
            .semantics { contentDescription = if (checked) "Loop: on" else "Loop: off" }
    ) {
        Text("🔁", fontSize = 15.sp, modifier = Modifier.alpha(if (checked) 1f else 0.6f))
    }
}

/** The Ephemeral Alarm explanation for each state (web: cwocEphemeralTooltip; here: a long-press toast). */
private fun ephemeralHelp(on: Boolean, locked: Boolean): String = when {
    locked -> "Ephemeral Alarm: unavailable while repeat days are selected. Remove all repeat days, then tap to turn it on."
    on -> "Ephemeral Alarm (on): this alarm is removed once it is dismissed. Tap to turn off."
    else -> "Ephemeral Alarm (off): tap to have this alarm removed once it is dismissed."
}

/**
 * 🗑 Ephemeral Alarm button at the control height, between the time and the delete button.
 * Same look as the day circles: grey and faded when off, red when on. [locked] (any repeat
 * day selected) keeps it off and ignores taps. Long-press shows what it does (the web tooltip).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlertEphemeralButton(
    on: Boolean,
    locked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val active = on && !locked
    val help = ephemeralHelp(active, locked)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(AlertCardControls.ControlHeight)
            .alpha(if (active) 1f else if (locked) 0.3f else 0.5f)
            .clip(CircleShape)
            .background(if (active) Color(0xFFC62828) else AlarmDayColors.OffBackground)
            .border(1.dp, if (active) Color(0xFF8E1B1B) else AlarmDayColors.OffBorder, CircleShape)
            .combinedClickable(
                onClick = { if (!locked) onToggle() },
                onLongClick = { android.widget.Toast.makeText(context, help, android.widget.Toast.LENGTH_LONG).show() }
            )
            .semantics { contentDescription = "Ephemeral Alarm: ${if (active) "on" else "off"}${if (locked) ", unavailable" else ""}" }
    ) {
        Text("\uD83D\uDDD1", fontSize = 14.sp)
    }
}
