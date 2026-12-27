package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.PureBlack
import kotlin.math.roundToInt

/**
 * Optical focus-only reticle displayed at the user's tap point.
 * Shows an AF LOCK pill directly beneath; tapping it unlocks back to continuous AF.
 */
@Composable
fun FocusRingOverlay(
    focusPoint: FocusPointUi?,
    onUnlockTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (focusPoint == null) return

    val scale = remember(focusPoint.seq) { Animatable(1.38f) }
    LaunchedEffect(focusPoint.seq) {
        scale.animateTo(1.0f, animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f))
    }

    val density = LocalDensity.current
    val ringSize = 74.dp
    val ringPx = with(density) { ringSize.toPx() }
    val unlockDesc = stringResource(R.string.cd_af_unlock)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val centerX = (focusPoint.normX * maxW).coerceIn(ringPx / 2f, (maxW - ringPx / 2f).coerceAtLeast(ringPx / 2f))
        val centerY = (focusPoint.normY * maxH).coerceIn(ringPx / 2f, (maxH - ringPx / 2f).coerceAtLeast(ringPx / 2f))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (centerX - ringPx / 2f).roundToInt(),
                        y = (centerY - ringPx / 2f).roundToInt()
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .size(ringSize)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .testTag("af_focus_ring")
                    .semantics { contentDescription = unlockDesc }
                    .clickable(onClick = onUnlockTap)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val stroke = 1.6.dp.toPx()
                    val corner = 14.dp.toPx()
                    val w = size.width
                    val h = size.height
                    val c = OpticalAmber

                    // Precision corner brackets
                    drawLine(c, Offset(0f, corner), Offset(0f, 0f), stroke, StrokeCap.Square)
                    drawLine(c, Offset(0f, 0f), Offset(corner, 0f), stroke, StrokeCap.Square)

                    drawLine(c, Offset(w - corner, 0f), Offset(w, 0f), stroke, StrokeCap.Square)
                    drawLine(c, Offset(w, 0f), Offset(w, corner), stroke, StrokeCap.Square)

                    drawLine(c, Offset(0f, h - corner), Offset(0f, h), stroke, StrokeCap.Square)
                    drawLine(c, Offset(0f, h), Offset(corner, h), stroke, StrokeCap.Square)

                    drawLine(c, Offset(w - corner, h), Offset(w, h), stroke, StrokeCap.Square)
                    drawLine(c, Offset(w, h - corner), Offset(w, h), stroke, StrokeCap.Square)

                    // Tiny center dot
                    drawCircle(c, radius = 2.dp.toPx(), center = Offset(w / 2f, h / 2f))
                }
            }

            if (focusPoint.isLocked) {
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .frostedGlass(
                            shape = RoundedCornerShape(50),
                            fillColor = OpticalAmber,
                            borderColor = PureBlack.copy(alpha = 0.25f),
                            highlightEnabled = false
                        )
                        .testTag("af_lock_badge")
                        .clickable(onClick = onUnlockTap)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.af_locked_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = PureBlack
                    )
                }
            }
        }
    }
}
