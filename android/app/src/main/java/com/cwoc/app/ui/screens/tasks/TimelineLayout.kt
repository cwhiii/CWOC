package com.cwoc.app.ui.screens.tasks

import com.cwoc.app.data.local.entity.ChitEntity
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

// ─── Layout result ──────────────────────────────────────────────────────────────

/** Vertical date line + label in the dated lane (web: .tl-date-marker). */
data class TimelineMarker(val x: Float, val label: String)

/**
 * Complete geometry of the timeline canvas. All values are in dp.
 * `positions` are ABSOLUTE canvas coordinates (lane offset already added).
 * Mirrors the web's lane structure: label → dated lane → divider → label → undated lane.
 */
data class TimelineLayout(
    val positions: Map<String, NodePosition>,
    val canvasWidth: Float,
    val canvasHeight: Float,
    val showLanes: Boolean,
    val datedLabelY: Float,
    val datedTop: Float,
    val datedHeight: Float,
    val dividerY: Float,
    val undatedLabelY: Float,
    val undatedTop: Float,
    val undatedHeight: Float,
    val markers: List<TimelineMarker>
) {
    companion object {
        val EMPTY = TimelineLayout(
            emptyMap(), 0f, 0f, false, 0f, 0f, 0f, 0f, 0f, 0f, 0f, emptyList()
        )
    }
}

// ─── Layout engine ──────────────────────────────────────────────────────────────

/**
 * Kotlin port of the web's main-timeline-algo.js layouts (_tlLayoutByDate,
 * _tlLayoutByDependency) and main-timeline.js canvas sizing (_tlSizeCanvas).
 * Same constants, same placement rules, so the app shows the same picture as the
 * mobile web timeline. Pure Kotlin, no Android dependencies.
 */
object TimelineLayoutEngine {

    // Layout constants (web: _tlLayoutByDate / _tlLayoutByDependency)
    private const val NODE_W = 180f
    private const val NODE_H = 52f
    private const val H_GAP = 60f
    private const val V_GAP = 10f
    private const val TOP_PAD = 30f
    private const val LEFT_PAD = 12f
    private const val COL_W = NODE_W + H_GAP
    private const val DEP_V_GAP = 14f
    private const val DEP_PAD = 16f

    // Canvas structure (web: lane labels, divider, margins)
    private const val LANE_LABEL_H = 24f
    private const val DIVIDER_MARGIN = 4f
    private const val DIVIDER_H = 4f

    private fun titleKey(chit: ChitEntity) = (chit.title ?: "").lowercase()

    /** Web: _tlChitHasDate — only due_datetime counts. */
    private fun hasDate(chit: ChitEntity) = !chit.dueDatetime.isNullOrEmpty()

    /** Web: _tlGetEffectiveDate — first 10 chars of due_datetime. */
    private fun effectiveDate(chit: ChitEntity): String {
        val dt = chit.dueDatetime ?: ""
        return if (dt.length >= 10) dt.substring(0, 10) else dt
    }

    /** Web: _tlFormatDateLabel — "Mon Jan 5". */
    fun formatDateLabel(dateStr: String): String {
        return try {
            val d = LocalDate.parse(dateStr)
            val dow = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            val mon = d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            "$dow $mon ${d.dayOfMonth}"
        } catch (_: Exception) {
            dateStr
        }
    }

    // ── Public entry point ───────────────────────────────────────────────────

    fun layout(chits: List<ChitEntity>, mode: TimelineOrderMode): TimelineLayout {
        if (chits.isEmpty()) return TimelineLayout.EMPTY
        return if (mode == TimelineOrderMode.BY_DEPENDENCY) {
            buildDependencyCanvas(layoutByDependency(chits))
        } else {
            buildDateCanvas(chits, layoutByDate(chits))
        }
    }

    // ── Canvas sizing (web: _tlSizeCanvas) ───────────────────────────────────

    private fun buildDateCanvas(chits: List<ChitEntity>, rel: Map<String, NodePosition>): TimelineLayout {
        var maxX = 0f
        var maxDatedBottom = 0f
        var maxUndatedBottom = 0f
        var undatedMinY = Float.POSITIVE_INFINITY
        for (pos in rel.values) {
            maxX = maxOf(maxX, pos.x + NODE_W + 60f)
            val bottom = pos.y + NODE_H + 20f
            if (pos.lane == "dated") {
                maxDatedBottom = maxOf(maxDatedBottom, bottom)
            } else {
                undatedMinY = minOf(undatedMinY, pos.y)
                maxUndatedBottom = maxOf(maxUndatedBottom, bottom)
            }
        }
        if (undatedMinY == Float.POSITIVE_INFINITY) undatedMinY = 0f

        val datedHeight = maxOf(80f, maxDatedBottom + 10f)
        val undatedContent = if (maxUndatedBottom > 0f) maxUndatedBottom - undatedMinY + 40f else 0f
        val undatedHeight = maxOf(80f, undatedContent) + 60f

        val datedLabelY = 0f
        val datedTop = LANE_LABEL_H
        val dividerY = datedTop + datedHeight + DIVIDER_MARGIN
        val undatedLabelY = dividerY + DIVIDER_H + DIVIDER_MARGIN
        val undatedTop = undatedLabelY + LANE_LABEL_H

        val absolute = HashMap<String, NodePosition>()
        for ((id, pos) in rel) {
            val laneTop = if (pos.lane == "dated") datedTop else undatedTop
            absolute[id] = NodePosition(pos.x, pos.y + laneTop, pos.lane)
        }

        // Date markers: one per distinct due date, same column x as the layout
        val dates = chits.filter { hasDate(it) }.map { effectiveDate(it) }.distinct().sorted()
        val markers = dates.mapIndexed { idx, date ->
            TimelineMarker(LEFT_PAD + idx * COL_W, formatDateLabel(date))
        }

        return TimelineLayout(
            positions = absolute,
            canvasWidth = maxX + 60f,
            canvasHeight = undatedTop + undatedHeight + 40f,
            showLanes = true,
            datedLabelY = datedLabelY,
            datedTop = datedTop,
            datedHeight = datedHeight,
            dividerY = dividerY,
            undatedLabelY = undatedLabelY,
            undatedTop = undatedTop,
            undatedHeight = undatedHeight,
            markers = markers
        )
    }

    private fun buildDependencyCanvas(rel: Map<String, NodePosition>): TimelineLayout {
        var maxX = 0f
        var maxBottom = 0f
        for (pos in rel.values) {
            maxX = maxOf(maxX, pos.x + NODE_W + 60f)
            maxBottom = maxOf(maxBottom, pos.y + NODE_H + 20f)
        }
        val datedHeight = maxOf(80f, maxBottom + 10f)
        return TimelineLayout(
            positions = rel,
            canvasWidth = maxX + 60f,
            canvasHeight = datedHeight + 40f,
            showLanes = false,
            datedLabelY = 0f,
            datedTop = 0f,
            datedHeight = datedHeight,
            dividerY = 0f,
            undatedLabelY = 0f,
            undatedTop = 0f,
            undatedHeight = 0f,
            markers = emptyList()
        )
    }

    // ── Date layout (web: _tlLayoutByDate) ───────────────────────────────────

    /** Positions relative to their lane's top-left. */
    private fun layoutByDate(chits: List<ChitEntity>): Map<String, NodePosition> {
        val positions = LinkedHashMap<String, NodePosition>()
        val graph = buildGraphForLayout(chits)

        val datedChits = chits.filter { hasDate(it) }
        val undatedChits = chits.filter { !hasDate(it) }

        // DATED: one column per date, alphabetical within the column
        val dateGroups = datedChits.groupBy { effectiveDate(it) }
        val sortedDates = dateGroups.keys.sorted()
        val datedColMap = HashMap<String, Int>()
        sortedDates.forEachIndexed { colIdx, date ->
            val x = LEFT_PAD + colIdx * COL_W
            val inColumn = dateGroups[date]!!.sortedBy { titleKey(it) }
            inColumn.forEachIndexed { j, chit ->
                positions[chit.id] = NodePosition(x, TOP_PAD + j * (NODE_H + V_GAP), "dated")
                datedColMap[chit.id] = colIdx
            }
        }

        // UNDATED
        val undatedIdSet = undatedChits.map { it.id }.toSet()
        val connected = ArrayList<ChitEntity>()
        val unaffiliated = ArrayList<ChitEntity>()
        for (chit in undatedChits) {
            val hasEdge = (graph.forward[chit.id]?.isNotEmpty() == true) ||
                (graph.reverse[chit.id]?.isNotEmpty() == true)
            if (hasEdge) connected.add(chit) else unaffiliated.add(chit)
        }

        val depths = computeUndatedDepths(connected, undatedIdSet, graph, datedColMap)
        val allRows = buildRows(connected, undatedIdSet, graph)
        val sortedRows = allRows.sortedWith(Comparator { a, b ->
            val aDirect = rowHasDirectDatedEdge(a.row, undatedIdSet, positions, graph)
            val bDirect = rowHasDirectDatedEdge(b.row, undatedIdSet, positions, graph)
            when {
                aDirect && !bDirect -> -1
                !aDirect && bDirect -> 1
                a.componentIdx != b.componentIdx -> a.componentIdx - b.componentIdx
                else -> b.row.size - a.row.size
            }
        })

        // Single-item rows hanging off the dated section share packed rows
        val directDated = ArrayList<ChitEntity>()
        val otherRows = ArrayList<Row>()
        for (r in sortedRows) {
            if (r.row.size == 1) {
                val c = r.row[0]
                val fwd = graph.forward[c.id] ?: emptyList()
                val rev = graph.reverse[c.id] ?: emptyList()
                val hasDatedEdge = fwd.any { it !in undatedIdSet && it in positions } ||
                    rev.any { it !in undatedIdSet && it in positions }
                val hasUndatedDep = fwd.any { it in undatedIdSet }
                val hasUndatedPrereq = rev.any { it in undatedIdSet }
                if (hasDatedEdge && !hasUndatedDep && !hasUndatedPrereq) {
                    directDated.add(c)
                    continue
                }
            }
            otherRows.add(r)
        }

        var currentRow = 0
        if (directDated.isNotEmpty()) {
            val byDepth = directDated.sortedBy { depths[it.id] ?: 0 }
            val ddRows = ArrayList<MutableList<ChitEntity>>().apply { add(mutableListOf()) }
            val ddDepths = ArrayList<MutableSet<Int>>().apply { add(mutableSetOf()) }
            for (chit in byDepth) {
                val depth = depths[chit.id] ?: 0
                var placed = false
                for (r in ddRows.indices) {
                    if (depth !in ddDepths[r]) {
                        ddRows[r].add(chit)
                        ddDepths[r].add(depth)
                        placed = true
                        break
                    }
                }
                if (!placed) {
                    ddRows.add(mutableListOf(chit))
                    ddDepths.add(mutableSetOf(depth))
                }
            }
            for (r in ddRows.indices) {
                val y = TOP_PAD + currentRow * (NODE_H + V_GAP)
                for (chit in ddRows[r]) {
                    val x = LEFT_PAD + (depths[chit.id] ?: 0) * COL_W
                    positions[chit.id] = NodePosition(x, y, "undated")
                }
                currentRow++
            }
        }
        for (r in otherRows) {
            val y = TOP_PAD + currentRow * (NODE_H + V_GAP)
            for (chit in r.row) {
                val x = LEFT_PAD + (depths[chit.id] ?: 0) * COL_W
                positions[chit.id] = NodePosition(x, y, "undated")
            }
            currentRow++
        }

        // Unaffiliated: alphabetical, 2-row grid below connected section with a 1-row gap
        if (unaffiliated.isNotEmpty()) {
            val sorted = unaffiliated.sortedBy { titleKey(it) }
            val startRow = currentRow + 1
            val cols = (sorted.size + 1) / 2
            sorted.forEachIndexed { i, chit ->
                val col = i % cols
                val rowOffset = i / cols
                val x = LEFT_PAD + col * COL_W
                val y = TOP_PAD + (startRow + rowOffset) * (NODE_H + V_GAP)
                positions[chit.id] = NodePosition(x, y, "undated")
            }
        }
        return positions
    }

    private class Row(val row: List<ChitEntity>, val componentIdx: Int)

    private fun buildGraphForLayout(chits: List<ChitEntity>) = TimelineAlgorithms.buildGraph(chits)

    private fun rowHasDirectDatedEdge(
        row: List<ChitEntity>,
        undatedIdSet: Set<String>,
        positions: Map<String, NodePosition>,
        graph: DependencyGraph
    ): Boolean = row.any { c ->
        (graph.forward[c.id] ?: emptyList()).any { it !in undatedIdSet && it in positions } ||
            (graph.reverse[c.id] ?: emptyList()).any { it !in undatedIdSet && it in positions }
    }

    /** Column (depth) of each connected undated chit — web: undatedDepths block. */
    private fun computeUndatedDepths(
        connected: List<ChitEntity>,
        undatedIdSet: Set<String>,
        graph: DependencyGraph,
        datedColMap: Map<String, Int>
    ): Map<String, Int> {
        val depths = HashMap<String, Int>()
        if (connected.isEmpty()) return depths

        val roots = connected.filter { c ->
            (graph.reverse[c.id] ?: emptyList()).none { it in undatedIdSet }
        }
        for (root in roots) {
            var startDepth = 0
            for (f in graph.forward[root.id] ?: emptyList()) {
                val col = datedColMap[f] ?: continue
                if (col - 1 > startDepth) startDepth = col - 1
            }
            for (r in graph.reverse[root.id] ?: emptyList()) {
                val col = datedColMap[r] ?: continue
                if (col + 1 > startDepth) startDepth = col + 1
            }
            depths[root.id] = startDepth
        }

        val queue = ArrayDeque<String>()
        roots.forEach { queue.add(it.id) }
        var guard = 0
        val guardLimit = connected.size * connected.size + 100
        while (queue.isNotEmpty() && guard++ < guardLimit) {
            val cur = queue.removeFirst()
            val curDepth = depths[cur] ?: 0
            for (dep in graph.forward[cur] ?: emptyList()) {
                if (dep !in undatedIdSet) continue
                val newDepth = curDepth + 1
                val existing = depths[dep]
                if (existing == null || newDepth > existing) {
                    depths[dep] = newDepth
                    queue.add(dep)
                }
            }
        }
        for (c in connected) if (c.id !in depths) depths[c.id] = 0

        // Enforce left-to-right order against undated prerequisites
        var changed = true
        var pass = 0
        while (changed && pass < connected.size) {
            changed = false
            pass++
            for (c in connected) {
                val myDepth = depths[c.id] ?: 0
                for (r in graph.reverse[c.id] ?: emptyList()) {
                    if (r !in undatedIdSet) continue
                    val prereqDepth = depths[r] ?: continue
                    if (myDepth <= prereqDepth) {
                        depths[c.id] = prereqDepth + 1
                        changed = true
                    }
                }
            }
        }
        return depths
    }

    /** Connected components + chain tracing — web: components / allRows blocks. */
    private fun buildRows(
        connected: List<ChitEntity>,
        undatedIdSet: Set<String>,
        graph: DependencyGraph
    ): List<Row> {
        val chitMap = connected.associateBy { it.id }
        val components = ArrayList<List<String>>()
        val visited = HashSet<String>()
        for (start in connected) {
            if (start.id in visited) continue
            val comp = ArrayList<String>()
            val queue = ArrayDeque<String>()
            queue.add(start.id)
            visited.add(start.id)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                comp.add(cur)
                val edges = (graph.forward[cur] ?: emptyList()) + (graph.reverse[cur] ?: emptyList())
                for (e in edges) {
                    if (e in undatedIdSet && visited.add(e)) queue.add(e)
                }
            }
            components.add(comp)
        }

        val rows = ArrayList<Row>()
        components.forEachIndexed { ci, comp ->
            val compIds = comp.toSet()
            val placed = HashSet<String>()
            val compRoots = comp.filter { id ->
                (graph.reverse[id] ?: emptyList()).none { it in compIds }
            }.sortedByDescending { id ->
                (graph.forward[id] ?: emptyList()).count { it in undatedIdSet }
            }
            for (rootId in compRoots) {
                if (rootId in placed) continue
                val chain = ArrayList<ChitEntity>()
                chain.add(chitMap[rootId]!!)
                placed.add(rootId)
                var current = rootId
                while (true) {
                    val next = (graph.forward[current] ?: emptyList())
                        .firstOrNull { it in compIds && it !in placed } ?: break
                    chain.add(chitMap[next]!!)
                    placed.add(next)
                    current = next
                }
                rows.add(Row(chain, ci))
            }
            for (id in comp) {
                if (id !in placed) {
                    rows.add(Row(listOf(chitMap[id]!!), ci))
                    placed.add(id)
                }
            }
        }
        return rows
    }

    // ── Dependency layout (web: _tlLayoutByDependency) ───────────────────────

    private fun layoutByDependency(chits: List<ChitEntity>): Map<String, NodePosition> {
        val positions = LinkedHashMap<String, NodePosition>()
        val depths = TimelineAlgorithms.computeDepths(chits)
        val graph = TimelineAlgorithms.buildGraph(chits)

        val groups = chits.groupBy { depths[it.id] ?: 0 }
        val sortedDepths = groups.keys.sorted()

        sortedDepths.forEachIndexed { di, depth ->
            val atDepth = groups[depth]!!
            val x = DEP_PAD + depth * COL_W
            if (di == 0) {
                val sorted = atDepth.sortedWith(
                    compareBy<ChitEntity> {
                        if (graph.forward[it.id]?.isNotEmpty() == true) 0 else 1
                    }.thenBy { titleKey(it) }
                )
                sorted.forEachIndexed { j, chit ->
                    positions[chit.id] = NodePosition(x, DEP_PAD + j * (NODE_H + DEP_V_GAP), "dated")
                }
            } else {
                val desired = atDepth
                    .map { it to avgPredecessorY(it.id, graph, positions) }
                    .sortedBy { it.second }
                var lastBottom = Float.NEGATIVE_INFINITY
                for ((chit, targetY) in desired) {
                    var y = targetY - NODE_H / 2f
                    if (y < lastBottom + DEP_V_GAP) y = lastBottom + DEP_V_GAP
                    positions[chit.id] = NodePosition(x, y, "dated")
                    lastBottom = y + NODE_H
                }
            }
        }
        return positions
    }

    private fun avgPredecessorY(
        id: String,
        graph: DependencyGraph,
        positions: Map<String, NodePosition>
    ): Float {
        val preds = graph.reverse[id] ?: emptyList()
        if (preds.isEmpty()) return 0f
        var sum = 0f
        var count = 0
        for (p in preds) {
            val pos = positions[p] ?: continue
            sum += pos.y + NODE_H / 2f
            count++
        }
        return if (count > 0) sum / count else 0f
    }
}
