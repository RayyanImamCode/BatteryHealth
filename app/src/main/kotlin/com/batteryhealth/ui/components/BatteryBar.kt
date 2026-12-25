package com.batteryhealth.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.batteryhealth.domain.health.BatteryBand
import com.batteryhealth.domain.health.batteryBand
import com.batteryhealth.domain.health.segmentFill
import kotlin.math.abs
import kotlin.math.roundToInt

const val BATTERY_SEGMENTS = 10

fun BatteryBand.color(): Color = when (this) {
    BatteryBand.RED -> Color(0xFFFF5247)
    BatteryBand.AMBER -> Color(0xFFFFB300)
    BatteryBand.GREEN -> Color(0xFF2ECC71)
}

/** Horizontal battery with pill segments. A slow wave runs through the lit segments only while [charging]. */
@Composable
fun BatteryBar(socPercent: Double, charging: Boolean, modifier: Modifier = Modifier) {
    val soc by animateFloatAsState(socPercent.toFloat(), tween(800), label = "soc")
    val color by animateColorAsState(batteryBand(socPercent).color(), tween(800), label = "band")
    val phase: State<Float>? = if (charging) {
        rememberInfiniteTransition(label = "charging")
            .animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = LinearEasing)), label = "wave")
    } else {
        null
    }
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    val unlit = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val description = "Battery ${socPercent.roundToInt()} percent" + if (charging) ", charging" else ""

    Canvas(modifier.fillMaxWidth().height(72.dp).semantics { contentDescription = description }) {
        val stroke = 3.dp.toPx()
        val nubWidth = 8.dp.toPx()
        val body = Size(size.width - nubWidth - stroke, size.height - stroke)
        drawRoundRect(
            outline, Offset(stroke / 2, stroke / 2), body, CornerRadius(18.dp.toPx()), style = Stroke(stroke),
        )
        val nubHeight = size.height * 0.36f
        drawRoundRect(
            outline, Offset(size.width - nubWidth + 1.dp.toPx(), (size.height - nubHeight) / 2),
            Size(nubWidth - 1.dp.toPx(), nubHeight), CornerRadius(3.dp.toPx()),
        )

        val inset = stroke + 7.dp.toPx()
        val gap = 5.dp.toPx()
        val width = (body.width + stroke - 2 * inset - gap * (BATTERY_SEGMENTS - 1)) / BATTERY_SEGMENTS
        val height = size.height - 2 * inset
        val corner = CornerRadius(minOf(width, height) / 2.6f)
        val lit = soc / 100 * BATTERY_SEGMENTS
        // Runs past both ends, so the wave leaves before it starts again. Read here to redraw without recomposing.
        val crest = phase?.let { it.value * (lit + 2 * WAVE_REACH) - WAVE_REACH }
        repeat(BATTERY_SEGMENTS) { i ->
            val at = Offset(inset + i * (width + gap), inset)
            drawRoundRect(unlit, at, Size(width, height), corner)
            val fill = segmentFill(soc.toDouble(), i, BATTERY_SEGMENTS)
            if (fill == 0f) return@repeat
            val strength = if (crest == null) 1f else 0.55f + 0.45f * (1 - abs(i + 0.5f - crest) / WAVE_REACH).coerceAtLeast(0f)
            val glow = 2.5.dp.toPx()
            drawRoundRect(
                color.copy(alpha = 0.22f * strength), at - Offset(glow, glow),
                Size(width * fill + 2 * glow, height + 2 * glow), CornerRadius(corner.x + glow),
            )
            drawRoundRect(color.copy(alpha = strength), at, Size(width * fill, height), corner)
        }
    }
}

/** Distance in segments over which the wave fades. */
private const val WAVE_REACH = 3f
