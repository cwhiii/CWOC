package com.cwoc.app.ui.screens.tasks
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cwoc.app.data.local.entity.ChitEntity
import com.cwoc.app.ui.components.CwocChitCardStyle

// ─── Zoom level (web: tl-zoom-far / medium / close, mobile widths) ─────────────

/**
 * Zoom level buckets that control node size and detail, matching the web's
 * `.tl-zoom-*` classes at the mobile breakpoint (<= 768px):
 * far (<= 60%): 140x52, title only; medium (<= 150%): 170x56, title + status;
 * close (> 150%): 200x72, title + status.
 */
enum class TimelineZoomLevel(val width: Float, val height: Float, val showStatus: Boolean) {
    FAR(140f, 52f, false),
    MEDIUM(170f, 56f, true),
    CLOSE(200f, 72f, true);

    companion object {
        fun forZoom(zoom: Float): TimelineZoomLevel {
            val pct = zoom * 100f
            return when {
                pct <= 60f -> FAR
                pct <= 150f -> MEDIUM
                else -> CLOSE
            }
        }
    }
}

// ─── Constants ──────────────────────────────────────────────────────────────────

private val NODE_CORNER_RADIUS = 6.dp
private val NODE_BORDER_WIDTH = 2.dp
private val OUTLINE_BORDER_WIDTH = 3.dp

/** Default node background (web: #fffaf0). */
private val NodeDefaultBg = Color(0xFFFFFAF0)

/** Node text color (web: #1a1208). */
private val NodeTextColor = Color(0xFF1A1208)

/** Gold used for critical path and link source (web: #d4af37). */
private val GoldColor = Color(0xFFD4AF37)

/** Web status border colors: todo brown, in progress green, blocked red, complete grey. */
private fun statusBorderColor(status: String?): Color {
    return when ((status ?: "").lowercase().replace(" ", "")) {
        "inprogress" -> Color(0xFF2E7D32)
        "blocked" -> Color(0xFFC0392B)
        "complete", "rejected" -> Color(0xFF999999)
        else -> Color(0xFF8B4513)
    }
}

/** True for statuses the web treats as finished (complete / rejected). */
fun isTimelineComplete(status: String?): Boolean {
    val s = (status ?: "").lowercase().replace(" ", "")
    return s == "complete" || s == "rejected"
}

/** Web: filter grayscale(85%). Blends a color toward its luminance gray. */
private fun greyscale85(color: Color): Color {
    val lum = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    val gray = Color(lum, lum, lum, color.alpha)
    return androidx.compose.ui.graphics.lerp(color, gray, 0.85f)
}

// ─── TimelineNode Composable ────────────────────────────────────────────────────

/**
 * A single task node, styled like the web's `.timeline-node`:
 * ivory (or chit color) card, 2dp status-colored border, bold title, and a
 * "Status · Severity · Priority" line at medium/close zoom.
 *
 * States: highlighted (shadow), critical path (gold border + glow), link source
 * (gold outline), greyed-out completed (85% grayscale + 50% opacity),
 * dimmed (non-critical while critical path active, 40% opacity).
 *
 * Gestures: tap, double-tap (open editor), long-press (context menu),
 * long-press + drag (drag-to-link).
 */
@Composable
fun TimelineNode(
    chit: ChitEntity,
    zoomLevel: TimelineZoomLevel,
    isHighlighted: Boolean,
    isCriticalPath: Boolean,
    isDimmed: Boolean,
    isGreyedOut: Boolean,
    isLinkSource: Boolean,
    dragToLinkEnabled: Boolean = true,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragLinkStart: ((Offset) -> Unit)? = null,
    onDragLinkMove: ((Offset) -> Unit)? = null,
    onDragLinkEnd: ((Offset) -> Unit)? = null
) {
    val hasCustomColor = !chit.color.isNullOrBlank() && chit.color != "transparent" &&
        chit.color != "null" && chit.color != "undefined" && chit.color!!.trim() != "#"
    val baseBg = remember(chit.color) {
        if (hasCustomColor) CwocChitCardStyle.resolveChitBgColor(chit.color) else NodeDefaultBg
    }
    val bgColor = if (isGreyedOut) greyscale85(baseBg) else baseBg
    val baseBorder = statusBorderColor(chit.status)

    val borderColor = when {
        isLinkSource -> GoldColor
        isCriticalPath -> GoldColor
        isGreyedOut -> greyscale85(baseBorder)
        else -> baseBorder
    }
    val borderWidth = if (isLinkSource) OUTLINE_BORDER_WIDTH else NODE_BORDER_WIDTH
    val elevation = when {
        isLinkSource || isCriticalPath -> 8.dp
        isHighlighted -> 6.dp
        else -> 0.dp
    }
    val nodeAlpha = when {
        isHighlighted -> 1f
        isGreyedOut -> 0.5f
        isDimmed -> 0.4f
        else -> 1f
    }

    val shape = RoundedCornerShape(NODE_CORNER_RADIUS)
    val isDragging = remember { booleanArrayOf(false) }

    val statusText = remember(chit.status, chit.severity, chit.priority) {
        listOfNotNull(chit.status, chit.severity, chit.priority)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }

    Column(
        modifier = Modifier
            .size(zoomLevel.width.dp, zoomLevel.height.dp)
            .graphicsLayer { alpha = nodeAlpha }
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = if (isCriticalPath || isLinkSource) GoldColor else Color.Black,
                spotColor = if (isCriticalPath || isLinkSource) GoldColor else Color.Black
            )
            .clip(shape)
            .background(bgColor)
            .border(borderWidth, borderColor, shape)
            .then(
                if (dragToLinkEnabled && onDragLinkStart != null && onDragLinkMove != null && onDragLinkEnd != null) {
                    Modifier.dragToLinkGesture(
                        nodeId = chit.id,
                        enabled = true,
                        onDragStart = { position ->
                            isDragging[0] = true
                            onDragLinkStart(position)
                        },
                        onDrag = { position -> onDragLinkMove(position) },
                        onDragEnd = { position ->
                            isDragging[0] = false
                            onDragLinkEnd(position)
                        }
                    )
                } else {
                    Modifier
                }
            )
            .pointerInput(chit.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { if (!isDragging[0]) onLongPress() }
                )
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = chit.title?.takeIf { it.isNotBlank() } ?: "(Untitled)",
            color = NodeTextColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (zoomLevel.showStatus && statusText.isNotEmpty()) {
            Text(
                text = statusText,
                color = if (isTimelineComplete(chit.status)) Color(0xFF888888) else NodeTextColor.copy(alpha = 0.8f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}
