package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
 * Apple-style frosted semicircular tick-mark arc dial.
 * - Portrait: opens upward toward the viewfinder (sweeping 200°..340°).
 * - Landscape: opens leftward toward the viewfinder (sweeping 110°..250°).
 * Read-only visual overlay driven seamlessly by the active touch-and-hold pointer gesture.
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
    val widthDp = if (isLandscape) 136.dp else 256.dp
    val heightDp = if (isLandscape) 256.dp else 136.dp

    Box(
        modifier = modifier
            .size(width = widthDp, height = heightDp)
            .testTag("semicircular_dial_${dialType.name.lowercase(Locale.US)}")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = if (isLandscape) w - 8.dp.toPx() else w / 2f
            val cy = if (isLandscape) h / 2f else h - 8.dp.toPx()
            val radius = (if (isLandscape) h else w) * 0.44f

            val startDeg = if (isLandscape) 110f else 200f
            val sweepDeg = 140f

            // Frosted semicircular glass band
            val bandThickness = 56.dp.toPx()
            val bandRadius = radius - bandThickness * 0.36f
            drawArc(
                color = FrostedGlassFill,
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - bandRadius, cy - bandRadius),
                size = Size(bandRadius * 2f, bandRadius * 2f),
                style = Stroke(width = bandThickness, cap = StrokeCap.Round)
            )
            drawArc(
                color = FrostedGlassBorder,
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - (radius + 6.dp.toPx()), cy - (radius + 6.dp.toPx())),
                size = Size((radius + 6.dp.toPx()) * 2f, (radius + 6.dp.toPx()) * 2f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )

            // Tick marks rotated according to current value so active value sits at center index needle
            val tickCount = when (dialType) {
                ManualDialType.EV -> 40 // -2.0..+2.0 in 0.1 steps
                ManualDialType.WB -> 4  // 5 discrete Kelvin presets
                ManualDialType.LUT -> 20 // 0%..100% in 5% steps
            }
            val majorEvery = when (dialType) {
                ManualDialType.EV -> 5
                ManualDialType.WB -> 1
                ManualDialType.LUT -> 5
            }

            val centerAngle = startDeg + sweepDeg / 2f
            val halfWindowDeg = 64f
            val frac = normalizedValue.coerceIn(0f, 1f)

            for (i in 0..tickCount) {
                val t = i.toFloat() / tickCount.toFloat()
                // Offset relative to current value so dragging sweeps ticks smoothly past the needle
                val angleDeg = centerAngle + (t - frac) * (halfWindowDeg * 1.9f)
                if (angleDeg < startDeg + 4f || angleDeg > startDeg + sweepDeg - 4f) continue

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
                    isMajor -> Color(0xE6FFFFFF)
                    else -> Color(0x73FFFFFF)
                }
                val tickWidth = if (isMajor) 2.dp.toPx() else 1.dp.toPx()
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

            // Fixed center optical indicator needle
            val needleRad = centerAngle * (PI / 180.0)
            val nOut = radius + 4.dp.toPx()
            val nIn = radius - 26.dp.toPx()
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
                radius = 3.dp.toPx(),
                center = Offset(
                    cx + ((nOut + 4.dp.toPx()) * cos(needleRad)).toFloat(),
                    cy + ((nOut + 4.dp.toPx()) * sin(needleRad)).toFloat()
                )
            )
        }

        // Crisp live numerical readout pill tucked inside the arc throat
        val readoutAlign = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
        val readoutPadding = if (isLandscape) {
            Modifier.padding(end = 26.dp)
        } else {
            Modifier.padding(bottom = 26.dp)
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
 * Individual touch-and-hold manual control button that opens its semicircular dial on press
 * and allows immediate thumb dragging in the same gesture without lifting the finger.
 */
@Composable
fun ManualHoldButton(
    dialType: ManualDialType,
    valueLabel: String,
    isActive: Boolean,
    isLandscape: Boolean,
    iconRotationDeg: Float,
    contentDesc: String,
    onHoldStart: () -> Unit,
    onDragDelta: (Float) -> Unit, // positive increases value
    onHoldRelease: () -> Unit,
    onQuickTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnHoldRelease by rememberUpdatedState(onHoldRelease)
    val currentOnQuickTap by rememberUpdatedState(onQuickTap)
    val currentLandscape by rememberUpdatedState(isLandscape)
    var lastHapticBucket by remember { mutableIntStateOf(0) }
    var dragAccum by remember { mutableFloatStateOf(0f) }

    val icon = when (dialType) {
        ManualDialType.EV -> Icons.Rounded.Exposure
        ManualDialType.WB -> Icons.Rounded.WbSunny
        ManualDialType.LUT -> Icons.Rounded.AutoAwesome
    }

    val shape = RoundedCornerShape(50)
    val containerMod = if (isActive) {
        Modifier.frostedGlassActive(shape = shape, accentBorder = OpticalAmber)
    } else {
        Modifier.frostedGlass(shape = shape)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = if (isLandscape) 56.dp else 78.dp, height = if (isLandscape) 66.dp else 48.dp)
            .then(containerMod)
            .testTag("manual_btn_${dialType.name.lowercase(Locale.US)}")
            .semantics { contentDescription = contentDesc }
            .pointerInput(dialType) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    val startTime = System.currentTimeMillis()
                    var dialOpened = false
                    var lastPos = startPos
                    dragAccum = 0f
                    lastHapticBucket = 0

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
                        if (!dialOpened && (elapsed >= 90L || movedDist >= 8f)) {
                            dialOpened = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnHoldStart()
                        }

                        if (dialOpened) {
                            val rawDelta = if (currentLandscape) {
                                -(change.position.y - lastPos.y) // slide up increases value
                            } else {
                                change.position.x - lastPos.x // slide right increases value
                            }
                            lastPos = change.position
                            if (rawDelta != 0f) {
                                dragAccum += rawDelta
                                val bucket = (dragAccum / 24f).roundToInt()
                                if (bucket != lastHapticBucket) {
                                    lastHapticBucket = bucket
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                currentOnDragDelta(rawDelta / 220f)
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        if (isLandscape) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg }
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isActive) OpticalAmber else TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) OpticalAmber else TextPrimary,
                    maxLines = 1
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .graphicsLayer { rotationZ = iconRotationDeg }
                    .padding(horizontal = 8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isActive) OpticalAmber else TextPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) OpticalAmber else TextPrimary,
                    maxLines = 1
                )
            }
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
