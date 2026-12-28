package com.example.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.gl.HistogramData
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.sin

private val HistFill = Color(0x9E0A0A0C)
private val HistBorder = Color(0x28FFFFFF)
private val HistGrid = Color(0x18FFFFFF)
private val HistLumaStroke = Color(0xE6F5F5F7)
private val HistRedFill = Color(0x52FF5C58)
private val HistGreenFill = Color(0x4A4AD97C)
private val HistBlueFill = Color(0x5258A6FF)
private val HistRedStroke = Color(0xB8FF5C58)
private val HistGreenStroke = Color(0xB84AD97C)
private val HistBlueStroke = Color(0xB858A6FF)

/**
 * Compact, cinema-monitor-style live luminance/RGB histogram anchored at TopEnd.
 * - Reads isolated StateFlow so histogram ticks NEVER recompose CameraScreen.
 * - Smoothly rotates upright via GPU graphicsLayer for BOTH Portrait and Landscape holding
 *   while hugging the top-right corner flush with zero clipping!
 * - Integrates the subtle spec readout (e.g. "1080·30") inside its header for a cleaner top edge.
 * - Tap to toggle between clean Luminance and RGB parade overlay.
 */
@Composable
fun LiveHistogramIsolated(
    histogramFlow: StateFlow<HistogramData>,
    sensorRotationFlow: StateFlow<Float>,
    specText: String,
    modifier: Modifier = Modifier
) {
    val hist by histogramFlow.collectAsStateWithLifecycle()
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    val animatedRot = rememberSmoothIconRotation(rot)
    var showRgb by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val cardWidthDp = 104.dp
    val cardHeightDp = 50.dp
    val halfDiffPx = with(density) { (cardWidthDp - cardHeightDp).toPx() * 0.5f }

    val interaction = remember { MutableInteractionSource() }
    val desc = stringResource(R.string.cd_histogram_toggle)
    val modeColor by animateColorAsState(
        targetValue = if (showRgb) OpticalAmber else TextSecondary,
        animationSpec = tween(160),
        label = "hist_mode_color"
    )

    val lumaStrokePath = remember { Path() }
    val lumaFillPath = remember { Path() }
    val redFillPath = remember { Path() }
    val greenFillPath = remember { Path() }
    val blueFillPath = remember { Path() }
    val redStrokePath = remember { Path() }
    val greenStrokePath = remember { Path() }
    val blueStrokePath = remember { Path() }
    val lumaFillBrush = remember {
        Brush.verticalGradient(
            colors = listOf(Color(0x8AF5F5F7), Color(0x14F5F5F7))
        )
    }

    val shape = RoundedCornerShape(10.dp)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = cardWidthDp, height = cardHeightDp)
            .graphicsLayer {
                rotationZ = animatedRot
                transformOrigin = TransformOrigin.Center
                // Slide flush into the top-right corner when rotated +/-90° so nothing clips!
                val absSin = abs(sin(Math.toRadians(animatedRot.toDouble())).toFloat())
                translationX = absSin * halfDiffPx
                translationY = absSin * halfDiffPx
            }
            .pressBounce(interaction, scaleDown = 0.94f)
            .clip(shape)
            .background(HistFill, shape)
            .border(0.6.dp, HistBorder, shape)
            .testTag("live_histogram")
            .semantics { contentDescription = desc }
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { showRgb = !showRgb }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            // Micro header: mode indicator + clip pips + quiet video spec readout
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (hist.shadowClipped) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .background(OpticalAmber, CircleShape)
                        )
                    }
                    Text(
                        text = if (showRgb) "RGB" else "L",
                        color = modeColor,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.5.sp,
                        lineHeight = 9.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = specText,
                        color = TextMuted,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.3.sp,
                        lineHeight = 9.sp,
                        maxLines = 1
                    )
                    if (hist.highlightClipped) {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .background(OpticalAmber, CircleShape)
                        )
                    }
                }
            }

            // Smooth waveform / histogram canvas (zero per-frame allocations)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(29.dp)
            ) {
                val w = size.width
                val h = size.height
                if (w <= 2f || h <= 2f) return@Canvas

                // Subtle quarter-stop gridlines
                val x25 = w * 0.25f
                val x50 = w * 0.5f
                val x75 = w * 0.75f
                drawLine(HistGrid, Offset(x25, 0f), Offset(x25, h), strokeWidth = 0.75f)
                drawLine(HistGrid, Offset(x50, 0f), Offset(x50, h), strokeWidth = 0.75f)
                drawLine(HistGrid, Offset(x75, 0f), Offset(x75, h), strokeWidth = 0.75f)

                val strokePx = 1.1.dp.toPx()
                val rgbStrokePx = 0.9.dp.toPx()

                if (showRgb) {
                    buildSmoothCurve(hist.red, w, h, redStrokePath, redFillPath)
                    buildSmoothCurve(hist.green, w, h, greenStrokePath, greenFillPath)
                    buildSmoothCurve(hist.blue, w, h, blueStrokePath, blueFillPath)
                    drawPath(redFillPath, color = HistRedFill)
                    drawPath(greenFillPath, color = HistGreenFill)
                    drawPath(blueFillPath, color = HistBlueFill)
                    drawPath(
                        redStrokePath,
                        color = HistRedStroke,
                        style = Stroke(rgbStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        greenStrokePath,
                        color = HistGreenStroke,
                        style = Stroke(rgbStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        blueStrokePath,
                        color = HistBlueStroke,
                        style = Stroke(rgbStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    buildSmoothCurve(hist.luma, w, h, lumaStrokePath, lumaFillPath)
                    drawPath(
                        lumaStrokePath,
                        color = Color(0x99FFFFFF),
                        style = Stroke(0.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    buildSmoothCurve(hist.luma, w, h, lumaStrokePath, lumaFillPath)
                    drawPath(lumaFillPath, brush = lumaFillBrush)
                    drawPath(
                        lumaStrokePath,
                        color = HistLumaStroke,
                        style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }
    }
}

private fun buildSmoothCurve(
    bins: FloatArray,
    width: Float,
    height: Float,
    outStroke: Path,
    outFill: Path
) {
    outStroke.rewind()
    outFill.rewind()
    val n = bins.size
    if (n < 2) return

    val stepX = width / (n - 1).toFloat()
    val maxPlotH = height - 1.5f
    var prevX = 0f
    var prevY = height - (bins[0].coerceIn(0f, 1f) * maxPlotH)

    outStroke.moveTo(prevX, prevY)
    outFill.moveTo(0f, height)
    outFill.lineTo(prevX, prevY)

    for (i in 1 until n) {
        val curX = i * stepX
        val curY = height - (bins[i].coerceIn(0f, 1f) * maxPlotH)
        val midX = (prevX + curX) * 0.5f
        val midY = (prevY + curY) * 0.5f
        outStroke.quadraticTo(prevX, prevY, midX, midY)
        outFill.quadraticTo(prevX, prevY, midX, midY)
        prevX = curX
        prevY = curY
    }

    outStroke.lineTo(prevX, prevY)
    outFill.lineTo(prevX, prevY)
    outFill.lineTo(width, height)
    outFill.close()
}
