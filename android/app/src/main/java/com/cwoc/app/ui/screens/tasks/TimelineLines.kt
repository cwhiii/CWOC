package com.cwoc.app.ui.screens.tasks

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Kotlin port of the web's dependency line routing (_tlRenderLines and
 * _tlRouteAroundNodes in main-timeline.js). Lines leave the right edge of the
 * prerequisite, travel only through the gaps between nodes (rounded corners),
 * and enter the left edge of the dependent. All coordinates are dp.
 */

/** A routed dependency line. */
data class TimelineLine(val fromId: String, val toId: String, val path: Path)

private data class IdRect(val id: String, val left: Float, val right: Float, val top: Float, val bottom: Float)

private data class RawLine(
    val fromId: String,
    val toId: String,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float
)

/** Build every dependency line for the given node rectangles (dp, absolute canvas coords). */
fun buildTimelineLines(graph: DependencyGraph, nodeRects: Map<String, Rect>): List<TimelineLine> {
    val rects = nodeRects.map { (id, r) -> IdRect(id, r.left, r.right, r.top, r.bottom) }

    val raw = ArrayList<RawLine>()
    for ((prereqId, dependents) in graph.forward) {
        val from = nodeRects[prereqId] ?: continue
        for (depId in dependents) {
            val to = nodeRects[depId] ?: continue
            raw.add(
                RawLine(
                    prereqId, depId,
                    from.right + 4f, from.top + from.height / 2f,
                    to.left - 4f, to.top + to.height / 2f
                )
            )
        }
    }

    // Lines sharing a vertical channel are spread 4dp apart
    val channelGroups = HashMap<Int, MutableList<Int>>()
    raw.forEachIndexed { i, line ->
        val key = (((line.startX + 30f) / 30f).roundToInt()) * 30
        channelGroups.getOrPut(key) { mutableListOf() }.add(i)
    }
    val offsets = FloatArray(raw.size)
    for (group in channelGroups.values) {
        group.forEachIndexed { gi, idx -> offsets[idx] = (gi - (group.size - 1) / 2f) * 4f }
    }

    return raw.mapIndexed { i, ld ->
        val path = if (ld.endX >= ld.startX) {
            routeAroundNodes(ld.startX, ld.startY, ld.endX, ld.endY, ld.fromId, ld.toId, rects, offsets[i])
        } else {
            // Backward: down/up from source, left, then to target
            val midY = max(ld.startY, ld.endY) + 30f + abs(offsets[i])
            Path().apply {
                moveTo(ld.startX, ld.startY)
                lineTo(ld.startX, midY)
                lineTo(ld.endX, midY)
                lineTo(ld.endX, ld.endY)
            }
        }
        TimelineLine(ld.fromId, ld.toId, path)
    }
}

/** X positions (dp) where lines cross the lane divider — used to cut gaps in it (web: _tlUpdateDividerGaps). */
fun findDividerCrossings(lines: List<TimelineLine>, dividerCenterY: Float): List<Float> {
    val xs = ArrayList<Float>()
    val measure = PathMeasure()
    for (line in lines) {
        measure.setPath(line.path, false)
        val length = measure.length
        var t = 0f
        while (t < length) {
            val pt = measure.getPosition(t)
            if (abs(pt.y - dividerCenterY) < 8f) {
                xs.add(pt.x)
                break
            }
            t += 5f
        }
    }
    return xs.sorted()
}

private fun Path.quad(cx: Float, cy: Float, x: Float, y: Float) = quadraticBezierTo(cx, cy, x, y)

/** Rounded single-bend route (web: adjacent L-route / fallback L-route). */
private fun lRoute(sx: Float, sy: Float, ex: Float, ey: Float, vertX: Float): Path {
    val dy = if (ey > sy) 1f else -1f
    val vertDist = abs(ey - sy)
    var hr = minOf(12f, vertDist / 2f, abs(vertX - sx) - 1f, abs(ex - vertX) - 1f)
    if (hr < 2f) hr = 2f
    return Path().apply {
        moveTo(sx, sy)
        lineTo(vertX - hr, sy)
        quad(vertX, sy, vertX, sy + hr * dy)
        lineTo(vertX, ey - hr * dy)
        quad(vertX, ey, vertX + hr, ey)
        lineTo(ex, ey)
    }
}

private fun routeAroundNodes(
    sx: Float, sy: Float, ex: Float, ey: Float,
    fromId: String, toId: String,
    nodeRects: List<IdRect>, lineOffset: Float
): Path {
    val maxOffset = max(5f, ((ex - sx) / 2f).toInt() - 4f)
    val vOffset = lineOffset.coerceIn(-maxOffset, maxOffset)
    val others = nodeRects.filter { it.id != fromId && it.id != toId }

    // Straight horizontal line when levels match and nothing is in the way
    if (abs(sy - ey) < 2f) {
        val blocked = others.any { nr ->
            sy >= nr.top - 2f && sy <= nr.bottom + 2f && nr.left < ex && nr.right > sx
        }
        if (!blocked) {
            return Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
        }
    }

    // Adjacent columns: simple rounded L through the gap center
    val gapSize = ex - sx
    if (gapSize > 0f && gapSize < 80f) {
        val gapCenter = ((sx + ex) / 2f).roundToInt() + vOffset
        return lRoute(sx, sy, ex, ey, gapCenter)
    }

    // Find a vertical channel that no node crosses
    val minY = min(sy, ey) - 5f
    val maxY = max(sy, ey) + 5f
    fun channelClear(x: Float) = others.none { nr ->
        x >= nr.left && x <= nr.right && nr.top < maxY && nr.bottom > minY
    }

    val gapMid = ((sx + ex) / 2f).roundToInt().toFloat()
    var vertX = gapMid
    var vertClear = false
    for (candidate in listOf(gapMid, sx + 30f, ex - 30f)) {
        vertX = candidate
        vertClear = channelClear(vertX)
        if (vertClear) break
    }
    if (!vertClear) {
        var offset = 20f
        while (offset < 200f) {
            vertX = sx + offset
            if (vertX >= ex) break
            vertClear = channelClear(vertX)
            if (vertClear) break
            offset += 10f
        }
    }

    val hStartBlocked = others.any { nr ->
        sy >= nr.top - 2f && sy <= nr.bottom + 2f && nr.left < vertX && nr.right > sx
    }
    val hEndBlocked = others.any { nr ->
        ey >= nr.top - 2f && ey <= nr.bottom + 2f && nr.left < ex && nr.right > vertX
    }

    if (hStartBlocked || hEndBlocked) {
        // Z-route through the nearest clear horizontal gap between node rows
        val inSpan = others.filter { it.left < ex && it.right > sx }
        val edges = inSpan.flatMap { listOf(it.top, it.bottom) }.sorted()
        val gapCandidates = ArrayList<Float>()
        for (i in 0 until edges.size - 1) {
            val mid = (edges[i] + edges[i + 1]) / 2f
            val clear = inSpan.none { mid >= it.top && mid <= it.bottom }
            if (clear && edges[i + 1] - edges[i] > 6f) gapCandidates.add(mid)
        }
        if (edges.isNotEmpty()) {
            gapCandidates.add(edges.first() - 15f)
            gapCandidates.add(edges.last() + 15f)
        }
        val targetY = (sy + ey) / 2f
        val horizY = if (gapCandidates.isNotEmpty()) {
            gapCandidates.minByOrNull { abs(it - targetY) }!!
        } else {
            val top = inSpan.minOfOrNull { it.top } ?: sy
            val bottom = inSpan.maxOfOrNull { it.bottom } ?: sy
            if (sy < (top + bottom) / 2f) top - 15f else bottom + 15f
        }

        val vx = ((sx + ex) / 2f).roundToInt() + vOffset
        val dy1 = if (horizY > sy) 1f else -1f
        val dy2 = if (ey > horizY) 1f else -1f
        val r1 = max(1f, minOf(10f, abs(horizY - sy) / 2f, 14f))
        val r2 = max(1f, minOf(10f, abs(ey - horizY) / 2f, 14f))
        return Path().apply {
            moveTo(sx, sy)
            lineTo(vx - r1, sy)
            quad(vx, sy, vx, sy + r1 * dy1)
            lineTo(vx, horizY - r1 * dy1)
            quad(vx, horizY, vx + r1, horizY)
            lineTo(vx - r2, horizY)
            quad(vx, horizY, vx, horizY + r2 * dy2)
            lineTo(vx, ey - r2 * dy2)
            quad(vx, ey, vx + r2, ey)
            lineTo(ex, ey)
        }
    }

    return lRoute(sx, sy, ex, ey, (sx + ex) / 2f + vOffset)
}
