package com.cwoc.app.ui.screens.tasks

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange

// ─── Constants ──────────────────────────────────────────────────────────────────

/** Extra padding around nodes for easier hit detection (forgiving touch targets), in dp. */
private const val HIT_TEST_PADDING_DP = 12f

// ─── Hit Test Utility ───────────────────────────────────────────────────────────

/**
 * Finds which node (if any) the given canvas position overlaps.
 *
 * @param touchPosition Position in canvas dp coordinates.
 * @param nodeRects Map of chit ID → node rectangle in canvas dp coordinates.
 * @param excludeNodeId Optional node ID to skip (e.g., the drag source).
 * @return The chit ID of the hit node, or null if none was hit.
 */
fun hitTestNode(
    touchPosition: Offset,
    nodeRects: Map<String, Rect>,
    excludeNodeId: String? = null
): String? {
    for ((nodeId, rect) in nodeRects) {
        if (nodeId == excludeNodeId) continue
        if (rect.inflate(HIT_TEST_PADDING_DP).contains(touchPosition)) return nodeId
    }
    return null
}

// ─── Drag-to-Link Gesture Modifier ─────────────────────────────────────────────

/**
 * Modifier that adds drag-to-link gesture handling to a TimelineNode.
 *
 * Behavior:
 * - On long-press, starts link creation mode (calls onDragStart)
 * - While dragging, continuously reports the touch position (calls onDrag)
 * - On release, reports the final position (calls onDragEnd)
 * - If the long-press is cancelled (finger lifted too early), does nothing
 *
 * This modifier should be applied BEFORE the detectTapGestures modifier so that
 * long-press + drag is intercepted before the simple long-press callback fires.
 *
 * @param nodeId The ID of this node (source of the drag).
 * @param enabled Whether drag-to-link is enabled (disable during link mode, etc.).
 * @param onDragStart Called when long-press is detected and drag begins. Receives the initial position.
 * @param onDrag Called continuously during drag with the current touch position (in parent coordinates).
 * @param onDragEnd Called when the finger is lifted. Receives the final touch position.
 */
fun Modifier.dragToLinkGesture(
    nodeId: String,
    enabled: Boolean = true,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: (Offset) -> Unit
): Modifier {
    if (!enabled) return this

    return this.pointerInput(nodeId) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val longPress = awaitLongPressOrCancellation(down.id)

            if (longPress != null) {
                // Long press detected — start drag-to-link
                longPress.consume()
                val startPosition = longPress.position
                onDragStart(startPosition)

                // Track drag until release
                var currentPosition = startPosition
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: break

                    if (change.changedToUp()) {
                        // Finger lifted — end drag
                        change.consume()
                        onDragEnd(currentPosition)
                        break
                    }

                    // Update position during drag
                    if (change.positionChange() != Offset.Zero) {
                        change.consume()
                        currentPosition = change.position
                        onDrag(currentPosition)
                    }
                }
            }
        }
    }
}
