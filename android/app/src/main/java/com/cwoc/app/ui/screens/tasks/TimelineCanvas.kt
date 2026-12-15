package com.cwoc.app.ui.screens.tasks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ─── Constants ──────────────────────────────────────────────────────────────────

/** Minimum zoom level (25%). */
const val TIMELINE_MIN_ZOOM = 0.25f

/** Maximum zoom level (300%). */
const val TIMELINE_MAX_ZOOM = 3.0f

// Web palette (styles-timeline.css)
private val LineColorDefault = Color(0xFF8B4513)
private val LineColorHighlighted = Color(0xFF4A2C2A)
private val LineColorCritical = Color(0xFFD4AF37)
private val LineColorDragPreview = Color(0xFF4A2C2A)
private val DividerColor = Color(0xFF8B4513)
private val MarkerLineColor = Color(0x4D8B5A2B)
private val MarkerLabelBg = Color(0xF2FDF5E6)
private val LabelColor = Color(0xFF4A2C2A)

// ─── Data classes ───────────────────────────────────────────────────────────────

/**
 * Drag-to-link state. Positions are in canvas dp coordinates so they line up
 * with the dp-based layout.
 */
data class DragLinkState(
    val sourceNodeId: String,
    val sourcePosition: Offset,
    val currentTouchPosition: Offset
)

// ─── TimelineCanvas ─────────────────────────────────────────────────────────────

/**
 * Viewport + canvas for the timeline.
 *
 * The canvas is laid out at its natural dp size (from [TimelineLayout]) and then
 * scaled/translated with a graphicsLayer anchored at the top-left, the same way
 * the web scales `.timeline-canvas` with transform-origin 0 0.
 *
 * Draws: lane labels, divider (with gaps where lines cross), date markers,
 * dependency lines, and the drag-to-link preview. [content] places the nodes.
 *
 * @param offset pan translation in px
 * @param nodeRects node rectangles in canvas dp (size depends on the zoom level)
 */
@Composable
fun TimelineCanvas(
    zoom: Float,
    offset: Offset,
    layout: TimelineLayout,
    nodeRects: Map<String, Rect>,
    graph: DependencyGraph,
    highlightedNodeId: String?,
    criticalPathActive: Boolean,
    criticalPathNodes: Set<String>,
    completedNodeIds: Set<String>,
    dragLinkState: DragLinkState?,
    onZoomChange: (Float) -> Unit,
    onOffsetChange: (Offset) -> Unit,
    onTapEmptySpace: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current.density
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    // Gesture lambdas are created once; read the latest values through these.
    val zoomNow by rememberUpdatedState(zoom)
    val offsetNow by rememberUpdatedState(offset)
    val layoutNow by rememberUpdatedState(layout)
    val viewportNow by rememberUpdatedState(viewportSize)
    val onZoomNow by rememberUpdatedState(onZoomChange)
    val onOffsetNow by rememberUpdatedState(onOffsetChange)
    val onTapNow by rememberUpdatedState(onTapEmptySpace)

    val lines = remember(graph, nodeRects) { buildTimelineLines(graph, nodeRects) }
    val dividerCrossings = remember(lines, layout) {
        if (layout.showLanes) findDividerCrossings(lines, layout.dividerY + 2f) else emptyList()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val oldZoom = zoomNow
                    val newZoom = (oldZoom * gestureZoom).coerceIn(TIMELINE_MIN_ZOOM, TIMELINE_MAX_ZOOM)
                    val ratio = newZoom / oldZoom
                    // Keep the point under the fingers fixed while zooming, then pan
                    val x = centroid.x - (centroid.x - offsetNow.x) * ratio + pan.x
                    val y = centroid.y - (centroid.y - offsetNow.y) * ratio + pan.y
                    val clamped = clampTimelineOffset(
                        Offset(x, y), newZoom, layoutNow, viewportNow, density
                    )
                    onZoomNow(newZoom)
                    onOffsetNow(clamped)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTapNow() })
            }
    ) {
        Box(
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .size(layout.canvasWidth.dp, layout.canvasHeight.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offset.x
                    translationY = offset.y
                }
        ) {
            // Lines, dividers, markers
            Canvas(modifier = Modifier.fillMaxSize()) {
                scale(scaleX = density, scaleY = density, pivot = Offset.Zero) {
                    drawLanes(layout, dividerCrossings)
                    drawDependencyLines(
                        lines, highlightedNodeId, criticalPathActive, criticalPathNodes, completedNodeIds
                    )
                    if (dragLinkState != null) {
                        drawLine(
                            color = LineColorDragPreview,
                            start = dragLinkState.sourcePosition,
                            end = dragLinkState.currentTouchPosition,
                            strokeWidth = 2f,
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)),
                            alpha = 0.7f
                        )
                    }
                }
            }

            // Lane labels and date marker labels
            if (layout.showLanes) {
                LaneLabel("📅 Dated Tasks", layout.datedLabelY)
                LaneLabel("📋 Undated Tasks", layout.undatedLabelY)
                for (marker in layout.markers) {
                    Text(
                        text = marker.label,
                        color = LabelColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .offset(marker.x.dp, (layout.datedTop + 2f).dp)
                            .background(MarkerLabelBg, androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            content()
        }
    }
}

@Composable
private fun LaneLabel(text: String, y: Float) {
    Text(
        text = text,
        color = LabelColor,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .offset(0.dp, y.dp)
            .padding(start = 16.dp, top = 4.dp)
    )
}

// ─── Drawing helpers (dp coordinate space) ──────────────────────────────────────

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLanes(
    layout: TimelineLayout,
    dividerCrossings: List<Float>
) {
    if (!layout.showLanes) return

    // Date marker lines (dated lane only)
    for (marker in layout.markers) {
        drawLine(
            color = MarkerLineColor,
            start = Offset(marker.x, layout.datedTop),
            end = Offset(marker.x, layout.datedTop + layout.datedHeight),
            strokeWidth = 1f
        )
    }

    // Lane divider with 12dp gaps where dependency lines cross it
    val dividerAlpha = 0.8f
    var segmentStart = 0f
    for (x in dividerCrossings) {
        val gapStart = x - 6f
        val gapEnd = x + 6f
        if (gapStart > segmentStart) {
            drawRect(
                DividerColor.copy(alpha = dividerAlpha),
                topLeft = Offset(segmentStart, layout.dividerY),
                size = Size(gapStart - segmentStart, 4f)
            )
        }
        segmentStart = maxOf(segmentStart, gapEnd)
    }
    if (layout.canvasWidth > segmentStart) {
        drawRect(
            DividerColor.copy(alpha = dividerAlpha),
            topLeft = Offset(segmentStart, layout.dividerY),
            size = Size(layout.canvasWidth - segmentStart, 4f)
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDependencyLines(
    lines: List<TimelineLine>,
    highlightedNodeId: String?,
    criticalPathActive: Boolean,
    criticalPathNodes: Set<String>,
    completedNodeIds: Set<String>
) {
    for (line in lines) {
        val isCritical = criticalPathActive &&
            line.fromId in criticalPathNodes && line.toId in criticalPathNodes
        val isHighlighted = highlightedNodeId != null &&
            (line.fromId == highlightedNodeId || line.toId == highlightedNodeId)
        val bothComplete = line.fromId in completedNodeIds && line.toId in completedNodeIds

        var color = LineColorDefault
        var width = 2f
        var alpha = 1f
        var dashed = false
        when {
            isCritical -> { color = LineColorCritical; width = 4f }
            isHighlighted -> { color = LineColorHighlighted; width = 4f }
            else -> {
                if (bothComplete) { alpha = 0.4f; dashed = true }
                if (criticalPathActive) alpha = 0.35f
            }
        }
        drawPath(
            path = line.path,
            color = color,
            alpha = alpha,
            style = Stroke(
                width = width,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null
            )
        )
    }
}

// ─── Pan clamping ───────────────────────────────────────────────────────────────

/** Keep the scaled canvas from being dragged completely out of the viewport. */
private fun clampTimelineOffset(
    offset: Offset,
    zoom: Float,
    layout: TimelineLayout,
    viewport: IntSize,
    density: Float
): Offset {
    val scaledW = layout.canvasWidth * density * zoom
    val scaledH = layout.canvasHeight * density * zoom
    val minX = minOf(0f, viewport.width - scaledW)
    val minY = minOf(0f, viewport.height - scaledH)
    return Offset(offset.x.coerceIn(minX, 0f), offset.y.coerceIn(minY, 0f))
}
