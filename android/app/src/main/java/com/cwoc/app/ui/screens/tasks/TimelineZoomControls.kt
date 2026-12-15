package com.cwoc.app.ui.screens.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// ─── Constants ──────────────────────────────────────────────────────────────────

// Web: .tl-zoom-btn — parchment background, 2px brown border; step 0.1 (_TL_ZOOM_STEP)
private val ButtonBorder = Color(0xFF8B4513)
private val ButtonBg = Color(0xF2FDF5E6)
private val ButtonText = Color(0xFF4A2C2A)
private const val ZOOM_STEP = 0.1f
private val BUTTON_SIZE = 40.dp

// ─── TimelineZoomControls Composable ────────────────────────────────────────────

/**
 * Zoom buttons (+, −, ⊙) styled like the web's `.tl-zoom-controls`.
 * Zoom in/out step by 10% within 25%–300%; recenter resets zoom to 100% and pan to the origin.
 */
@Composable
fun TimelineZoomControls(
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ZoomButton("+", onZoomIn)
        ZoomButton("−", onZoomOut)
        ZoomButton("⊙", onRecenter)
    }
}

@Composable
private fun ZoomButton(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(BUTTON_SIZE),
        shape = RoundedCornerShape(6.dp),
        color = ButtonBg,
        border = BorderStroke(2.dp, ButtonBorder),
        shadowElevation = 2.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = ButtonText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** Rounds to 2 decimals like the web's _tlSetZoom and clamps to the allowed range. */
private fun clampZoom(zoom: Float): Float =
    ((zoom * 100f).roundToInt() / 100f).coerceIn(TIMELINE_MIN_ZOOM, TIMELINE_MAX_ZOOM)

/**
 * Convenience wrapper that connects the buttons directly to a TasksViewModel.
 */
@Composable
fun TimelineZoomControls(
    viewModel: TasksViewModel,
    modifier: Modifier = Modifier
) {
    TimelineZoomControls(
        onZoomIn = { viewModel.timelineZoom.value = clampZoom(viewModel.timelineZoom.value + ZOOM_STEP) },
        onZoomOut = { viewModel.timelineZoom.value = clampZoom(viewModel.timelineZoom.value - ZOOM_STEP) },
        onRecenter = {
            viewModel.timelineZoom.value = 1.0f
            viewModel.timelineOffset.value = Offset.Zero
        },
        modifier = modifier
    )
}
