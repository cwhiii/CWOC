package com.cwoc.app.ui.screens.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cwoc.app.data.local.entity.StandaloneAlertEntity
import com.cwoc.app.ui.components.CwocSectionHeading
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import com.cwoc.app.domain.sort.SortField
import com.cwoc.app.domain.sort.SortState
import com.cwoc.app.ui.viewmodel.FilterSortViewModel
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import androidx.compose.foundation.lazy.LazyListScope

/** Manual-order keys, one per column — the same keys web uses. */
private const val ORDER_KEY_ALARM = "sa_alarm"
private const val ORDER_KEY_TIMER = "sa_timer"
private const val ORDER_KEY_STOPWATCH = "sa_stopwatch"

/**
 * Independent Alerts Board — displays three vertically stacked sections:
 * 🔔 Alarms, ⏱ Timers, ⏲ Stopwatches.
 *
 * Order comes from the sidebar Order dropdown (Manual or Time, the only two
 * options in this view, shared with web via the server):
 *   - Manual: each column uses its saved drag order; long-press a card and drag
 *     to reorder.
 *   - Time: alarms by time of day (00:00→23:59, ignoring repeat days), timers by
 *     duration (shortest first); stopwatches have no time and stay in manual order.
 *
 * Validates: Requirements 3.1, 3.4, 3.5, 3.6
 */
@Composable
fun IndependentAlertsBoard(
    viewModel: AlertsViewModel,
    modifier: Modifier = Modifier,
    filterSortViewModel: FilterSortViewModel? = null
) {
    val standaloneAlerts by viewModel.standaloneAlerts.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val sortState = filterSortViewModel?.sortState?.collectAsState()?.value ?: SortState(field = SortField.MANUAL)
    val ordersVersion = filterSortViewModel?.manualOrdersVersion?.collectAsState()?.value ?: 0
    val timeMode = sortState.field == SortField.TIME

    fun ordered(type: String, key: String): List<StandaloneAlertEntity> {
        val items = standaloneAlerts.filter { it.type == type }
        return when {
            timeMode && type == "alarm" -> items.sortedWith(
                compareBy<StandaloneAlertEntity>({ alarmMinutes(it) }, { it.name.orEmpty().lowercase() })
            )
            timeMode && type == "timer" -> items.sortedWith(
                compareBy<StandaloneAlertEntity>({ timerSeconds(it) }, { it.name.orEmpty().lowercase() })
            )
            else -> applyManualOrder(items, filterSortViewModel?.getManualOrderFor(key) ?: emptyList())
        }
    }

    val alarms = remember(standaloneAlerts, sortState, ordersVersion) { ordered("alarm", ORDER_KEY_ALARM) }
    val timers = remember(standaloneAlerts, sortState, ordersVersion) { ordered("timer", ORDER_KEY_TIMER) }
    val stopwatches = remember(standaloneAlerts, sortState, ordersVersion) { ordered("stopwatch", ORDER_KEY_STOPWATCH) }

    // Persist a new order for one column.
    val saveOrder: (String, List<StandaloneAlertEntity>, Int, Int) -> Unit = { key, list, from, to ->
        val ids = list.map { it.id }.toMutableList()
        ids.add(to, ids.removeAt(from))
        android.util.Log.d("CWOC_SORT", "Independent board reorder $key: $from → $to")
        filterSortViewModel?.saveManualOrderFor(key, ids)
    }

    val pendingDelete by viewModel.pendingAlertDelete.collectAsState()
    // A new alert goes first in its section; scroll (up, if needed) to that
    // section's header. List items: [error] · header · section × 3 (one item each).
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val newlyCreatedType by viewModel.newlyCreatedType.collectAsState()
    androidx.compose.runtime.LaunchedEffect(newlyCreatedType, standaloneAlerts) {
        val type = newlyCreatedType ?: return@LaunchedEffect
        val base = if (errorMessage != null) 1 else 0
        val headerIndex = base + when (type) {
            "alarm" -> 0
            "timer" -> 2
            else -> 4
        }
        android.util.Log.d("CWOC_ALERTS", "Scrolling to new $type (list index $headerIndex)")
        listState.animateScrollToItem(headerIndex)
        viewModel.consumeNewlyCreated()
    }
    Box(modifier = modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        // Tight gap between cards; section headers add their own 8dp spacer above.
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ─── Error display (temporary debug) ──────────────────────────────
        if (errorMessage != null) {
            item {
                Text(
                    text = "ERROR: $errorMessage",
                    color = Color.Red,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                )
            }
        }

        // ─── Alarms Section ───────────────────────────────────────────────
        item {
            SectionHeader(label = "🔔 Alarms", onAddClick = { viewModel.createAlarm() })
        }
        reorderableSection(
            items = alarms,
            emptyMessage = "No independent alarms yet.",
            dragEnabled = !timeMode,
            onReorder = { from, to -> saveOrder(ORDER_KEY_ALARM, alarms, from, to) }
        ) { alarm, alternate -> IndependentAlarmCard(alert = alarm, viewModel = viewModel, alternate = alternate) }

        // ─── Timers Section ───────────────────────────────────────────────
        item {
            Spacer(modifier = Modifier.height(8.dp))
            SectionHeader(label = "⏱️ Timers", onAddClick = { viewModel.createTimer() })
        }
        reorderableSection(
            items = timers,
            emptyMessage = "No independent timers yet.",
            dragEnabled = !timeMode,
            onReorder = { from, to -> saveOrder(ORDER_KEY_TIMER, timers, from, to) }
        ) { timer, alternate -> IndependentTimerCard(alert = timer, viewModel = viewModel, alternate = alternate) }

        // ─── Stopwatches Section ──────────────────────────────────────────
        item {
            Spacer(modifier = Modifier.height(8.dp))
            SectionHeader(label = "⏲️ Stopwatches", onAddClick = { viewModel.createStopwatch() })
        }
        // Stopwatches have no time, so they stay manual (draggable) in both modes.
        reorderableSection(
            items = stopwatches,
            emptyMessage = "No independent stopwatches yet.",
            dragEnabled = true,
            onReorder = { from, to -> saveOrder(ORDER_KEY_STOPWATCH, stopwatches, from, to) }
        ) { stopwatch, alternate -> IndependentStopwatchCard(alert = stopwatch, viewModel = viewModel, alternate = alternate) }
    }
    // Standard undo toast after deleting an alarm, timer, or stopwatch
    pendingDelete?.let { pending ->
        androidx.compose.runtime.key(pending.id) {
            com.cwoc.app.ui.components.UndoToast(
                message = pending.message,
                onUndo = { viewModel.undoAlertDelete() },
                onExpire = { viewModel.finalizeAlertDelete(pending.id) }
            )
        }
    }
    }
}

// ─── Drag-to-reorder within one section ─────────────────────────────────────────

/**
 * Emits one section's cards into the board's LazyColumn. When [dragEnabled],
 * long-press a card and drag it; it swaps past a neighbour once dragged more
 * than half that neighbour's height. [onReorder] gets (fromIndex, toIndex).
 */
private fun LazyListScope.reorderableSection(
    items: List<StandaloneAlertEntity>,
    emptyMessage: String,
    dragEnabled: Boolean,
    onReorder: (Int, Int) -> Unit,
    card: @Composable (StandaloneAlertEntity, Boolean) -> Unit
) {
    if (items.isEmpty()) {
        item { EmptyStateText(emptyMessage) }
        return
    }
    item {
        SectionCards(items, dragEnabled, onReorder, card)
    }
}

@Composable
private fun SectionCards(
    items: List<StandaloneAlertEntity>,
    dragEnabled: Boolean,
    onReorder: (Int, Int) -> Unit,
    card: @Composable (StandaloneAlertEntity, Boolean) -> Unit
) {
    val gapPx = with(LocalDensity.current) { 6.dp.toPx() }
    val heights = remember { mutableStateMapOf<String, Int>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentItems by rememberUpdatedState(items)
    val currentOnReorder by rememberUpdatedState(onReorder)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, entity ->
            val isDragging = draggingId == entity.id
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { heights[entity.id] = it.size.height }
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer {
                        translationY = if (isDragging) dragOffset else 0f
                        shadowElevation = if (isDragging) 8f else 0f
                    }
                    .then(
                        if (dragEnabled) Modifier.pointerInput(entity.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { draggingId = entity.id; dragOffset = 0f },
                                onDrag = { change, amount -> change.consume(); dragOffset += amount.y },
                                onDragEnd = {
                                    val ids = currentItems.map { it.id }
                                    val from = ids.indexOf(entity.id)
                                    val to = reorderTargetIndex(ids, from, dragOffset, heights, gapPx)
                                    draggingId = null
                                    dragOffset = 0f
                                    if (from >= 0 && to != from) currentOnReorder(from, to)
                                },
                                onDragCancel = { draggingId = null; dragOffset = 0f }
                            )
                        } else Modifier
                    )
            ) {
                // Every other card gets the alternate (darker) shade
                card(entity, index % 2 == 1)
            }
        }
    }
}

/** Index a dragged item lands on, given how far it moved and its neighbours' heights. */
private fun reorderTargetIndex(
    ids: List<String>,
    from: Int,
    offsetPx: Float,
    heights: Map<String, Int>,
    gapPx: Float
): Int {
    if (from < 0) return from
    var index = from
    var remaining = offsetPx
    if (remaining > 0) {
        while (index < ids.lastIndex) {
            val step = (heights[ids[index + 1]] ?: 0) + gapPx
            if (remaining <= step / 2) break
            remaining -= step
            index++
        }
    } else {
        while (index > 0) {
            val step = (heights[ids[index - 1]] ?: 0) + gapPx
            if (-remaining <= step / 2) break
            remaining += step
            index--
        }
    }
    return index
}

// ─── Ordering helpers ───────────────────────────────────────────────────────────

/** Saved ids first, in saved order; anything new keeps its incoming order after them. */
/** Saved manual order; alerts not in it yet (new ones) go first, newest first — same as web. */
private fun applyManualOrder(items: List<StandaloneAlertEntity>, order: List<String>): List<StandaloneAlertEntity> {
    val position = order.withIndex().associate { (i, id) -> id to i }
    val (unordered, ordered) = items.partition { position[it.id] == null }
    return unordered.sortedByDescending { it.createdDatetime.orEmpty() } +
        ordered.sortedBy { position[it.id] ?: Int.MAX_VALUE }
}

private val boardGson = Gson()

/** Parse an alert's data JSON, handling the legacy nested {"data": {...}} shape. */
private fun alertData(entity: StandaloneAlertEntity): Map<String, Any> {
    return try {
        val type = object : TypeToken<Map<String, Any>>() {}.type
        val parsed: Map<String, Any> = boardGson.fromJson(entity.data, type) ?: emptyMap()
        @Suppress("UNCHECKED_CAST")
        val nested = parsed["data"] as? Map<String, Any>
        if (nested != null && parsed["time"] == null && parsed["totalSeconds"] == null) nested else parsed
    } catch (e: Exception) {
        android.util.Log.e("CWOC_SORT", "Bad alert data for ${entity.id}: ${e.message}")
        emptyMap()
    }
}

/** Alarm time as minutes after midnight ("HH:MM"); unparseable times sort last. */
/** Alarms with no time yet (new ones) sort first, so a new alarm is at the top. */
private fun alarmMinutes(entity: StandaloneAlertEntity): Int {
    val parts = (alertData(entity)["time"] as? String)?.split(":") ?: return Int.MIN_VALUE
    val h = parts.getOrNull(0)?.toIntOrNull() ?: return Int.MIN_VALUE
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    return h * 60 + m
}

/** Timer length in seconds; missing values sort last. */
private fun timerSeconds(entity: StandaloneAlertEntity): Double {
    return (alertData(entity)["totalSeconds"] as? Number)?.toDouble() ?: Double.MAX_VALUE
}

/**
 * Section header with label text and "+" add button.
 */
@Composable
private fun SectionHeader(
    label: String,
    onAddClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CwocSectionHeading(
            text = label,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onAddClick,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "Add $label",
                tint = Color(0xFF6B4E31)
            )
        }
    }
}

/**
 * Empty state text shown when a section has no items.
 */
@Composable
private fun EmptyStateText(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF8B7355)
        )
    }
}
