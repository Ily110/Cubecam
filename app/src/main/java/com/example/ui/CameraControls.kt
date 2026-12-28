package com.example.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FlashMode
import com.example.data.WhiteBalancePreset
import com.example.ui.theme.FocusGreen
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.RecordCrimson
import com.example.ui.theme.ShutterWhite
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Clean, zero-lag top control cluster with silky GPU-backed animations:
 * - Press bounce on Smiley (Live LUT Drawer), Settings gear, and Flip camera.
 * - Animated AE Lock and breathing crimson REC timer badges.
 */
@Composable
fun TopControlCluster(
    isLutDrawerOpen: Boolean,
    hasActiveLut: Boolean,
    flashMode: FlashMode,
    flashSupported: Boolean,
    aeLocked: Boolean,
    isRecording: Boolean,
    recordingElapsedSec: Long,
    iconRotationDeg: Float,
    onSmileyClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onFlashClick: () -> Unit,
    onSwitchCameraClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot = rememberSmoothIconRotation(iconRotationDeg)
    val lutActive = isLutDrawerOpen || hasActiveLut
    val lutIconTint by animateColorAsState(
        targetValue = if (lutActive) OpticalAmber else TextPrimary,
        animationSpec = tween(160),
        label = "lut_icon_tint"
    )
    val flashIconTint by animateColorAsState(
        targetValue = if (flashMode != FlashMode.OFF) OpticalAmber else TextPrimary,
        animationSpec = tween(160),
        label = "flash_icon_tint"
    )

    val smileyInteraction = remember { MutableInteractionSource() }
    val settingsInteraction = remember { MutableInteractionSource() }
    val flashInteraction = remember { MutableInteractionSource() }
    val switchInteraction = remember { MutableInteractionSource() }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        // Unified low-profile top-left optical capsule (keeps full 48dp touch targets)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .frostedGlass(shape = RoundedCornerShape(50))
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .pressBounce(smileyInteraction, scaleDown = 0.86f)
                    .testTag("smiley_lut_button")
                    .clickable(
                        interactionSource = smileyInteraction,
                        indication = null,
                        onClick = onSmileyClick
                    )
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lut_smiley),
                    contentDescription = stringResource(R.string.cd_open_lut_drawer),
                    tint = lutIconTint,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = animatedRot }
                )
            }

            Box(
                modifier = Modifier
                    .width(0.5.dp)
                    .height(16.dp)
                    .background(Color(0x22FFFFFF))
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .pressBounce(settingsInteraction, scaleDown = 0.86f)
                    .testTag("settings_gear_button")
                    .clickable(
                        interactionSource = settingsInteraction,
                        indication = null,
                        onClick = onSettingsClick
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.cd_open_settings),
                    tint = TextPrimary,
                    modifier = Modifier
                        .size(19.dp)
                        .graphicsLayer { rotationZ = animatedRot }
                )
            }

            AnimatedVisibility(
                visible = flashSupported,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(150)),
                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f, animationSpec = tween(120))
            ) {
                val flashRes = when (flashMode) {
                    FlashMode.OFF -> R.drawable.ic_flash_off
                    FlashMode.ON -> R.drawable.ic_flash_on
                    FlashMode.TORCH -> R.drawable.ic_flash_torch
                }
                val flashDesc = when (flashMode) {
                    FlashMode.OFF -> stringResource(R.string.cd_flash_off)
                    FlashMode.ON -> stringResource(R.string.cd_flash_on)
                    FlashMode.TORCH -> stringResource(R.string.cd_flash_torch)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(16.dp)
                            .background(Color(0x22FFFFFF))
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .pressBounce(flashInteraction, scaleDown = 0.86f)
                            .testTag("flash_toggle_button")
                            .clickable(
                                interactionSource = flashInteraction,
                                indication = null,
                                onClick = onFlashClick
                            )
                    ) {
                        Icon(
                            painter = painterResource(flashRes),
                            contentDescription = flashDesc,
                            tint = flashIconTint,
                            modifier = Modifier
                                .size(19.dp)
                                .graphicsLayer { rotationZ = animatedRot }
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = !isRecording,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f, animationSpec = tween(150)),
                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f, animationSpec = tween(120))
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(16.dp)
                            .background(Color(0x22FFFFFF))
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .pressBounce(switchInteraction, scaleDown = 0.86f)
                            .testTag("switch_camera_button")
                            .clickable(
                                interactionSource = switchInteraction,
                                indication = null,
                                onClick = onSwitchCameraClick
                            )
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_camera_switch),
                            contentDescription = stringResource(R.string.cd_switch_camera),
                            tint = TextPrimary,
                            modifier = Modifier
                                .size(19.dp)
                                .graphicsLayer { rotationZ = animatedRot }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = aeLocked && !isRecording,
            enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.86f, animationSpec = tween(160)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.9f, animationSpec = tween(120))
        ) {
            Box(
                modifier = Modifier
                    .frostedGlass(shape = RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
                    .testTag("ae_lock_badge")
            ) {
                Text(
                    text = stringResource(R.string.ae_locked_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalAmber
                )
            }
        }

        AnimatedVisibility(
            visible = isRecording,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.86f, animationSpec = tween(160)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.9f, animationSpec = tween(120))
        ) {
            val mins = recordingElapsedSec / 60L
            val secs = recordingElapsedSec % 60L
            // Zero-overhead 1 Hz blink synced to timer (replaces 60fps RenderThread redraw loop!)
            val dotAlpha = if (recordingElapsedSec % 2L == 0L) 1f else 0.35f
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .frostedGlass(
                        shape = RoundedCornerShape(50),
                        fillColor = Color(0xD90E0E10),
                        borderColor = RecordCrimson.copy(alpha = 0.85f)
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("recording_timer_badge")
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = dotAlpha }
                        .background(RecordCrimson, CircleShape)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = String.format(Locale.US, "%02d:%02d", mins, secs),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary
                )
            }
        }
    }
}

/** Crisp circular hardware zoom button ("1×" / "2×" / "3×") with pop bounce on cycle. */
@Composable
fun ZoomCircleButton(
    zoomRatio: Float,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val animatedRot = rememberSmoothIconRotation(iconRotationDeg)
    val interactionSource = remember { MutableInteractionSource() }
    val popScale = remember { Animatable(1f) }
    val isZoomed = zoomRatio > 1.05f
    val label = if (abs(zoomRatio - zoomRatio.roundToInt()) < 0.05f) {
        "${zoomRatio.roundToInt()}×"
    } else {
        String.format(Locale.US, "%.1f×", zoomRatio)
    }

    LaunchedEffect(label) {
        popScale.snapTo(1.16f)
        popScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 620f))
    }

    val textColor by animateColorAsState(
        targetValue = if (isZoomed) OpticalAmber else TextPrimary,
        animationSpec = tween(160),
        label = "zoom_text_color"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .pressBounce(interactionSource, scaleDown = 0.88f)
            .graphicsLayer {
                scaleX = popScale.value
                scaleY = popScale.value
            }
            .then(
                if (isZoomed) Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
                else Modifier.frostedGlass(shape = CircleShape)
            )
            .testTag("zoom_cycle_button")
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            modifier = Modifier.graphicsLayer { rotationZ = animatedRot }
        )
    }
}

/**
 * Clean circular manual parameter buttons (EV, ISO, SS, WB, LUT).
 * Tap once to open the full-screen-width HemisphereArcDial above (Portrait) or left (Landscape).
 */
@Composable
fun ManualButtonsStrip(
    evStops: Float,
    isoValue: Int?,
    shutterSpeedNs: Long?,
    apertureValue: Float?,
    apertureSupported: Boolean,
    manualSensorSupported: Boolean,
    wbPreset: WhiteBalancePreset,
    lutIntensity: Float,
    activeDial: ManualDialType?,
    isLandscape: Boolean,
    iconRotationDeg: Float,
    onToggleDial: (ManualDialType) -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot = rememberSmoothIconRotation(iconRotationDeg)

    val evLabel = formatEvLabel(evStops)
    val isoLabel = if (isoValue == null) "A" else isoValue.toString()
    val ssLabel = if (shutterSpeedNs == null) "A" else formatShutterLabel(shutterSpeedNs)
    val apLabel = formatApertureLabel(apertureValue)
    val wbLabel = when (wbPreset) {
        WhiteBalancePreset.AUTO -> "A"
        else -> "${wbPreset.kelvin / 100}K"
            .replace("32K", "3.2K")
            .replace("55K", "5.5K")
            .replace("65K", "6.5K")
            .replace("75K", "7.5K")
    }
    val lutLabel = "${(lutIntensity * 100f).roundToInt()}%"

    val evDesc = stringResource(R.string.cd_manual_ev)
    val isoDesc = stringResource(R.string.cd_manual_iso)
    val ssDesc = stringResource(R.string.cd_manual_ss)
    val apDesc = stringResource(R.string.cd_manual_ap)
    val wbDesc = stringResource(R.string.cd_manual_wb)
    val lutDesc = stringResource(R.string.cd_manual_lut)

    val content: @Composable () -> Unit = {
        CircularManualButton(
            dialType = ManualDialType.EV,
            valueLabel = evLabel,
            shortTitle = "EV",
            isActive = activeDial == ManualDialType.EV,
            isDimmed = activeDial != null && activeDial != ManualDialType.EV,
            isOverridden = abs(evStops) >= 0.05f,
            iconRotationDeg = animatedRot,
            contentDesc = evDesc,
            onClick = { onToggleDial(ManualDialType.EV) }
        )
        CircularManualButton(
            dialType = ManualDialType.ISO,
            valueLabel = isoLabel,
            shortTitle = "ISO",
            isActive = activeDial == ManualDialType.ISO,
            isDimmed = activeDial != null && activeDial != ManualDialType.ISO,
            isOverridden = isoValue != null,
            isSupported = manualSensorSupported,
            iconRotationDeg = animatedRot,
            contentDesc = isoDesc,
            onClick = { onToggleDial(ManualDialType.ISO) }
        )
        CircularManualButton(
            dialType = ManualDialType.SS,
            valueLabel = ssLabel,
            shortTitle = "SS",
            isActive = activeDial == ManualDialType.SS,
            isDimmed = activeDial != null && activeDial != ManualDialType.SS,
            isOverridden = shutterSpeedNs != null,
            isSupported = manualSensorSupported,
            iconRotationDeg = animatedRot,
            contentDesc = ssDesc,
            onClick = { onToggleDial(ManualDialType.SS) }
        )
        CircularManualButton(
            dialType = ManualDialType.AP,
            valueLabel = apLabel,
            shortTitle = "AP",
            isActive = activeDial == ManualDialType.AP,
            isDimmed = activeDial != null && activeDial != ManualDialType.AP,
            isOverridden = false,
            isSupported = apertureSupported,
            iconRotationDeg = animatedRot,
            contentDesc = apDesc,
            onClick = { onToggleDial(ManualDialType.AP) }
        )
        CircularManualButton(
            dialType = ManualDialType.WB,
            valueLabel = wbLabel,
            shortTitle = "WB",
            isActive = activeDial == ManualDialType.WB,
            isDimmed = activeDial != null && activeDial != ManualDialType.WB,
            isOverridden = wbPreset != WhiteBalancePreset.AUTO,
            iconRotationDeg = animatedRot,
            contentDesc = wbDesc,
            onClick = { onToggleDial(ManualDialType.WB) }
        )
        CircularManualButton(
            dialType = ManualDialType.LUT,
            valueLabel = lutLabel,
            shortTitle = "LUT",
            isActive = activeDial == ManualDialType.LUT,
            isDimmed = activeDial != null && activeDial != ManualDialType.LUT,
            isOverridden = lutIntensity < 0.99f,
            iconRotationDeg = animatedRot,
            contentDesc = lutDesc,
            onClick = { onToggleDial(ManualDialType.LUT) }
        )
    }

    if (isLandscape) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = modifier
        ) {
            content()
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = modifier
        ) {
            content()
        }
    }
}

/**
 * Tactile hardware dual-purpose shutter button with crisp detent spring,
 * smooth white↔crimson color morph, circle↔rounded-square record morph,
 * and subtle GPU breathing ring pulse while recording.
 */
@Composable
fun DualPurposeShutterButton(
    captureMode: CaptureMode,
    isRecording: Boolean,
    onTap: () -> Unit,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var isPressed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.89f else 1.0f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 820f),
        label = "shutter_scale"
    )
    val innerColor by animateColorAsState(
        targetValue = when {
            isRecording -> RecordCrimson
            captureMode == CaptureMode.VIDEO -> RecordCrimson
            else -> ShutterWhite
        },
        animationSpec = tween(durationMillis = 190),
        label = "shutter_inner_color"
    )
    val ringColor by animateColorAsState(
        targetValue = if (isRecording) RecordCrimson.copy(alpha = 0.85f) else ShutterWhite,
        animationSpec = tween(durationMillis = 190),
        label = "shutter_ring_color"
    )
    val innerScale by animateFloatAsState(
        targetValue = if (isRecording) 0.54f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 560f),
        label = "shutter_inner_scale"
    )
    val innerShape = if (isRecording) RecordingInnerShape else CircleShape

    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentRecording by rememberUpdatedState(isRecording)
    val desc = if (isRecording) stringResource(R.string.cd_shutter_stop)
    else stringResource(R.string.cd_shutter_photo)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(76.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(Color(0x660A0A0C), CircleShape)
            .border(3.dp, ringColor, CircleShape)
            .testTag("shutter_button")
            .semantics { contentDescription = desc }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    isPressed = true
                    var holdTriggered = false
                    val holdJob = scope.launch {
                        delay(300L)
                        if (!currentRecording) {
                            holdTriggered = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnHoldStart()
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            isPressed = false
                            holdJob.cancel()
                            if (holdTriggered) {
                                currentOnHoldEnd()
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnTap()
                            }
                            break
                        }
                    }
                }
            }
    ) {
        // Pure GPU scaleX/scaleY morph with cached static shape (zero per-frame allocations!)
        Box(
            modifier = Modifier
                .size(58.dp)
                .graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                }
                .background(innerColor, innerShape)
        )
    }
}

private val RecordingInnerShape = RoundedCornerShape(10.dp)

/** Circular gallery thumbnail button with pop bounce when a new capture arrives. */
@Composable
fun GalleryPreviewButton(
    thumbnail: Bitmap?,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot = rememberSmoothIconRotation(iconRotationDeg)
    val interactionSource = remember { MutableInteractionSource() }
    val popScale = remember { Animatable(1f) }

    LaunchedEffect(thumbnail) {
        if (thumbnail != null) {
            popScale.snapTo(1.18f)
            popScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 560f))
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(50.dp)
            .pressBounce(interactionSource, scaleDown = 0.88f)
            .graphicsLayer {
                scaleX = popScale.value
                scaleY = popScale.value
            }
            .frostedGlass(shape = CircleShape, borderColor = Color(0x52FFFFFF))
            .testTag("gallery_preview_button")
            .semantics { contentDescription = "Open last capture in gallery" }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = stringResource(R.string.cd_gallery_preview),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_photo_library),
                contentDescription = stringResource(R.string.cd_gallery_preview),
                tint = TextSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }
    }
}

/** Minimal EIS toggle pill with animated dot/label color and tactile pressBounce. */
@Composable
fun EisTogglePill(
    eisEnabled: Boolean,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot = rememberSmoothIconRotation(iconRotationDeg)
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    val desc = stringResource(R.string.cd_eis_toggle)
    val dotColor by animateColorAsState(
        targetValue = if (eisEnabled) FocusGreen else TextMuted,
        animationSpec = tween(160),
        label = "eis_dot_color"
    )
    val labelColor by animateColorAsState(
        targetValue = if (eisEnabled) TextPrimary else TextMuted,
        animationSpec = tween(160),
        label = "eis_label_color"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .pressBounce(interactionSource, scaleDown = 0.9f)
            .then(
                if (eisEnabled) {
                    Modifier.frostedGlassActive(shape = shape, accentBorder = FocusGreen.copy(alpha = 0.85f))
                } else {
                    Modifier.frostedGlass(shape = shape)
                }
            )
            .testTag("eis_toggle_pill")
            .semantics { contentDescription = desc }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.graphicsLayer { rotationZ = animatedRot }
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.eis_label),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor
            )
        }
    }
}

/**
 * Silky Photo / Video mode switch strip with a GPU-translated sliding amber capsule!
 */
@Composable
fun ModeSwitchStrip(
    currentMode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var segmentWidthPx by remember { mutableIntStateOf(0) }
    val selectedIndex = if (currentMode == CaptureMode.PHOTO) 0f else 1f
    val pillProgress by animateFloatAsState(
        targetValue = selectedIndex,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 540f),
        label = "mode_pill_slide"
    )

    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .frostedGlass(shape = RoundedCornerShape(50))
            .padding(4.dp)
    ) {
        // Sliding amber indicator rendered strictly on offset/draw phase (zero relayout!)
        if (segmentWidthPx > 0) {
            Box(
                modifier = Modifier
                    .width(with(androidx.compose.ui.platform.LocalDensity.current) { segmentWidthPx.toDp() })
                    .height(40.dp)
                    .offset { IntOffset(x = (pillProgress * segmentWidthPx).roundToInt(), y = 0) }
                    .background(OpticalAmber.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .border(0.75.dp, OpticalAmber.copy(alpha = 0.45f), RoundedCornerShape(50))
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            CaptureMode.entries.forEach { mode ->
                val selected = mode == currentMode
                val label = if (mode == CaptureMode.PHOTO) stringResource(R.string.mode_photo)
                else stringResource(R.string.mode_video)
                val textColor by animateColorAsState(
                    targetValue = if (selected) OpticalAmber else TextSecondary,
                    animationSpec = tween(160),
                    label = "mode_text_color"
                )
                val interaction = remember(mode) { MutableInteractionSource() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .onSizeChanged { if (it.width > 0) segmentWidthPx = it.width }
                        .heightIn(min = 40.dp)
                        .height(40.dp)
                        .pressBounce(interaction, scaleDown = 0.94f)
                        .testTag("mode_${mode.name.lowercase(Locale.US)}")
                        .clickable(
                            enabled = enabled,
                            interactionSource = interaction,
                            indication = null
                        ) { onSelectMode(mode) }
                        .padding(horizontal = 18.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
