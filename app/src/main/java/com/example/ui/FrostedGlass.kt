package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.FrostedGlassBorder
import com.example.ui.theme.FrostedGlassBorderBright
import com.example.ui.theme.FrostedGlassFill
import com.example.ui.theme.FrostedGlassFillActive
import com.example.ui.theme.FrostedGlassHighlight
import com.example.ui.theme.OpticalAmber

/**
 * Smart zero-lag frosted glass modifier tuned for Mali-G52 MP1 / Exynos 850:
 * Semi-transparent dark glass #941C1C1E + subtle 1dp translucent white border
 * + soft top inner specular highlight. Zero expensive GPU backdrop readbacks.
 */
fun Modifier.frostedGlass(
    shape: Shape = RoundedCornerShape(50),
    fillColor: Color = FrostedGlassFill,
    borderColor: Color = FrostedGlassBorder,
    borderWidth: Dp = 1.dp,
    highlightEnabled: Boolean = true
): Modifier = this
    .clip(shape)
    .background(fillColor)
    .then(
        if (highlightEnabled) {
            Modifier.drawWithContent {
                drawContent()
                val h = (size.height * 0.45f).coerceAtLeast(1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(FrostedGlassHighlight, Color.Transparent),
                        startY = 0f,
                        endY = h
                    ),
                    topLeft = Offset.Zero,
                    size = Size(size.width, h)
                )
            }
        } else {
            Modifier
        }
    )
    .border(width = borderWidth, color = borderColor, shape = shape)

fun Modifier.frostedGlassActive(
    shape: Shape = RoundedCornerShape(50),
    accentBorder: Color = OpticalAmber
): Modifier = frostedGlass(
    shape = shape,
    fillColor = FrostedGlassFillActive,
    borderColor = accentBorder,
    borderWidth = 1.25.dp,
    highlightEnabled = true
)

fun Modifier.frostedGlassElevated(
    shape: Shape = RoundedCornerShape(24.dp),
    fillColor: Color = Color(0xBD1C1C1E)
): Modifier = frostedGlass(
    shape = shape,
    fillColor = fillColor,
    borderColor = FrostedGlassBorderBright,
    borderWidth = 1.dp,
    highlightEnabled = true
)

/** Helper for custom rounded inner glass rim strokes inside Canvas widgets (e.g. dials). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlassRim(
    cornerPx: Float,
    color: Color = FrostedGlassBorder
) {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(cornerPx, cornerPx),
        style = Stroke(width = 1.dp.toPx())
    )
}
