package com.cwoc.app.ui.screens.weather

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.cwoc.app.data.local.entity.ChitEntity
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// ─── Constants (match web mobile layout, weather.html @media max-width: 480px) ──

/** Location column width (web: 72px) */
private val RowHeaderWidth = 72.dp

/** Gap between day columns and between header column and grid (web: 6px) */
private val ColumnGap = 6.dp

/** Vertical gap between location rows (web: margin-bottom 8px) */
private val RowGap = 8.dp

/** Sticky date header background (web: #f5e6cc) */
private val DateRowBg = Color(0xFFF5E6CC)

/** Saved-location header background / border (web: #e0d4b5 / #8b4513) */
private val RowHeaderBg = Color(0xFFE0D4B5)
private val RowHeaderBorder = Color(0xFF8B4513)

/** Chit-derived city header background / border (web: #f0e6cc / #a0522d) */
private val CityHeaderBg = Color(0xFFF0E6CC)
private val CityHeaderBorder = Color(0xFFA0522D)

private val TextDark = Color(0xFF4A2C2A)
private val DragHandleColor = Color(0xFFA0522D)

/** Week separator line: aged brown dark at 70% (web: .wx-week-line) */
private val WeekLineColor = Color(0xB34A2C2A)

private const val DragElevation = 12f
private const val DragAlpha = 0.85f

/** One rendered table row: a saved location or a chit-derived city. */
private data class WxRow(
    val forecast: LocationForecast,
    val savedIndex: Int,          // index in the ordered saved list, -1 for city rows
    val isCity: Boolean,
    /** Dates that show a weather block; null = every date. */
    val visibleOnDates: Set<String>?
)

// ─── WeatherHorizontalTable Composable ──────────────────────────────────────────

/**
 * Weather table matching the web page: a sticky date header, a fixed location
 * column, a horizontally scrolling grid of day blocks, and week-separator lines that
 * run the full table height and slide out of view under the location column.
 *
 * Only the default location shows weather on every date. Every other location (and
 * every chit-derived city row) only shows blocks on dates that have a chit there.
 *
 * Long-press a location header to drag-reorder saved rows; tap it to see the full name.
 */
@Composable
fun WeatherHorizontalTable(
    forecasts: List<LocationForecast>,
    cityForecasts: List<LocationForecast> = emptyList(),
    chits: List<ChitEntity>,
    period: WeatherPeriod,
    periodOffset: Int,
    weekStartDay: Int,
    defaultLocationName: String?,
    tempUnit: String,
    precipUnit: String,
    rowOrder: List<String>,
    onDayClick: (String) -> Unit,
    onReorder: (Int, Int) -> Unit
) {
    val context = LocalContext.current

    val orderedForecasts = remember(forecasts, rowOrder) { applyRowOrder(forecasts, rowOrder) }

    val visibleDates = remember(orderedForecasts, period, periodOffset) {
        computeVisibleDates(orderedForecasts, period, periodOffset)
    }

    val eventMap = remember(chits, orderedForecasts) {
        WeatherUtils.buildLocDateMap(chits, orderedForecasts)
    }

    // Fall back to the first saved location when none is marked default
    val defaultName = defaultLocationName ?: forecasts.firstOrNull()?.locationName

    val rows = remember(orderedForecasts, cityForecasts, eventMap, defaultName) {
        val saved = orderedForecasts.mapIndexed { index, forecast ->
            val isDefault = forecast.locationName == defaultName
            WxRow(forecast, index, false, if (isDefault) null else (eventMap[index] ?: emptySet()))
        }
        val cities = cityForecasts.map { WxRow(it, -1, true, it.eventDates) }
        saved + cities
    }

    val today = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    // Indices (> 0) of dates that start a week. Web skips index 0: no line before the first day.
    val weekStartIndices = remember(visibleDates, weekStartDay) {
        visibleDates.indices.filter { it > 0 && WeatherUtils.isWeekStart(visibleDates[it], weekStartDay) }
    }

    // ─── Drag-to-Reorder State ──────────────────────────────────────────────
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val horizontalScrollState = rememberScrollState()
    val verticalScrollState = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        // ─── Sticky Date Header (scrolls horizontally with the grid) ────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DateRowBg)
                .padding(vertical = 4.dp)
        ) {
            Spacer(modifier = Modifier.width(RowHeaderWidth + ColumnGap))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(horizontalScrollState),
                horizontalArrangement = Arrangement.spacedBy(ColumnGap)
            ) {
                visibleDates.forEach { dateStr ->
                    Column(
                        modifier = Modifier.width(DayBlockWidth).padding(vertical = 4.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = formatDayOfWeek(dateStr),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextDark.copy(alpha = 0.8f)
                        )
                        Text(
                            text = formatMonthDay(dateStr),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextDark,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // ─── Body: fixed location column + horizontally scrolling grid ──────
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(verticalScrollState)
        ) {
            // Location column
            Column(modifier = Modifier.width(RowHeaderWidth)) {
                rows.forEach { row ->
                    val isDragging = row.savedIndex >= 0 && draggedIndex == row.savedIndex
                    RowHeaderCell(
                        row = row,
                        isDragging = isDragging,
                        dragOffsetY = dragOffsetY,
                        onTap = { showFullName(context, row.forecast) },
                        dragModifier = if (row.savedIndex >= 0) {
                            Modifier.pointerInput(row.savedIndex, rows.size) {
                                val pitch = (DayBlockHeight + RowGap).toPx()
                                var target = -1
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { draggedIndex = row.savedIndex; dragOffsetY = 0f; target = row.savedIndex },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffsetY += dragAmount.y
                                        target = (row.savedIndex + (dragOffsetY / pitch).roundToInt())
                                            .coerceIn(0, orderedForecasts.size - 1)
                                    },
                                    onDragEnd = {
                                        if (target >= 0 && target != row.savedIndex) onReorder(row.savedIndex, target)
                                        draggedIndex = -1; dragOffsetY = 0f
                                    },
                                    onDragCancel = { draggedIndex = -1; dragOffsetY = 0f }
                                )
                            }
                        } else Modifier
                    )
                    Spacer(modifier = Modifier.height(RowGap))
                }
            }

            Spacer(modifier = Modifier.width(ColumnGap))

            // Day-block grid. Week lines are drawn here, so the scroll viewport clips them
            // and they disappear as they reach the location column.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(horizontalScrollState)
            ) {
                Column(
                    modifier = Modifier.drawBehind {
                        val pitch = (DayBlockWidth + ColumnGap).toPx()
                        val halfGap = ColumnGap.toPx() / 2f
                        weekStartIndices.forEach { i ->
                            val x = i * pitch - halfGap
                            drawLine(
                                color = WeekLineColor,
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 2.dp.toPx()
                            )
                        }
                    }
                ) {
                    rows.forEach { row ->
                        val isDragging = row.savedIndex >= 0 && draggedIndex == row.savedIndex
                        Row(
                            modifier = Modifier
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    if (isDragging) {
                                        translationY = dragOffsetY
                                        shadowElevation = DragElevation
                                        alpha = DragAlpha
                                    }
                                },
                            horizontalArrangement = Arrangement.spacedBy(ColumnGap)
                        ) {
                            visibleDates.forEach { dateStr ->
                                val daily = row.forecast.daily.find { it.date == dateStr }
                                val hasEvent = row.isCity || eventMap[row.savedIndex]?.contains(dateStr) == true
                                val shown = row.visibleOnDates?.contains(dateStr) ?: true
                                if (daily != null && shown) {
                                    WeatherDayBlock(
                                        forecast = daily,
                                        isToday = dateStr == today,
                                        hasEvent = hasEvent,
                                        tempUnit = tempUnit,
                                        precipUnit = precipUnit,
                                        onClick = { onDayClick(dateStr) }
                                    )
                                } else {
                                    // Invisible placeholder keeps columns aligned (web: visibility:hidden)
                                    Spacer(modifier = Modifier.width(DayBlockWidth).height(DayBlockHeight))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(RowGap))
                    }
                }
            }
        }
    }
}

/** Location header cell: drag handle + label (address hidden, as on mobile web). */
@Composable
private fun RowHeaderCell(
    row: WxRow,
    isDragging: Boolean,
    dragOffsetY: Float,
    onTap: () -> Unit,
    dragModifier: Modifier
) {
    val shape = RoundedCornerShape(5.dp)
    val bg = if (row.isCity) CityHeaderBg else RowHeaderBg
    val border = if (row.isCity) CityHeaderBorder else RowHeaderBorder
    Column(
        modifier = Modifier
            .width(RowHeaderWidth)
            .height(DayBlockHeight)
            .zIndex(if (isDragging) 1f else 0f)
            .graphicsLayer {
                if (isDragging) {
                    translationY = dragOffsetY
                    shadowElevation = DragElevation
                    alpha = DragAlpha
                }
            }
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onTap)
            .then(dragModifier)
            .padding(4.dp),
        verticalArrangement = Arrangement.Top
    ) {
        if (!row.isCity) {
            Text(
                text = "☰",
                fontSize = 10.sp,
                color = DragHandleColor.copy(alpha = 0.5f),
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }
        Text(
            // Web hides the 📍 prefix on mobile
            text = row.forecast.locationName.removePrefix("📍").trim(),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = TextDark,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Tap on a location header shows its full name (web: _wxInitCityTap). */
private fun showFullName(context: android.content.Context, forecast: LocationForecast) {
    val fullName = forecast.locationName +
        (if (forecast.address.isNotBlank()) " — ${forecast.address}" else "")
    if (fullName.isNotBlank()) Toast.makeText(context, fullName, Toast.LENGTH_SHORT).show()
}

// ─── Row Order Logic ────────────────────────────────────────────────────────────

/**
 * Apply saved row order to the forecasts list.
 * Locations in rowOrder appear first in that order; any remaining locations
 * (new or not in the saved order) appear after in their original order.
 *
 * @param forecasts Original list of location forecasts
 * @param rowOrder Saved order of location names
 * @return Reordered list of location forecasts
 */
private fun applyRowOrder(
    forecasts: List<LocationForecast>,
    rowOrder: List<String>
): List<LocationForecast> {
    if (rowOrder.isEmpty()) return forecasts

    val byName = forecasts.associateBy { it.locationName }
    val ordered = mutableListOf<LocationForecast>()

    // Add locations in saved order
    for (name in rowOrder) {
        byName[name]?.let { ordered.add(it) }
    }

    // Add any remaining locations not in the saved order
    for (forecast in forecasts) {
        if (forecast.locationName !in rowOrder) {
            ordered.add(forecast)
        }
    }

    return ordered
}

// ─── Visible Dates Computation ──────────────────────────────────────────────────

/**
 * Compute the list of visible date strings based on the current period and offset.
 * If period is FORECAST_MAX, returns all available dates from the first forecast.
 *
 * @param forecasts Ordered list of location forecasts
 * @param period Current weather period filter
 * @param periodOffset Current period offset
 * @return List of YYYY-MM-DD date strings to display as columns
 */
private fun computeVisibleDates(
    forecasts: List<LocationForecast>,
    period: WeatherPeriod,
    periodOffset: Int
): List<String> {
    // Get all available dates from the first forecast (they should all have the same dates)
    val allDates = forecasts.firstOrNull()?.daily?.map { it.date } ?: return emptyList()

    if (period == WeatherPeriod.FORECAST_MAX) return allDates

    val range = WeatherUtils.computePeriodRange(period, periodOffset, 7) ?: return allDates
    val startStr = range.first.format(DateTimeFormatter.ISO_LOCAL_DATE)
    val endStr = range.second.format(DateTimeFormatter.ISO_LOCAL_DATE)

    return allDates.filter { it in startStr..endStr }
}

// ─── Date Formatting Helpers ────────────────────────────────────────────────────

private val DowNames = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
private val MonthNames = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Day-of-week abbreviation (Sun, Mon, ...) for a YYYY-MM-DD string. */
private fun formatDayOfWeek(dateStr: String): String {
    return try {
        DowNames[LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE).dayOfWeek.value % 7]
    } catch (_: Exception) {
        "?"
    }
}

/** "Jan 5" style label for a YYYY-MM-DD string (matches web's _wxFormatDate). */
private fun formatMonthDay(dateStr: String): String {
    return try {
        val date = LocalDate.parse(dateStr, DateTimeFormatter.ISO_LOCAL_DATE)
        "${MonthNames[date.monthValue - 1]} ${date.dayOfMonth}"
    } catch (_: Exception) {
        "?"
    }
}
