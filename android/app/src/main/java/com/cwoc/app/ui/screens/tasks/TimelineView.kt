package com.cwoc.app.ui.screens.tasks

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cwoc.app.data.local.entity.ChitEntity

// ─── Constants ──────────────────────────────────────────────────────────────────

/** Controls bar background color. */
private val ControlsBarBg = Color(0xFFFAF3E8)

/** Web empty-state message (main-timeline.js _tlRenderEmptyState). */
private const val EMPTY_MESSAGE =
    "Drag a task onto another to create a dependency, or add dates to see them on the timeline."

// ─── TimelineView Composable ────────────────────────────────────────────────────

/**
 * Top-level timeline composable, a port of the web's mobile timeline
 * (main-timeline.js): date lanes with date markers, routed dependency lines,
 * zoom-dependent node detail, critical path, grey-out of completed tasks.
 *
 * Layout comes from [TimelineLayoutEngine] (same algorithm as the web), rendering
 * from [TimelineCanvas] and [TimelineNode].
 *
 * @param tasks Task chits from the Tasks tab (filtered/sorted); the same visibility
 *              rules as the web are applied here (status required, finished tasks
 *              shown only when part of a dependency).
 * @param onOpenEditor Navigate to the chit editor for a chit ID
 * @param viewModel The TasksViewModel managing timeline state
 */
@Composable
fun TimelineView(
    tasks: List<ChitEntity>,
    onOpenEditor: (String) -> Unit,
    viewModel: TasksViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    // ── Collect ViewModel state ──────────────────────────────────────────
    val zoom by viewModel.timelineZoom.collectAsState()
    val offset by viewModel.timelineOffset.collectAsState()
    val orderMode by viewModel.timelineOrderMode.collectAsState()
    val highlightedNodes by viewModel.highlightedNodes.collectAsState()
    val linkMode by viewModel.linkMode.collectAsState()
    val linkSource by viewModel.linkSource.collectAsState()
    val criticalPathActive by viewModel.criticalPathActive.collectAsState()
    val greyOutCompleted by viewModel.greyOutCompleted.collectAsState()
    val dragLinkState by viewModel.dragLinkState.collectAsState()

    // ── Visible tasks, graph, layout (same pipeline as the web) ──────────
    val visibleTasks = remember(tasks) { TimelineAlgorithms.visibleTimelineTasks(tasks) }
    val graph = remember(visibleTasks) { TimelineAlgorithms.buildGraph(visibleTasks) }
    val layout = remember(visibleTasks, orderMode) {
        TimelineLayoutEngine.layout(visibleTasks, orderMode)
    }
    val zoomLevel = TimelineZoomLevel.forZoom(zoom)
    val nodeRects = remember(layout, zoomLevel) {
        layout.positions.mapValues { (_, p) ->
            Rect(p.x, p.y, p.x + zoomLevel.width, p.y + zoomLevel.height)
        }
    }
    val criticalPathNodes = remember(visibleTasks, criticalPathActive) {
        if (criticalPathActive) TimelineAlgorithms.criticalPath(visibleTasks) else emptySet()
    }
    val completedIds = remember(visibleTasks) {
        visibleTasks.filter { isTimelineComplete(it.status) }.map { it.id }.toSet()
    }

    // The tapped node (neighbors are in highlightedNodes); tapping it again clears it
    var highlightId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(highlightedNodes) {
        if (highlightedNodes.isEmpty()) highlightId = null
    }

    // ── Diagnostics: report the computed layout to the client log ────────
    var viewportPx by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    LaunchedEffect(layout, zoomLevel, viewportPx) {
        logTimelineLayout(viewModel, tasks.size, visibleTasks, orderMode, layout, zoom, offset, density.density, viewportPx)
    }
    LaunchedEffect(zoom, offset) {
        kotlinx.coroutines.delay(600) // debounce gesture spam: log only once movement settles
        viewModel.reportTimelineLog(
            "[Timeline] view settled zoom=${"%.2f".format(zoom)} level=$zoomLevel " +
                "offsetPx=(${offset.x.toInt()},${offset.y.toInt()}) viewportPx=${viewportPx.width}x${viewportPx.height}"
        )
    }

    // ── Context menu state ───────────────────────────────────────────────
    var contextMenuChit by remember { mutableStateOf<ChitEntity?>(null) }
    var contextMenuExpanded by remember { mutableStateOf(false) }

    // ── Link Mode toast effect ───────────────────────────────────────────
    LinkModeToastEffect(linkMode = linkMode, linkSource = linkSource)

    // ── Layout ───────────────────────────────────────────────────────────
    Column(modifier = modifier.fillMaxSize()) {
        TimelineControlsBar(
            viewModel = viewModel,
            modifier = Modifier
                .fillMaxWidth()
                .background(ControlsBarBg)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onSizeChanged { viewportPx = it }
        ) {
            if (visibleTasks.isEmpty()) {
                Text(
                    text = EMPTY_MESSAGE,
                    color = Color(0xFF4A2C2A),
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp)
                )
            } else {
                TimelineCanvas(
                    zoom = zoom,
                    offset = offset,
                    layout = layout,
                    nodeRects = nodeRects,
                    graph = graph,
                    highlightedNodeId = highlightId,
                    criticalPathActive = criticalPathActive,
                    criticalPathNodes = criticalPathNodes,
                    completedNodeIds = completedIds,
                    dragLinkState = dragLinkState,
                    onZoomChange = { viewModel.timelineZoom.value = it },
                    onOffsetChange = { viewModel.timelineOffset.value = it },
                    onTapEmptySpace = {
                        highlightId = null
                        viewModel.clearHighlight()
                    }
                ) {
                    for (task in visibleTasks) {
                        val position = layout.positions[task.id] ?: continue
                        val isHighlighted = task.id in highlightedNodes
                        val isCritical = criticalPathActive && task.id in criticalPathNodes
                        val isComplete = isTimelineComplete(task.status)

                        // Dragging a node is for linking; disable it while Link Mode taps are used
                        val dragEnabled = !linkMode

                        // Pointer offsets inside a node arrive in px; the canvas works in dp
                        fun toCanvas(local: Offset) = Offset(
                            position.x + local.x / density.density,
                            position.y + local.y / density.density
                        )

                        Box(
                            modifier = Modifier.offset(position.x.dp, position.y.dp)
                        ) {
                            TimelineNode(
                                chit = task,
                                zoomLevel = zoomLevel,
                                isHighlighted = isHighlighted,
                                isCriticalPath = isCritical,
                                isDimmed = criticalPathActive && !isCritical,
                                isGreyedOut = greyOutCompleted && isComplete,
                                isLinkSource = linkSource == task.id,
                                dragToLinkEnabled = dragEnabled,
                                onTap = {
                                    if (linkMode) {
                                        handleLinkModeTap(
                                            tappedNodeId = task.id,
                                            viewModel = viewModel,
                                            onCycleDetected = {
                                                Toast.makeText(context, "Cannot create circular dependency", Toast.LENGTH_SHORT).show()
                                            },
                                            onLinkCreated = {
                                                Toast.makeText(context, "Dependency created", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    } else if (highlightId == task.id) {
                                        highlightId = null
                                        viewModel.clearHighlight()
                                    } else {
                                        highlightId = task.id
                                        viewModel.highlightNode(task.id)
                                    }
                                },
                                onDoubleTap = { onOpenEditor(task.id) },
                                onLongPress = {
                                    contextMenuChit = task
                                    contextMenuExpanded = true
                                },
                                onDragLinkStart = { viewModel.startDragLink(task.id, toCanvas(it)) },
                                onDragLinkMove = { viewModel.updateDragLinkPosition(toCanvas(it)) },
                                onDragLinkEnd = { endOffset ->
                                    val targetNodeId = hitTestNode(
                                        touchPosition = toCanvas(endOffset),
                                        nodeRects = nodeRects,
                                        excludeNodeId = task.id
                                    )
                                    if (targetNodeId != null) {
                                        viewModel.completeDragLink(targetNodeId) { result ->
                                            val message = when (result) {
                                                TasksViewModel.AddDependencyResult.SUCCESS -> "Dependency created"
                                                TasksViewModel.AddDependencyResult.CYCLE_DETECTED -> "Cannot create circular dependency"
                                                TasksViewModel.AddDependencyResult.ALREADY_EXISTS -> "Dependency already exists"
                                                TasksViewModel.AddDependencyResult.NOT_FOUND -> "Task not found"
                                            }
                                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        viewModel.cancelDragLink()
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Zoom controls at bottom-left (bottom-right is covered by the New FAB)
            TimelineZoomControls(
                viewModel = viewModel,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
            )

            // Context menu (shown on long-press of a node)
            if (contextMenuExpanded && contextMenuChit != null) {
                TimelineContextMenu(
                    expanded = contextMenuExpanded,
                    onDismiss = {
                        contextMenuExpanded = false
                        contextMenuChit = null
                    },
                    chit = contextMenuChit!!,
                    allTasks = visibleTasks,
                    onAddDependency = {
                        // Enter Link Mode with this node as source
                        viewModel.linkMode.value = true
                        viewModel.linkSource.value = contextMenuChit!!.id
                    },
                    onRemoveDependency = { prereqId, dependentId ->
                        viewModel.removeDependency(prereqId, dependentId)
                    },
                    onOpenInEditor = {
                        onOpenEditor(contextMenuChit!!.id)
                    }
                )
            }
        }
    }
}

// ─── Diagnostics ────────────────────────────────────────────────────────────────

/**
 * Writes the full computed timeline layout to the client log (/api/client-log):
 * counts, mode, canvas geometry, lanes, markers, and every node's position.
 * Split into chunks so a large task list doesn't produce one giant entry.
 */
private fun logTimelineLayout(
    viewModel: TasksViewModel,
    inputCount: Int,
    visible: List<ChitEntity>,
    mode: TimelineOrderMode,
    layout: TimelineLayout,
    zoom: Float,
    offset: Offset,
    density: Float,
    viewportPx: androidx.compose.ui.unit.IntSize
) {
    val dated = visible.count { !it.dueDatetime.isNullOrEmpty() }
    viewModel.reportTimelineLog(
        "[Timeline] render input=$inputCount visible=${visible.size} dated=$dated undated=${visible.size - dated} " +
            "mode=$mode zoom=${"%.2f".format(zoom)} offsetPx=(${offset.x.toInt()},${offset.y.toInt()}) " +
            "density=$density viewportPx=${viewportPx.width}x${viewportPx.height} " +
            "canvasDp=${layout.canvasWidth.toInt()}x${layout.canvasHeight.toInt()} positioned=${layout.positions.size} " +
            "showLanes=${layout.showLanes} datedTop=${layout.datedTop} datedH=${layout.datedHeight} " +
            "dividerY=${layout.dividerY} undatedTop=${layout.undatedTop} undatedH=${layout.undatedHeight} " +
            "markers=${layout.markers.joinToString { "${it.label}@${it.x.toInt()}" }}"
    )
    val distinctSpots = layout.positions.values.map { it.x.toInt() to it.y.toInt() }.toSet().size
    viewModel.reportTimelineLog("[Timeline] distinct node positions=$distinctSpots of ${layout.positions.size}")
    visible.chunked(15).forEachIndexed { chunkIdx, chunk ->
        val lines = chunk.joinToString(" | ") { c ->
            val p = layout.positions[c.id]
            "${c.id.take(8)} '${(c.title ?: "").take(24)}' st=${c.status} due=${c.dueDatetime?.take(10)} " +
                "prereqs=${c.prerequisites?.size ?: 0} " +
                (if (p == null) "NO-POSITION" else "lane=${p.lane} x=${p.x.toInt()} y=${p.y.toInt()}")
        }
        viewModel.reportTimelineLog("[Timeline] nodes[$chunkIdx]: $lines")
    }
}
