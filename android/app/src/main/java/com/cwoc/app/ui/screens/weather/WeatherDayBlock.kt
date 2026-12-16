package com.cwoc.app.ui.screens.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ─── Constants ──────────────────────────────────────────────────────────────────

/** Day block background: warm cream matching web's #fff8e1 */
private val DayBlockBg = Color(0xFFFFF8E1)

/** Today highlight background: lighter warm yellow matching web's #fffde7 */
private val TodayBg = Color(0xFFFFFDE7)

/** Has-event background: golden parchment matching web's #f0e0b0 */
private val HasEventBg = Color(0xFFF0E0B0)

/** High temp text color: firebrick matching web's #b22222 */
private val HighTempColor = Color(0xFFB22222)

/** Low temp text color: steel blue matching web's #4682b4 */
private val LowTempColor = Color(0xFF4682B4)

/** Precip text color: aged brown light matching web's #a0522d */
private val PrecipColor = Color(0xFFA0522D)

/** Default text color: aged brown dark matching web's #4a2c2a */
private val TextDark = Color(0xFF4A2C2A)



/** Border width matching web's 3px */
private val BorderWidth = 3.dp


// ─── WeatherDayBlock Composable ─────────────────────────────────────────────────

/** Day block width, matching web mobile's `.weather-day-block` (64px). */
internal val DayBlockWidth = 64.dp

/** Day block height, matching web's min-height (90px). */
internal val DayBlockHeight = 90.dp

/**
 * Individual day cell in the weather table.
 * Shows weather icon, low – high temperatures (blue/red), and precipitation, with a
 * temperature-gradient border. Matches the web's `.weather-day-block` at mobile width.
 * Week separators are drawn by the table (full height), not by the block.
 *
 * @param forecast The daily forecast data for this cell
 * @param isToday Whether this day is today
 * @param hasEvent Whether a chit exists at this location on this day
 * @param tempUnit Unit system: "imperial" for Fahrenheit, else Celsius
 * @param precipUnit Precipitation unit: "in" for inches, else "mm"
 * @param onClick Callback when the day block is tapped (navigate to that day)
 */
@Composable
fun WeatherDayBlock(
    forecast: DailyForecast,
    isToday: Boolean,
    hasEvent: Boolean,
    tempUnit: String,
    precipUnit: String,
    onClick: () -> Unit
) {
    val toFahrenheit = tempUnit == "imperial"
    val highDisplay = WeatherUtils.convertTemp(forecast.tempHigh, toFahrenheit)
    val lowDisplay = WeatherUtils.convertTemp(forecast.tempLow, toFahrenheit)
    val highBorderColor = WeatherUtils.getTempBorderColor(forecast.tempHigh)
    val lowBorderColor = WeatherUtils.getTempBorderColor(forecast.tempLow)
    val precipStr = WeatherUtils.formatPrecip(forecast.precipChance, forecast.weatherCode)
    val weatherIcon = weatherDayBlockIcon(forecast.weatherCode)

    // Same precedence as web CSS: has-event overrides today
    val bgColor = when {
        hasEvent -> HasEventBg
        isToday -> TodayBg
        else -> DayBlockBg
    }

    val tempsText = buildAnnotatedString {
        withStyle(SpanStyle(color = LowTempColor)) { append(lowDisplay?.let { "$it°" } ?: "—") }
        withStyle(SpanStyle(color = TextDark)) { append(" – ") }
        withStyle(SpanStyle(color = HighTempColor)) { append(highDisplay?.let { "$it°" } ?: "—") }
    }

    Box(
        modifier = Modifier
            .width(DayBlockWidth)
            .height(DayBlockHeight)
            .background(bgColor)
            .drawBehind {
                // Gradient border: high color at top, low color at bottom
                val borderPx = BorderWidth.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(highBorderColor, lowBorderColor),
                        startY = 0f,
                        endY = size.height
                    ),
                    topLeft = Offset(borderPx / 2f, borderPx / 2f),
                    size = Size(size.width - borderPx, size.height - borderPx),
                    style = Stroke(width = borderPx)
                )
            }
            .clickable(onClick = onClick)
            .padding(BorderWidth)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 1.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = weatherIcon, fontSize = 20.sp, textAlign = TextAlign.Center)
            Text(
                text = tempsText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
            Text(
                text = precipStr,
                fontSize = 11.sp,
                color = PrecipColor,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

// ─── Weather Icon Mapping ───────────────────────────────────────────────────────

/**
 * Maps WMO weather codes to emoji icons.
 * Matches the web's _cwocGetWeatherIcon function.
 * Package-level so it can be reused by WeatherHorizontalTable if needed.
 */
internal fun weatherDayBlockIcon(code: Int?): String {
    return when (code) {
        0 -> "☀️"
        1 -> "🌤️"
        2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55 -> "🌦️"
        56, 57 -> "🌧️"
        61, 63, 65 -> "🌧️"
        66, 67 -> "🌧️"
        71, 73, 75 -> "🌨️"
        77 -> "🌨️"
        80, 81, 82 -> "🌧️"
        85, 86 -> "🌨️"
        95 -> "⛈️"
        96, 99 -> "⛈️"
        else -> "❓"
    }
}
