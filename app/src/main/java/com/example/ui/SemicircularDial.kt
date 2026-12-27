package com.example.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.WhiteBalancePreset
import com.example.ui.theme.FrostedGlassBorder
import com.example.ui.theme.FrostedGlassFill
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Floating Apple-style frosted semicircular tick-mark arc dial.
 * - Portrait: opens upward toward the viewfinder (sweeping 200°..340°).
 * - Landscape: opens leftward toward the viewfinder (sweeping 110°..250°).
 * Rendered as a pure overlay so sibling buttons NEVER shift during touch interaction.
 */
@Composable
fun SemicircularArcDial(
    dialType: ManualDialType,
    normalizedValue: Float, // 0f..1f
    readoutText: String,
    titleText: String,
    isLandscape: Boolean,
    modifier: Modifier = Modifier
) {
    val smoothNorm by animateFloatAsState(
        targetValue = normalizedValue.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 900f),
        label = "dial_smooth_norm"
    )
    val widthDp = if (isLandscape) 142.dp else 272.dp
    val heightDp = if (isLandscape) 272.dp else 142.dp

    Box(
        modifier = modifier
            .requiredSize(width = widthDp, height = heightDp)
            .testTag("semicircular_dial_${dialType.name.lowercase(Locale.US)}")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = if (isLandscape) w - 10.dp.toPx() else w / 2f
            val cy = if (isLandscape) h / 2f else h - 10.dp.toPx()
            val radius = (if (isLandscape) h else w) * 0.43f

            val startDeg = if (isLandscape) 112f else 202f
            val sweepDeg = 136f

            // Sleek frosted semicircular glass band
            val bandThickness = 54.dp.toPx()
            val bandRadius = radius - bandThickness * 0.38f
            drawArc(
                color = FrostedGlassFill,
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - bandRadius, cy - bandRadius),
                size = Size(bandRadius * 2f, bandRadius * 2f),
                style = Stroke(width = bandThickness, cap = StrokeCap.Round)
            )
            // Outer hairline rim
            drawArc(
                color = FrostedGlassBorder,
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - (radius + 6.dp.toPx()), cy - (radius + 6.dp.toPx())),
                size = Size((radius + 6.dp.toPx()) * 2f, (radius + 6.dp.toPx()) * 2f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )

            // Crisp optical tick marks sliding smoothly beneath the fixed amber center needle
            val tickCount = when (dialType) {
                ManualDialType.EV -> 40 // -2.0..+2.0 in 0.1 EV steps
                ManualDialType.WB -> 4  // 5 Kelvin presets
                ManualDialType.LUT -> 20 // 0%..100% in 5% steps
            }
            val majorEvery = when (dialType) {
                ManualDialType.EV -> 5
                ManualDialType.WB -> 1
                ManualDialType.LUT -> 5
            }

            val centerAngle = startDeg + sweepDeg / 2f
            val spanDeg = 112f

            for (i in 0..tickCount) {
                val t = i.toFloat() / tickCount.toFloat()
                val angleDeg = centerAngle + (t - smoothNorm) * spanDeg
                if (angleDeg < startDeg + 5f || angleDeg > startDeg + sweepDeg - 5f) continue

                val rad = angleDeg * (PI / 180.0)
                val isMajor = (i % majorEvery == 0)
                val isZeroCenter = (dialType == ManualDialType.EV && i == tickCount / 2)
                val outerR = radius - 3.dp.toPx()
                val innerR = when {
                    isZeroCenter -> radius - 22.dp.toPx()
                    isMajor -> radius - 18.dp.toPx()
                    else -> radius - 11.dp.toPx()
                }
                val tickColor = when {
                    isZeroCenter -> OpticalAmber
                    isMajor -> Color(0xEBFFFFFF)
                    else -> Color(0x78FFFFFF)
                }
                val tickWidth = if (isMajor) 2.dp.toPx() else 1.1.dp.toPx()
                drawLine(
                    color = tickColor,
                    start = Offset(
                        cx + (outerR * cos(rad)).toFloat(),
                        cy + (outerR * sin(rad)).toFloat()
                    ),
                    end = Offset(
                        cx + (innerR * cos(rad)).toFloat(),
                        cy + (innerR * sin(rad)).toFloat()
                    ),
                    strokeWidth = tickWidth,
                    cap = StrokeCap.Round
                )
            }

            // Fixed optical center indicator needle
            val needleRad = centerAngle * (PI / 180.0)
            val nOut = radius + 4.dp.toPx()
            val nIn = radius - 27.dp.toPx()
            drawLine(
                color = OpticalAmber,
                start = Offset(
                    cx + (nOut * cos(needleRad)).toFloat(),
                    cy + (nOut * sin(needleRad)).toFloat()
                ),
                end = Offset(
                    cx + (nIn * cos(needleRad)).toFloat(),
                    cy + (nIn * sin(needleRad)).toFloat()
                ),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = OpticalAmber,
                radius = 3.2.dp.toPx(),
                center = Offset(
                    cx + ((nOut + 4.5.dp.toPx()) * cos(needleRad)).toFloat(),
                    cy + ((nOut + 4.5.dp.toPx()) * sin(needleRad)).toFloat()
                )
            )
        }

        // Clean numerical readout tucked inside the arc throat
        val readoutAlign = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
        val readoutPadding = if (isLandscape) {
            Modifier.padding(end = 22.dp)
        } else {
            Modifier.padding(bottom = 22.dp)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(readoutAlign)
                .then(readoutPadding)
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Text(
                text = readoutText,
                style = MaterialTheme.typography.labelMedium,
                color = OpticalAmber
            )
        }
    }
}

/**
 * Circular (54dp) frosted touch-and-hold manual control button.
 * Uses direct anchor-based normalized drag math (startNorm + displacement / travelPx)
 * so sliding feels rock-solid, 1:1, and completely free of stale-state jitter.
 */
@Composable
fun CircularManualHoldButton(
    dialType: ManualDialType,
    currentNormalized: Float,
    valueLabel: String,
    isActive: Boolean,
    isHiddenBySibling: Boolean,
    isLandscape: Boolean,
    iconRotationDeg: Float,
    contentDesc: String,
    onHoldStart: () -> Unit,
    onNormalizedChange: (Float) -> Unit,
    onHoldRelease: () -> Unit,
    onQuickTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val travelPx = with(density) { 210.dp.toPx() }
    val dragThresholdPx = with(density) { 8.dp.toPx() }

    val currentNormRef by rememberUpdatedState(currentNormalized)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnNormChange by rememberUpdatedState(onNormalizedChange)
    val currentOnHoldRelease by rememberUpdatedState(onHoldRelease)
    val currentOnQuickTap by rememberUpdatedState(onQuickTap)
    val currentLandscape by rememberUpdatedState(isLandscape)

    val alpha by animateFloatAsState(
        targetValue = if (isHiddenBySibling) 0f else 1f,
        animationSpec = spring(stiffness = 650f),
        label = "manual_btn_alpha"
    )
    val pressScale by animateFloatAsState(
        targetValue = if (isActive) 1.08f else 1.0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 550f),
        label = "manual_btn_scale"
    )

    val icon = when (dialType) {
        ManualDialType.EV -> Icons.Rounded.Exposure
        ManualDialType.WB -> Icons.Rounded.WbSunny
        ManualDialType.LUT -> Icons.Rounded.AutoAwesome
    }

    val containerMod = if (isActive) {
        Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
    } else {
        Modifier.frostedGlass(shape = CircleShape)
    }

    val detentSteps = when (dialType) {
        ManualDialType.EV -> 40
        ManualDialType.WB -> 4
        ManualDialType.LUT -> 20
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(54.dp)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = pressScale
                scaleY = pressScale
            }
            .then(containerMod)
            .testTag("manual_btn_${dialType.name.lowercase(Locale.US)}")
            .semantics { contentDescription = contentDesc }
            .pointerInput(dialType, isHiddenBySibling) {
                if (isHiddenBySibling) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    val startNorm = currentNormRef.coerceIn(0f, 1f)
                    val startTime = System.currentTimeMillis()
                    var dialOpened = false
                    var lastDetent = (startNorm * detentSteps).roundToInt()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            if (dialOpened) {
                                currentOnHoldRelease()
                            } else {
                                currentOnQuickTap()
                            }
                            break
                        }

                        val movedDist = (change.position - startPos).getDistance()
                        val elapsed = System.currentTimeMillis() - startTime
                        if (!dialOpened && (elapsed >= 100L || movedDist >= dragThresholdPx)) {
                            dialOpened = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnHoldStart()
                        }

                        if (dialOpened) {
                            // Direct displacement from press origin -> zero drift, zero lag, zero stale state!
                            val axisDelta = if (currentLandscape) {
                                -(change.position.y - startPos.y) // slide up increases value
                            } else {
                                change.position.x - startPos.x    // slide right increases value
                            }
                            val nextNorm = (startNorm + axisDelta / travelPx).coerceIn(0f, 1f)
                            val detent = (nextNorm * detentSteps).roundToInt()
                            if (detent != lastDetent) {
                                lastDetent = detent
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            currentOnNormChange(nextNorm)
                            change.consume()
                        }
                    }
                }
            }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .graphicsLayer { rotationZ = iconRotationDeg }
                .padding(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isActive) OpticalAmber else TextPrimary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                color = if (isActive) OpticalAmber else TextPrimary,
                maxLines = 1
            )
        }
    }
}

fun formatEvLabel(ev: Float): String {
    return if (kotlin.math.abs(ev) < 0.05f) "0.0"
    else String.format(Locale.US, "%+.1f", ev)
}

fun wbToNormalized(preset: WhiteBalancePreset): Float {
    val idx = WhiteBalancePreset.entries.indexOf(preset).coerceAtLeast(0)
    return idx.toFloat() / (WhiteBalancePreset.entries.size - 1).coerceAtLeast(1)
}

fun normalizedToWb(norm: Float): WhiteBalancePreset {
    val entries = WhiteBalancePreset.entries
    val idx = (norm.coerceIn(0f, 1f) * (entries.size - 1)).roundToInt()
        .coerceIn(0, entries.lastIndex)
    return entries[idx]
}
