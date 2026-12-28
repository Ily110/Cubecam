package com.example.ui

import android.os.SystemClock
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
 * Ultra-smooth full-width interactive hemisphere dial (local GPU-phase drag state -> zero screen lag!):
 * - Tap EV / WB / LUT circular button ONCE to open.
 * - Drag ANYWHERE on the hemisphere with instant 1:1 physical wheel feel.
 * - EV scrolling uses natural opposite wheel direction: drag DOWN -> lowers EV, drag UP -> raises EV
 *   (and in Portrait also responds naturally to vertical OR horizontal drag!).
 * - Lift finger -> dial smoothly fades back out.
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
    modifier: Modifier = Modifier,
    stepCountOverride: Int = 0
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    // Local float state read ONLY in Canvas draw scope during drag -> 60/90fps zero recomposition!
    var isDragging by remember(dialType) { mutableStateOf(false) }
    var dragNorm by remember(dialType) { mutableFloatStateOf(normalizedValue.coerceIn(0f, 1f)) }
    if (!isDragging) {
        dragNorm = normalizedValue.coerceIn(0f, 1f)
    }

    val currentNormRef by rememberUpdatedState(normalizedValue.coerceIn(0f, 1f))
    val onStartRef by rememberUpdatedState(onDragStart)
    val onChangeRef by rememberUpdatedState(onNormalizedChange)
    val onEndRef by rememberUpdatedState(onDragEnd)
    val landscapeRef by rememberUpdatedState(isLandscape)

    val detentSteps = if (stepCountOverride > 0) {
        stepCountOverride
    } else when (dialType) {
        ManualDialType.EV -> 40
        ManualDialType.ISO -> 12
        ManualDialType.SS -> 14
        ManualDialType.AP -> 6
        ManualDialType.WB -> 4
        ManualDialType.LUT -> 25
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
                val travelPx = with(density) { (if (landscapeRef) 230.dp else 250.dp).toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val startPos = down.position
                    val startNorm = currentNormRef
                    dragNorm = startNorm
                    isDragging = true
                    var lastDetent = (startNorm * detentSteps).roundToInt()
                    var lastHapticMs = SystemClock.uptimeMillis()
                    onStartRef()
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            isDragging = false
                            onEndRef()
                            break
                        }

                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y

                        // True 1:1 physical wheel feel: ticks track your fingertip!
                        // Portrait: drag RIGHT -> ticks roll RIGHT -> value DECREASES (-), drag LEFT -> INCREASES (+)
                        // Landscape: drag DOWN -> ticks roll DOWN, drag UP -> ticks roll UP
                        val axisDelta = if (landscapeRef) dy else -dx

                        val nextNorm = (startNorm + axisDelta / travelPx).coerceIn(0f, 1f)
                        dragNorm = nextNorm

                        val detent = (nextNorm * detentSteps).roundToInt()
                        if (detent != lastDetent) {
                            lastDetent = detent
                            val nowMs = SystemClock.uptimeMillis()
                            if (nowMs - lastHapticMs >= 45L) {
                                lastHapticMs = nowMs
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onChangeRef(detent.toFloat() / detentSteps.toFloat())
                        }
                        change.consume()
                    }
                }
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            val w = size.width
            val h = size.height
            val norm = dragNorm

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

            // Sleek dark optical dome (flat, zero GPU backdrop readback!)
            drawCircle(
                color = Color(0xC20A0A0C),
                radius = radius,
                center = Offset(cx, cy)
            )
            // Hairline outer rim
            drawArc(
                color = Color(0x4AFFFFFF),
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
            )

            val tickCount = when (dialType) {
                ManualDialType.EV -> 40
                ManualDialType.ISO -> 24
                ManualDialType.SS -> 28
                ManualDialType.AP -> 12
                ManualDialType.WB -> 4
                ManualDialType.LUT -> 20
            }
            val majorEvery = when (dialType) {
                ManualDialType.EV -> 5
                ManualDialType.ISO -> 4
                ManualDialType.SS -> 4
                ManualDialType.AP -> 2
                ManualDialType.WB -> 1
                ManualDialType.LUT -> 5
            }

            val centerAngle = startDeg + sweepDeg * 0.5f
            val spanDeg = 96f
            val majorLen = 18.dp.toPx()
            val zeroLen = 24.dp.toPx()
            val minorLen = 10.dp.toPx()
            val outerPad = 5.dp.toPx()

            // Lower (-) ticks sit on LEFT (Portrait) / BOTTOM (Landscape); higher (+) sit on RIGHT / TOP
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
                    cap = StrokeCap.Butt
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
    modifier: Modifier = Modifier,
    isOverridden: Boolean = false,
    isSupported: Boolean = true
) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val activeScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when {
            isActive -> 1.06f
            isDimmed -> 0.95f
            else -> 1f
        },
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 110),
        label = "manual_btn_scale"
    )
    val dimAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when {
            isDimmed -> 0.34f
            !isSupported -> 0.56f
            else -> 1f
        },
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 110),
        label = "manual_btn_alpha"
    )
    val valueColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (isActive || isOverridden) OpticalAmber else TextPrimary,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 110),
        label = "manual_val_color"
    )
    val titleColor by androidx.compose.animation.animateColorAsState(
        targetValue = if (isActive) OpticalAmber.copy(alpha = 0.85f) else TextSecondary.copy(alpha = 0.65f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 110),
        label = "manual_title_color"
    )
    val containerMod = if (isActive) {
        Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
    } else {
        Modifier.frostedGlass(shape = CircleShape)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .pressBounce(interactionSource, scaleDown = 0.88f)
            .graphicsLayer {
                alpha = dimAlpha
                scaleX = activeScale
                scaleY = activeScale
            }
            .then(containerMod)
            .testTag("manual_btn_${dialType.name.lowercase(Locale.US)}")
            .semantics { contentDescription = contentDesc }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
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
                color = valueColor,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = shortTitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp, lineHeight = 9.sp),
                color = titleColor,
                maxLines = 1
            )
        }
    }
}

fun formatEvLabel(ev: Float): String {
    return if (abs(ev) < 0.05f) "0.0"
    else String.format(Locale.US, "%+.1f", ev)
}

fun formatIsoLabel(iso: Int?): String = iso?.toString() ?: "AUTO"

fun formatShutterLabel(exposureNs: Long?): String {
    if (exposureNs == null || exposureNs <= 0L) return "AUTO"
    val sec = exposureNs / 1_000_000_000.0
    return if (sec >= 0.4) {
        String.format(Locale.US, "%.1f\"", sec)
    } else {
        val denom = (1.0 / sec).roundToInt().coerceAtLeast(1)
        "1/$denom"
    }
}

fun isoToNormalized(iso: Int?, steps: List<Int>): Float {
    if (iso == null || steps.isEmpty()) return 0f
    val idx = steps.indexOfFirst { it >= iso }.takeIf { it >= 0 } ?: steps.lastIndex
    return (idx + 1).toFloat() / steps.size.toFloat()
}

fun normalizedToIso(norm: Float, steps: List<Int>): Int? {
    if (steps.isEmpty()) return null
    val idx = (norm.coerceIn(0f, 1f) * steps.size).roundToInt()
    return if (idx <= 0) null else steps[(idx - 1).coerceIn(0, steps.lastIndex)]
}

fun shutterToNormalized(exposureNs: Long?, stepsNs: List<Long>): Float {
    if (exposureNs == null || stepsNs.isEmpty()) return 0f
    val idx = stepsNs.indexOfFirst { it >= exposureNs }.takeIf { it >= 0 } ?: stepsNs.lastIndex
    return (idx + 1).toFloat() / stepsNs.size.toFloat()
}

fun normalizedToShutter(norm: Float, stepsNs: List<Long>): Long? {
    if (stepsNs.isEmpty()) return null
    val idx = (norm.coerceIn(0f, 1f) * stepsNs.size).roundToInt()
    return if (idx <= 0) null else stepsNs[(idx - 1).coerceIn(0, stepsNs.lastIndex)]
}

fun formatApertureLabel(fNumber: Float?): String {
    if (fNumber == null || fNumber <= 0f) return "N/A"
    return String.format(Locale.US, "f/%.1f", fNumber)
}

fun apertureToNormalized(fNumber: Float?, steps: List<Float>): Float {
    if (fNumber == null || steps.size <= 1) return 0f
    val idx = steps.indexOfFirst { abs(it - fNumber) < 0.05f }.coerceAtLeast(0)
    return idx.toFloat() / (steps.size - 1).coerceAtLeast(1)
}

fun normalizedToAperture(norm: Float, steps: List<Float>): Float? {
    if (steps.isEmpty()) return null
    val idx = (norm.coerceIn(0f, 1f) * (steps.size - 1)).roundToInt()
        .coerceIn(0, steps.lastIndex)
    return steps[idx]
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
