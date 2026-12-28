package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.FocusGreen
import com.example.ui.theme.OpticalAmber
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * Ultra-lightweight rangefinder spirit level shrunk to a tiny centered 124×40dp GPU layer
 * (eliminates ~98% of transparent full-screen GPU overdraw on Mali-G52 MP1!).
 */
@Composable
fun HorizonLevelOverlay(
    tiltFlow: StateFlow<Float>,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxSize()
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120))
        ) {
            val rawTilt by tiltFlow.collectAsStateWithLifecycle()
            val clamped = rawTilt.coerceIn(-45f, 45f)
            val smoothTilt by animateFloatAsState(
                targetValue = clamped,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 320f),
                label = "horizon_tilt_spring"
            )
            val isLevel = abs(clamped) <= 1.5f
            val isNear = abs(clamped) <= 8f
            val activeColor = when {
                isLevel -> FocusGreen.copy(alpha = 0.95f)
                isNear -> OpticalAmber.copy(alpha = 0.78f)
                else -> Color(0x66FFFFFF)
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(124.dp)
                    .height(40.dp)
            ) {
                // Static outer reference ticks (tiny 124x40 box)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val lineHalfW = 46.dp.toPx()
                    val tickW = 7.dp.toPx()
                    val tickColor = Color(0x66FFFFFF)
                    val stroke = 1.dp.toPx()
                    drawLine(
                        color = tickColor,
                        start = Offset(cx - lineHalfW - tickW, cy),
                        end = Offset(cx - lineHalfW - 2.dp.toPx(), cy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = tickColor,
                        start = Offset(cx + lineHalfW + 2.dp.toPx(), cy),
                        end = Offset(cx + lineHalfW + tickW, cy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }

                // GPU-rotated horizon hairline inside the same tiny 124x40 box
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { rotationZ = smoothTilt }
                ) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    val lineHalfW = 46.dp.toPx()
                    val gapHalfW = 14.dp.toPx()
                    val stroke = if (isLevel) 1.8.dp.toPx() else 1.1.dp.toPx()
                    drawLine(
                        color = activeColor,
                        start = Offset(cx - lineHalfW, cy),
                        end = Offset(cx - gapHalfW, cy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = activeColor,
                        start = Offset(cx + gapHalfW, cy),
                        end = Offset(cx + lineHalfW, cy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    if (isLevel) {
                        drawLine(
                            color = activeColor,
                            start = Offset(cx - gapHalfW, cy),
                            end = Offset(cx + gapHalfW, cy),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }
    }
}
