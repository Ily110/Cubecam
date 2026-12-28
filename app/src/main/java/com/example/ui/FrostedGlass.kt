package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.OpticalAmber

/**
 * Ultra-fast hardware optical glass modifiers tuned for Mali-G52 MP1 / Exynos 850:
 * Uses direct hardware rounded-rect background + crisp hairline border with ZERO
 * drawWithContent passes, ZERO per-frame Brush allocations, and ZERO offscreen saveLayers.
 */
private val HardwareGlassFill = Color(0x9E0E0E10)
private val HardwareGlassFillActive = Color(0xCC18181B)
private val HardwareGlassBorder = Color(0x33FFFFFF)
private val HardwareGlassBorderActive = OpticalAmber

fun Modifier.frostedGlass(
    shape: Shape = RoundedCornerShape(50),
    fillColor: Color = HardwareGlassFill,
    borderColor: Color = HardwareGlassBorder,
    borderWidth: Dp = 0.75.dp,
    @Suppress("UNUSED_PARAMETER") highlightEnabled: Boolean = false
): Modifier = this
    .background(color = fillColor, shape = shape)
    .border(width = borderWidth, color = borderColor, shape = shape)

fun Modifier.frostedGlassActive(
    shape: Shape = RoundedCornerShape(50),
    accentBorder: Color = HardwareGlassBorderActive
): Modifier = this
    .background(color = HardwareGlassFillActive, shape = shape)
    .border(width = 1.25.dp, color = accentBorder, shape = shape)

fun Modifier.frostedGlassElevated(
    shape: Shape = RoundedCornerShape(22.dp),
    fillColor: Color = Color(0xDE101012)
): Modifier = this
    .clip(shape)
    .background(color = fillColor, shape = shape)
    .border(width = 0.75.dp, color = Color(0x3DFFFFFF), shape = shape)

/** Helper for custom rounded inner rim strokes inside Canvas widgets. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassRim(
    cornerPx: Float,
    color: Color = HardwareGlassBorder
) {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(cornerPx, cornerPx),
        style = Stroke(width = 0.75.dp.toPx())
    )
}
