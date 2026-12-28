package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-width interactive hemisphere dial (Leica / Hasselblad optical feel):
 * - Portrait: spans edge-to-edge across the screen width directly above the control buttons,
 *   curving smoothly upward like a full hemisphere.
 * - Landscape: tall sweeping hemisphere curving leftward beside the vertical control column.
 * - Tap the circular button ONCE to open; touch & drag ANYWHERE on this dial with 1:1 instant
 *   response (zero spring lag); lift your finger and the dial fades back out smoothly!
 */
@Composable
fun HemisphereArcDial(
    dialType: ManualDialType,
    normalizedValue: Float,
    readoutText: String,
    titleText: String,
    isLandscape: Boolean,
    onDragStart: () -> Unit,
    onNormalizedChange: (Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val currentNormRef by rememberUpdatedState(normalizedValue.coerceIn(0f, 1f))
    val onStartRef by rememberUpdatedState(onDragStart)
    val onChangeRef by rememberUpdatedState(onNormalizedChange)
    val onEndRef by rememberUpdatedState(onDragEnd)
    val landscapeRef by rememberUpdatedState(isLandscape)

    val detentSteps = when (dialType) {
        ManualDialType.EV -> 40
        ManualDialType.WB -> 4
        ManualDialType.LUT -> 20
    }

    val dialModifier = if (isLandscape) {
        modifier
            .width(156.dp)
            .fillMaxHeight(0.86f)
    } else {
        modifier
            .fillMaxWidth()
            .height(152.dp)
    }

    Box(
        modifier = dialModifier
            .testTag("semicircular_dial_${dialType.name.lowercase(Locale.US)}")
            .pointerInput(dialType) {
                val travelPx = with(density) { (if (landscapeRef) 240.dp else 260.dp).toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    val startNorm = currentNormRef
                    var lastDetent = (startNorm * detentSteps).roundToInt()
                    onStartRef()
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            onEndRef()
                            break
                        }

                        val axisDelta = if (landscapeRef) {
                            -(change.position.y - startPos.y) // drag up increases value
                        } else {
                            change.position.x - startPos.x    // drag right increases value
                        }
                        val nextNorm = (startNorm + axisDelta / travelPx).coerceIn(0f, 1f)
                        val detent = (nextNorm * detentSteps).roundToInt()
                        if (detent != lastDetent) {
                            lastDetent = detent
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        onChangeRef(nextNorm)
                        change.consume()
                    }
                }
            }
    ) {
        // Direct GPU-drawn arc + ticks (no per-frame Compose allocations, zero lag!)
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            val w = size.width
            val h = size.height
            val norm = currentNormRef

            // Compute a generous true hemisphere spanning across the full screen width/height
            val radius: Float
            val cx: Float
            val cy: Float
            val startDeg: Float
            val sweepDeg: Float

            if (isLandscape) {
                radius = h * 0.49f
                cx = w + radius * 0.18f
                cy = h * 0.5f
                startDeg = 122f
                sweepDeg = 116f
            } else {
                radius = w * 0.52f
                cx = w * 0.5f
                cy = h + radius * 0.28f
                startDeg = 212f
                sweepDeg = 116f
            }

            // Sleek flat dark optical dome fill (no blurry shadows, zero GPU readback!)
            drawCircle(
                color = Color(0xBD0A0A0C),
                radius = radius,
                center = Offset(cx, cy)
            )
            // Razor-thin hairline outer rim
            drawArc(
                color = Color(0x47FFFFFF),
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )

            // Crisp optical scale ticks rotating 1:1 beneath the fixed amber center needle
            val tickCount = when (dialType) {
                ManualDialType.EV -> 40
                ManualDialType.WB -> 4
                ManualDialType.LUT -> 20
            }
            val majorEvery = when (dialType) {
                ManualDialType.EV -> 5
                ManualDialType.WB -> 1
                ManualDialType.LUT -> 5
            }

            val centerAngle = startDeg + sweepDeg * 0.5f
            val spanDeg = 96f
            val majorLen = 18.dp.toPx()
            val zeroLen = 24.dp.toPx()
            val minorLen = 10.dp.toPx()
            val outerPad = 5.dp.toPx()

            for (i in 0..tickCount) {
                val t = i.toFloat() / tickCount.toFloat()
                val angleDeg = centerAngle + (t - norm) * spanDeg
                if (angleDeg < startDeg + 4f || angleDeg > startDeg + sweepDeg - 4f) continue

                val rad = angleDeg * (PI / 180.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val isMajor = (i % majorEvery == 0)
                val isCenterZero = (dialType == ManualDialType.EV && i == tickCount / 2)

                val outerR = radius - outerPad
                val innerR = when {
                    isCenterZero -> radius - outerPad - zeroLen
                    isMajor -> radius - outerPad - majorLen
                    else -> radius - outerPad - minorLen
                }
                val color = when {
                    isCenterZero -> OpticalAmber
                    isMajor -> Color(0xECFFFFFF)
                    else -> Color(0x6EFFFFFF)
                }
                val strokeW = if (isMajor) 1.75.dp.toPx() else 1.dp.toPx()

                drawLine(
                    color = color,
                    start = Offset(cx + outerR * cosA, cy + outerR * sinA),
                    end = Offset(cx + innerR * cosA, cy + innerR * sinA),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }

            // Fixed precision amber center needle + indicator dot
            val needleRad = centerAngle * (PI / 180.0)
            val nCos = cos(needleRad).toFloat()
            val nSin = sin(needleRad).toFloat()
            val nOut = radius + 1.dp.toPx()
            val nIn = radius - 30.dp.toPx()
            drawLine(
                color = OpticalAmber,
                start = Offset(cx + nOut * nCos, cy + nOut * nSin),
                end = Offset(cx + nIn * nCos, cy + nIn * nSin),
                strokeWidth = 2.2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = OpticalAmber,
                radius = 2.8.dp.toPx(),
                center = Offset(cx + (nOut + 5.dp.toPx()) * nCos, cy + (nOut + 5.dp.toPx()) * nSin)
            )
        }

        // Crisp readout anchored inside the hemisphere crown
        val readoutAlign = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
        val readoutPad = if (isLandscape) {
            Modifier.padding(end = 18.dp)
        } else {
            Modifier.padding(bottom = 18.dp)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(readoutAlign)
                .then(readoutPad)
        ) {
            Text(
                text = readoutText,
                style = MaterialTheme.typography.titleMedium,
                color = OpticalAmber
            )
            Text(
                text = titleText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = TextSecondary
            )
        }
    }
}

/**
 * Clean 54dp circular manual parameter button (EV / WB / LUT).
 * Tap ONCE to open the full-width hemisphere dial; tap again to close.
 */
@Composable
fun CircularManualButton(
    dialType: ManualDialType,
    valueLabel: String,
    shortTitle: String,
    isActive: Boolean,
    isDimmed: Boolean,
    iconRotationDeg: Float,
    contentDesc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerMod = if (isActive) {
        Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
    } else {
        Modifier.frostedGlass(shape = CircleShape)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(54.dp)
            .graphicsLayer { alpha = if (isDimmed) 0.35f else 1f }
            .then(containerMod)
            .testTag("manual_btn_${dialType.name.lowercase(Locale.US)}")
            .semantics { contentDescription = contentDesc }
            .clickable(onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .graphicsLayer { rotationZ = iconRotationDeg }
                .padding(2.dp)
        ) {
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 11.sp),
                color = if (isActive) OpticalAmber else TextPrimary,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = shortTitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp, lineHeight = 9.sp),
                color = if (isActive) OpticalAmber.copy(alpha = 0.85f) else TextSecondary,
                maxLines = 1
            )
        }
    }
}

fun formatEvLabel(ev: Float): String {
    return if (abs(ev) < 0.05f) "0.0"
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
