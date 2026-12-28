package com.example.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.OpticalAmber

/**
 * Ultra-fast hardware optical glass modifiers tuned for Mali-G52 MP1 / Exynos 850:
 * Uses direct hardware rounded-rect background + crisp hairline border with ZERO
 * drawWithContent passes, ZERO per-frame Brush allocations, and ZERO offscreen saveLayers.
 */
private val HardwareGlassFill = Color(0x820B0B0D)
private val HardwareGlassFillActive = Color(0xCC161618)
private val HardwareGlassBorder = Color(0x24FFFFFF)
private val HardwareGlassBorderActive = OpticalAmber

fun Modifier.frostedGlass(
    shape: Shape = RoundedCornerShape(50),
    fillColor: Color = HardwareGlassFill,
    borderColor: Color = HardwareGlassBorder,
    borderWidth: Dp = 0.6.dp,
    @Suppress("UNUSED_PARAMETER") highlightEnabled: Boolean = false
): Modifier = this
    .background(color = fillColor, shape = shape)
    .border(width = borderWidth, color = borderColor, shape = shape)

fun Modifier.frostedGlassActive(
    shape: Shape = RoundedCornerShape(50),
    accentBorder: Color = HardwareGlassBorderActive
): Modifier = this
    .background(color = HardwareGlassFillActive, shape = shape)
    .border(width = 1.dp, color = accentBorder, shape = shape)

fun Modifier.frostedGlassElevated(
    shape: Shape = RoundedCornerShape(22.dp),
    fillColor: Color = Color(0xDE101012)
): Modifier = this
    .clip(shape)
    .background(color = fillColor, shape = shape)
    .border(width = 0.75.dp, color = Color(0x3DFFFFFF), shape = shape)

/**
 * Tactile GPU-composited press feedback (scaleX/scaleY read inside graphicsLayer,
 * ZERO layout pass, ZERO lingering spring oscillations across 20 buttons).
 */
fun Modifier.pressBounce(
    interactionSource: InteractionSource,
    scaleDown: Float = 0.91f
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) scaleDown else 1f,
        animationSpec = tween(durationMillis = 75, easing = FastOutSlowInEasing),
        label = "press_bounce_scale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Shared helper for crisp, zero-tail rotation animations across optical controls. */
@Composable
fun rememberSmoothIconRotation(targetDegrees: Float): Float {
    val animated by animateFloatAsState(
        targetValue = targetDegrees,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "optical_icon_rot"
    )
    return animated
}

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
