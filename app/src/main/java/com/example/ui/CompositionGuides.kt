package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.CompositionGuide
import com.example.gl.LutCameraRenderer
import com.example.ui.theme.PureBlack

/**
 * Ultra-lightweight single-Canvas composition guide overlay:
 * - OFF: zero draw cost
 * - 3x3 Grid: optical hairline rule-of-thirds grid
 * - 65:24 XPan Bars: true panoramic matte letterbox mask matching real recorded video & JPEG crops
 *   in BOTH Portrait and Landscape orientations.
 */
@Composable
fun CompositionGuidesOverlay(
    guide: CompositionGuide,
    modifier: Modifier = Modifier
) {
    if (guide == CompositionGuide.OFF) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        when (guide) {
            CompositionGuide.OFF -> Unit
            CompositionGuide.GRID_3X3 -> {
                val strokePx = 0.75.dp.toPx()
                val lineColor = Color(0x6BFFFFFF)
                val x1 = w / 3f
                val x2 = w * 2f / 3f
                val y1 = h / 3f
                val y2 = h * 2f / 3f
                drawLine(lineColor, Offset(x1, 0f), Offset(x1, h), strokeWidth = strokePx)
                drawLine(lineColor, Offset(x2, 0f), Offset(x2, h), strokeWidth = strokePx)
                drawLine(lineColor, Offset(0f, y1), Offset(w, y1), strokeWidth = strokePx)
                drawLine(lineColor, Offset(0f, y2), Offset(w, y2), strokeWidth = strokePx)
            }
            CompositionGuide.XPAN_65_24 -> {
                val xpanAspect = LutCameraRenderer.XPAN_ASPECT
                val rimColor = Color(0x52FFFFFF)
                val rimPx = 0.75.dp.toPx()

                if (h > w) {
                    // Portrait: VERTICAL matte bars on LEFT and RIGHT phone edges (locked to hardware)
                    val frameW = (h / xpanAspect).coerceAtMost(w)
                    val barW = ((w - frameW) / 2f).coerceAtLeast(0f)
                    if (barW > 0f) {
                        drawRect(PureBlack, Offset.Zero, Size(barW, h))
                        drawRect(PureBlack, Offset(w - barW, 0f), Size(barW, h))
                        drawLine(rimColor, Offset(barW, 0f), Offset(barW, h), strokeWidth = rimPx)
                        drawLine(rimColor, Offset(w - barW, 0f), Offset(w - barW, h), strokeWidth = rimPx)
                    }
                } else {
                    // Landscape: the EXACT same physical bars stay on the phone's long edges (TOP & BOTTOM)
                    val frameH = (w / xpanAspect).coerceAtMost(h)
                    val barH = ((h - frameH) / 2f).coerceAtLeast(0f)
                    if (barH > 0f) {
                        drawRect(PureBlack, Offset.Zero, Size(w, barH))
                        drawRect(PureBlack, Offset(0f, h - barH), Size(w, barH))
                        drawLine(rimColor, Offset(0f, barH), Offset(w, barH), strokeWidth = rimPx)
                        drawLine(rimColor, Offset(0f, h - barH), Offset(w, h - barH), strokeWidth = rimPx)
                    }
                }
            }
        }
    }
}
