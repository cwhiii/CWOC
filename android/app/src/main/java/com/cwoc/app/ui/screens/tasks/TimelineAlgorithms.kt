package com.cwoc.app.ui.screens.tasks

import com.cwoc.app.data.local.entity.ChitEntity

/**
 * Dependency graph representation with forward and reverse adjacency maps.
 * forward: prereqId → list of dependent IDs (who depends on this node)
 * reverse: dependentId → list of prereq IDs (what this node depends on)
 */
data class DependencyGraph(
    val forward: Map<String, List<String>>,
    val reverse: Map<String, List<String>>
)

/**
 * Position of a node in the timeline canvas.
 * lane: "dated" or "undated" for layoutByDate; "dependency" for layoutByDependency
 */
data class NodePosition(
    val x: Float,
    val y: Float,
    val lane: String
)

/**
 * Represents a single dependency change for undo/redo support.
 */
data class DependencyChange(
    val type: ChangeType,
    val prereqId: String,
    val dependentId: String,
    val timestamp: Long = System.currentTimeMillis()
)

enum class ChangeType { ADD, REMOVE }

enum class TimelineOrderMode { BY_DATE, BY_DEPENDENCY }

/**
 * Pure Kotlin object containing the timeline graph algorithms (graph, depths, cycles,
 * critical path, visibility filter). Layout lives in [TimelineLayoutEngine].
 * No Android dependencies — suitable for direct unit testing.
 */
object TimelineAlgorithms {

    /**
     * Build a dependency graph from a list of chits.
     * Uses each chit's `prerequisites` field to construct forward and reverse adjacency maps.
     * Only includes edges where both source and target exist in the provided chit list.
     */
    fun buildGraph(chits: List<ChitEntity>): DependencyGraph {
        val chitIds = chits.map { it.id }.toSet()
        val forward = mutableMapOf<String, MutableList<String>>()
        val reverse = mutableMapOf<String, MutableList<String>>()

        // Initialize empty lists for all chit IDs
        for (id in chitIds) {
            forward[id] = mutableListOf()
            reverse[id] = mutableListOf()
        }

        // Build edges from prerequisites
        for (chit in chits) {
            val prereqs = chit.prerequisites ?: continue
            for (prereqId in prereqs) {
                // Only include edges where both nodes exist in the visible set
                if (prereqId in chitIds) {
                    forward.getOrPut(prereqId) { mutableListOf() }.add(chit.id)
                    reverse.getOrPut(chit.id) { mutableListOf() }.add(prereqId)
                }
            }
        }

        return DependencyGraph(
            forward = forward.mapValues { it.value.toList() },
            reverse = reverse.mapValues { it.value.toList() }
        )
    }

    /**
     * Compute the depth of each node in the dependency graph.
     * Depth = longest path from any root (no prerequisites) to this node.
     * Roots have depth 0.
     */
    fun computeDepths(chits: List<ChitEntity>): Map<String, Int> {
        val graph = buildGraph(chits)
        val depths = mutableMapOf<String, Int>()
        val chitIds = chits.map { it.id }.toSet()

        // Find roots (nodes with no prerequisites in the visible set)
        val roots = chitIds.filter { id ->
            (graph.reverse[id] ?: emptyList()).isEmpty()
        }

        // BFS/topological approach: compute longest path from roots
        // Use iterative approach to handle DAGs correctly
        // For longest path in DAG, process in topological order
        val inDegree = mutableMapOf<String, Int>()
        for (id in chitIds) {
            inDegree[id] = (graph.reverse[id] ?: emptyList()).size
        }

        val queue = ArrayDeque<String>()
        for (id in chitIds) {
            depths[id] = 0
        }

        // Start with roots
        for (root in roots) {
            queue.add(root)
            depths[root] = 0
        }

        // Process in topological order, computing longest path
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentDepth = depths[current] ?: 0

            for (dependent in (graph.forward[current] ?: emptyList())) {
                val newDepth = currentDepth + 1
                if (newDepth > (depths[dependent] ?: 0)) {
                    depths[dependent] = newDepth
                }
                inDegree[dependent] = (inDegree[dependent] ?: 1) - 1
                if (inDegree[dependent] == 0) {
                    queue.add(dependent)
                }
            }
        }

        return depths
    }

    /**
     * Check if adding an edge from fromId to toId would create a cycle.
     * Returns true if:
     * - fromId == toId (self-loop)
     * - toId can already reach fromId through existing forward edges
     *   (meaning fromId depends on toId, so making toId depend on fromId creates a cycle)
     */
    fun wouldCycle(fromId: String, toId: String, graph: DependencyGraph): Boolean {
        // Self-loop always creates a cycle
        if (fromId == toId) return true

        // Check if toId can reach fromId via forward edges
        // If toId → ... → fromId exists, then adding fromId → toId creates a cycle
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add(toId)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current == fromId) return true
            if (current in visited) continue
            visited.add(current)

            for (next in (graph.forward[current] ?: emptyList())) {
                if (next !in visited) {
                    queue.add(next)
                }
            }
        }

        return false
    }

    /**
     * Compute the critical path — port of the web's _tlCriticalPath (main-timeline-algo.js).
     * Longest root→leaf chain by edge count (Kahn order); ties keep ALL tied predecessors.
     * Returns empty when the graph has no edges.
     */
    fun criticalPath(chits: List<ChitEntity>): Set<String> {
        if (chits.isEmpty()) return emptySet()
        val graph = buildGraph(chits)
        if (graph.forward.values.all { it.isEmpty() }) return emptySet()

        val dist = HashMap<String, Int>()
        val predecessor = HashMap<String, MutableList<String>>()
        val inDegree = HashMap<String, Int>()
        val queue = ArrayDeque<String>()

        for (chit in chits) {
            val prereqCount = graph.reverse[chit.id]?.size ?: 0
            inDegree[chit.id] = prereqCount
            if (prereqCount == 0) {
                dist[chit.id] = 0
                predecessor[chit.id] = mutableListOf()
                queue.add(chit.id)
            }
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentDist = dist[current] ?: 0
            for (dep in graph.forward[current] ?: emptyList()) {
                val newDist = currentDist + 1
                val existing = dist[dep]
                if (existing == null || newDist > existing) {
                    dist[dep] = newDist
                    predecessor[dep] = mutableListOf(current)
                } else if (newDist == existing) {
                    predecessor.getOrPut(dep) { mutableListOf() }.add(current)
                }
                val deg = (inDegree[dep] ?: 1) - 1
                inDegree[dep] = deg
                if (deg == 0) queue.add(dep)
            }
        }

        val maxDist = dist.values.maxOrNull() ?: 0
        if (maxDist == 0) return emptySet()

        var endNodes = dist.filter { (id, d) ->
            d == maxDist && (graph.forward[id] ?: emptyList()).isEmpty()
        }.keys.toList()
        if (endNodes.isEmpty()) endNodes = dist.filter { it.value == maxDist }.keys.toList()

        val critical = LinkedHashSet<String>()
        val trace = ArrayDeque<String>()
        for (id in endNodes) { critical.add(id); trace.add(id) }
        while (trace.isNotEmpty()) {
            val node = trace.removeFirst()
            for (pred in predecessor[node] ?: emptyList<String>()) {
                if (critical.add(pred)) trace.add(pred)
            }
        }
        return critical
    }

    /**
     * Visibility filter — port of the web's displayTimelineView filtering:
     * only chits with a status; Complete/Rejected chits are hidden unless they
     * take part in a dependency (have prerequisites or are a prerequisite).
     */
    fun visibleTimelineTasks(chits: List<ChitEntity>): List<ChitEntity> {
        val withStatus = chits.filter { !it.status.isNullOrBlank() }
        val graph = buildGraph(withStatus)
        return withStatus.filter { chit ->
            val status = (chit.status ?: "").lowercase().replace(Regex("\\s+"), "")
            if (status != "complete" && status != "rejected") return@filter true
            (graph.forward[chit.id]?.isNotEmpty() == true) || (graph.reverse[chit.id]?.isNotEmpty() == true)
        }
    }

    /**
     * Get the immediate neighbors of a node: direct prerequisites + direct dependents.
     * Returns the set of node IDs that are one edge away from the given node.
     */
    fun connectedNodes(nodeId: String, graph: DependencyGraph): Set<String> {
        val prereqs = graph.reverse[nodeId] ?: emptyList()
        val dependents = graph.forward[nodeId] ?: emptyList()
        return (prereqs + dependents).toSet()
    }
}
