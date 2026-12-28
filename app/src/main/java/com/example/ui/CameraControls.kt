package com.example.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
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
 * Clean, zero-lag top control cluster: Smiley (Live LUT Drawer), Settings gear, Flip camera,
 * plus crisp hardware AE / REC status pills.
 */
@Composable
fun TopControlCluster(
    isLutDrawerOpen: Boolean,
    hasActiveLut: Boolean,
    aeLocked: Boolean,
    isRecording: Boolean,
    recordingElapsedSec: Long,
    iconRotationDeg: Float,
    onSmileyClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSwitchCameraClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = tween(durationMillis = 160),
        label = "top_icon_rot"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
    ) {
        IconButton(
            onClick = onSmileyClick,
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (isLutDrawerOpen || hasActiveLut) {
                        Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
                    } else {
                        Modifier.frostedGlass(shape = CircleShape)
                    }
                )
                .testTag("smiley_lut_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.SentimentSatisfiedAlt,
                contentDescription = stringResource(R.string.cd_open_lut_drawer),
                tint = if (isLutDrawerOpen || hasActiveLut) OpticalAmber else TextPrimary,
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier
                .size(48.dp)
                .frostedGlass(shape = CircleShape)
                .testTag("settings_gear_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = stringResource(R.string.cd_open_settings),
                tint = TextPrimary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }

        if (!isRecording) {
            IconButton(
                onClick = onSwitchCameraClick,
                modifier = Modifier
                    .size(48.dp)
                    .frostedGlass(shape = CircleShape)
                    .testTag("switch_camera_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cameraswitch,
                    contentDescription = stringResource(R.string.cd_switch_camera),
                    tint = TextPrimary,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = animatedRot }
                )
            }
        }

        if (aeLocked && !isRecording) {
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

        if (isRecording) {
            val mins = recordingElapsedSec / 60L
            val secs = recordingElapsedSec % 60L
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

/** Crisp circular hardware zoom button ("1×" / "2×" / "3×"). */
@Composable
fun ZoomCircleButton(
    zoomRatio: Float,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = tween(durationMillis = 160),
        label = "zoom_rot"
    )
    val label = if (abs(zoomRatio - zoomRatio.roundToInt()) < 0.05f) {
        "${zoomRatio.roundToInt()}×"
    } else {
        String.format(Locale.US, "%.1f×", zoomRatio)
    }
    val isZoomed = zoomRatio > 1.05f

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(48.dp)
            .then(
                if (isZoomed) Modifier.frostedGlassActive(shape = CircleShape, accentBorder = OpticalAmber)
                else Modifier.frostedGlass(shape = CircleShape)
            )
            .testTag("zoom_cycle_button")
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isZoomed) OpticalAmber else TextPrimary,
            modifier = Modifier.graphicsLayer { rotationZ = animatedRot }
        )
    }
}

/**
 * Clean circular manual parameter buttons (EV, WB, LUT).
 * Tap once to open the full-screen-width HemisphereArcDial above (Portrait) or left (Landscape).
 */
@Composable
fun ManualButtonsStrip(
    evStops: Float,
    wbPreset: WhiteBalancePreset,
    lutIntensity: Float,
    activeDial: ManualDialType?,
    isLandscape: Boolean,
    iconRotationDeg: Float,
    onToggleDial: (ManualDialType) -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = tween(durationMillis = 160),
        label = "manual_rot"
    )

    val evLabel = formatEvLabel(evStops)
    val wbLabel = when (wbPreset) {
        WhiteBalancePreset.AUTO -> "AUTO"
        else -> "${wbPreset.kelvin / 100}K"
            .replace("32K", "3.2K")
            .replace("55K", "5.5K")
            .replace("65K", "6.5K")
            .replace("75K", "7.5K")
    }
    val lutLabel = "${(lutIntensity * 100f).roundToInt()}%"

    val evDesc = stringResource(R.string.cd_manual_ev)
    val wbDesc = stringResource(R.string.cd_manual_wb)
    val lutDesc = stringResource(R.string.cd_manual_lut)

    val content: @Composable () -> Unit = {
        CircularManualButton(
            dialType = ManualDialType.EV,
            valueLabel = evLabel,
            shortTitle = "EV",
            isActive = activeDial == ManualDialType.EV,
            isDimmed = activeDial != null && activeDial != ManualDialType.EV,
            iconRotationDeg = animatedRot,
            contentDesc = evDesc,
            onClick = { onToggleDial(ManualDialType.EV) }
        )
        CircularManualButton(
            dialType = ManualDialType.WB,
            valueLabel = wbLabel,
            shortTitle = "WB",
            isActive = activeDial == ManualDialType.WB,
            isDimmed = activeDial != null && activeDial != ManualDialType.WB,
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
            iconRotationDeg = animatedRot,
            contentDesc = lutDesc,
            onClick = { onToggleDial(ManualDialType.LUT) }
        )
    }

    if (isLandscape) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
        ) {
            content()
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = modifier
        ) {
            content()
        }
    }
}

/**
 * Tactile hardware dual-purpose shutter button:
 * - Tap in Photo mode: instant LUT-graded JPEG still photo + shutter click + 80ms blink.
 * - Hold (or tap in Video mode): records 1080p 30fps MP4 (or native 65:24 XPan!).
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
        targetValue = if (isPressed) 0.91f else 1.0f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 750f),
        label = "shutter_scale"
    )

    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val currentRecording by rememberUpdatedState(isRecording)
    val desc = if (isRecording) stringResource(R.string.cd_shutter_stop)
    else stringResource(R.string.cd_shutter_photo)

    val innerColor = when {
        isRecording -> RecordCrimson
        captureMode == CaptureMode.VIDEO -> RecordCrimson
        else -> ShutterWhite
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(76.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(Color(0x660A0A0C), CircleShape)
            .border(3.dp, ShutterWhite, CircleShape)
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
        val innerSize by animateFloatAsState(
            targetValue = if (isRecording) 30f else 58f,
            animationSpec = tween(durationMillis = 150),
            label = "shutter_inner_size"
        )
        val innerCorner by animateFloatAsState(
            targetValue = if (isRecording) 8f else 29f,
            animationSpec = tween(durationMillis = 150),
            label = "shutter_inner_corner"
        )
        Box(
            modifier = Modifier
                .size(innerSize.dp)
                .background(innerColor, RoundedCornerShape(innerCorner.dp))
        )
    }
}

/** Circular gallery thumbnail button opening the last capture. */
@Composable
fun GalleryPreviewButton(
    thumbnail: Bitmap?,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = tween(durationMillis = 160),
        label = "gallery_rot"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(50.dp)
            .frostedGlass(shape = CircleShape, borderColor = Color(0x52FFFFFF))
            .testTag("gallery_preview_button")
            .semantics { contentDescription = "Open last capture in gallery" }
            .clickable(onClick = onClick)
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
                imageVector = Icons.Rounded.PhotoLibrary,
                contentDescription = stringResource(R.string.cd_gallery_preview),
                tint = TextSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }
    }
}

/** Minimal EIS toggle pill. */
@Composable
fun EisTogglePill(
    eisEnabled: Boolean,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = tween(durationMillis = 160),
        label = "eis_rot"
    )
    val shape = RoundedCornerShape(50)
    val desc = stringResource(R.string.cd_eis_toggle)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(
                if (eisEnabled) {
                    Modifier.frostedGlassActive(shape = shape, accentBorder = FocusGreen.copy(alpha = 0.85f))
                } else {
                    Modifier.frostedGlass(shape = shape)
                }
            )
            .testTag("eis_toggle_pill")
            .semantics { contentDescription = desc }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.graphicsLayer { rotationZ = animatedRot }
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(if (eisEnabled) FocusGreen else TextMuted, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.eis_label),
                style = MaterialTheme.typography.labelSmall,
                color = if (eisEnabled) TextPrimary else TextMuted
            )
        }
    }
}

/** Minimal Photo / Video mode switch strip. */
@Composable
fun ModeSwitchStrip(
    currentMode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .frostedGlass(shape = RoundedCornerShape(50))
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        CaptureMode.entries.forEach { mode ->
            val selected = mode == currentMode
            val label = if (mode == CaptureMode.PHOTO) stringResource(R.string.mode_photo)
            else stringResource(R.string.mode_video)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .then(
                        if (selected) {
                            Modifier.background(OpticalAmber.copy(alpha = 0.2f), RoundedCornerShape(50))
                        } else {
                            Modifier
                        }
                    )
                    .heightIn(min = 48.dp)
                    .testTag("mode_${mode.name.lowercase(Locale.US)}")
                    .clickable(enabled = enabled) { onSelectMode(mode) }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) OpticalAmber else TextSecondary
                )
            }
        }
    }
}
