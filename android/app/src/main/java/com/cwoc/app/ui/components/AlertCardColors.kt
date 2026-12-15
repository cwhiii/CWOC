package com.cwoc.app.ui.components

import androidx.compose.ui.graphics.Color

/**
 * Alarm day-of-week pill colors, shared by the independent alarm card and the
 * chit editor's alarm form (and matching web's .cwoc-alarm-day in shared-editor.css):
 * green with black text when the day is on, grey with red text when it's off.
 */
object AlarmDayColors {
    val OnBackground = Color(0xFF6FBF73)
    val OnBorder = Color(0xFF3D8B40)
    val OnText = Color.Black
    val OffBackground = Color(0xFFD9D6D0)
    val OffBorder = Color(0xFFA9A39A)
    val OffText = Color(0xFFB22222)
}

/**
 * Independent alert card colors (alarm, timer, stopwatch): the dashboard button
 * color (web --btn-bg #8B5A2B / --btn-border #5A3F2A) with light content, one
 * thin border — matching web's .cwoc-alarm-card / .sa-card. Text fields inside
 * keep their own light backgrounds.
 */
object AlertCardColors {
    val Background = Color(0xFF8B5A2B)
    val DisabledBackground = Color(0xFF6E5A46)
    /** Light gold border (web: #e8c872) */
    val Border = Color(0xFFE8C872)
    /** Text and icons on the card */
    val Content = Color(0xFFFDF5E6)
    /** Placeholder text on the card */
    val ContentMuted = Color(0xFFD2B48C)
    /** Every other card is a darker brown so stacked cards don't blend together (web: .sa-card-alt) */
    val AltBackground = Color(0xFF5E3D22)
    val DisabledAltBackground = Color(0xFF574A3D)

    /** Card background for its position (alternate = odd index in its section) and state. */
    fun background(alternate: Boolean, enabled: Boolean = true): Color = when {
        alternate && enabled -> AltBackground
        alternate -> DisabledAltBackground
        enabled -> Background
        else -> DisabledBackground
    }
}
