package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.example.ui.theme.FocusGreen
import com.example.ui.theme.OpticalAmber
import kotlin.math.abs

/**
 * Ultra-lightweight rangefinder spirit level drawn on a single GPU Canvas line.
 * Snaps crisp green when level within ±1.5°, amber while tilted near horizon.
 */
@Composable
fun HorizonLevelOverlay(
    tiltDegrees: Float,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    val clampedTilt = tiltDegrees.coerceIn(-45f, 45f)
    val isLevel = abs(clampedTilt) <= 1.5f

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val lineHalfW = 46.dp.toPx()
        val gapHalfW = 14.dp.toPx()
        val tickW = 7.dp.toPx()
        val stroke = if (isLevel) 1.6.dp.toPx() else 1.dp.toPx()
        val color = when {
            isLevel -> FocusGreen.copy(alpha = 0.9f)
            abs(clampedTilt) <= 8f -> OpticalAmber.copy(alpha = 0.65f)
            else -> Color(0x52FFFFFF)
        }

        // Fixed reference end ticks
        drawLine(
            color = Color(0x59FFFFFF),
            start = Offset(cx - lineHalfW - tickW, cy),
            end = Offset(cx - lineHalfW - 2.dp.toPx(), cy),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color(0x59FFFFFF),
            start = Offset(cx + lineHalfW + 2.dp.toPx(), cy),
            end = Offset(cx + lineHalfW + tickW, cy),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Tilting hairline horizon bars
        rotate(degrees = clampedTilt, pivot = Offset(cx, cy)) {
            drawLine(
                color = color,
                start = Offset(cx - lineHalfW, cy),
                end = Offset(cx - gapHalfW, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(cx + gapHalfW, cy),
                end = Offset(cx + lineHalfW, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            if (isLevel) {
                drawLine(
                    color = color,
                    start = Offset(cx - gapHalfW, cy),
                    end = Offset(cx + gapHalfW, cy),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
