package com.example.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import com.example.ui.theme.PureBlack
import com.example.ui.theme.RecordCrimson
import com.example.ui.theme.ShutterWhite
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Top-left frosted cluster: Smiley (Live LUT Drawer) + Gear (Minimal Settings) + status badges. */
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
        animationSpec = spring(stiffness = 380f),
        label = "top_icon_rot"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
    ) {
        // Frosted Smiley icon button -> Live LUT Drawer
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
                    .size(22.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }

        // Frosted Gear icon button right next to the smiley -> Settings Sheet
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
                    .size(21.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }

        // Compact camera flip button (hidden during recording)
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

        // Subtle AE Lock pill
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

        // Live recording timer pill
        if (isRecording) {
            val mins = recordingElapsedSec / 60L
            val secs = recordingElapsedSec % 60L
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .frostedGlass(
                        shape = RoundedCornerShape(50),
                        fillColor = Color(0xC91C1C1E),
                        borderColor = RecordCrimson.copy(alpha = 0.85f)
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("recording_timer_badge")
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(RecordCrimson)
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

/**
 * Grouped Manual Control Buttons (EV, WB, LUT Intensity) with seamless press-and-hold
 * semicircular tick-mark arc dial extending toward the viewfinder.
 */
@Composable
fun ManualControlsCluster(
    state: CameraUiState,
    isLandscape: Boolean,
    iconRotationDeg: Float,
    onOpenDial: (ManualDialType) -> Unit,
    onCloseDial: () -> Unit,
    onEvChange: (Float) -> Unit,
    onWbChange: (WhiteBalancePreset) -> Unit,
    onLutIntensityChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeDial = state.activeDial
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = spring(stiffness = 380f),
        label = "manual_rot"
    )

    val evNorm = ((state.evStops + 2.0f) / 4.0f).coerceIn(0f, 1f)
    val wbNorm = wbToNormalized(state.wbPreset)
    val lutNorm = state.lutIntensity.coerceIn(0f, 1f)

    val evLabel = formatEvLabel(state.evStops)
    val wbLabel = state.wbPreset.shortLabel
    val lutLabel = "${(state.lutIntensity * 100f).roundToInt()}%"

    val evDesc = stringResource(R.string.cd_manual_ev)
    val wbDesc = stringResource(R.string.cd_manual_wb)
    val lutDesc = stringResource(R.string.cd_manual_lut)

    val dialOverlay: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = activeDial != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            val dial = activeDial ?: return@AnimatedVisibility
            val (norm, readout, title) = when (dial) {
                ManualDialType.EV -> Triple(evNorm, "$evLabel EV", stringResource(R.string.dial_ev_label))
                ManualDialType.WB -> Triple(wbNorm, wbLabel, stringResource(R.string.dial_wb_label))
                ManualDialType.LUT -> Triple(lutNorm, lutLabel, stringResource(R.string.dial_lut_label))
            }
            SemicircularArcDial(
                dialType = dial,
                normalizedValue = norm,
                readoutText = readout,
                titleText = title,
                isLandscape = isLandscape
            )
        }
    }

    val buttonContent: @Composable (ManualDialType) -> Unit = { type ->
        val show = activeDial == null || activeDial == type
        if (show) {
            val label = when (type) {
                ManualDialType.EV -> evLabel
                ManualDialType.WB -> wbLabel
                ManualDialType.LUT -> lutLabel
            }
            val desc = when (type) {
                ManualDialType.EV -> evDesc
                ManualDialType.WB -> wbDesc
                ManualDialType.LUT -> lutDesc
            }
            ManualHoldButton(
                dialType = type,
                valueLabel = label,
                isActive = activeDial == type,
                isLandscape = isLandscape,
                iconRotationDeg = animatedRot,
                contentDesc = desc,
                onHoldStart = { onOpenDial(type) },
                onDragDelta = { delta ->
                    when (type) {
                        ManualDialType.EV -> onEvChange(state.evStops + delta * 4.0f)
                        ManualDialType.WB -> {
                            val nextNorm = (wbToNormalized(state.wbPreset) + delta * 1.4f).coerceIn(0f, 1f)
                            onWbChange(normalizedToWb(nextNorm))
                        }
                        ManualDialType.LUT -> onLutIntensityChange(state.lutIntensity + delta * 1.2f)
                    }
                },
                onHoldRelease = onCloseDial,
                onQuickTap = {
                    when (type) {
                        ManualDialType.EV -> onEvChange(0.0f) // quick tap resets EV to 0.0
                        ManualDialType.WB -> {
                            val entries = WhiteBalancePreset.entries
                            val next = entries[(entries.indexOf(state.wbPreset) + 1) % entries.size]
                            onWbChange(next)
                        }
                        ManualDialType.LUT -> {
                            val next = if (state.lutIntensity > 0.5f) 0.5f else 1.0f
                            onLutIntensityChange(next)
                        }
                    }
                }
            )
        }
    }

    if (isLandscape) {
        // Landscape: semicircular arc extends LEFTWARD directly beside the vertical manual column
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = modifier
        ) {
            dialOverlay()
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                buttonContent(ManualDialType.EV)
                buttonContent(ManualDialType.WB)
                buttonContent(ManualDialType.LUT)
            }
        }
    } else {
        // Portrait: semicircular arc extends UPWARD directly above the horizontal "sleeping" row
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = modifier
        ) {
            dialOverlay()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                buttonContent(ManualDialType.EV)
                buttonContent(ManualDialType.WB)
                buttonContent(ManualDialType.LUT)
            }
        }
    }
}

/**
 * Dual-purpose Shutter Button:
 * - Tap in Photo mode: instant LUT-graded JPEG still photo + shutter click + 80ms black blink.
 * - Hold (or tap in Video mode): records 1080p 30fps MP4 with live timer.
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
            .clip(CircleShape)
            .border(3.dp, ShutterWhite, CircleShape)
            .background(Color(0x551C1C1E))
            .testTag("shutter_button")
            .semantics { contentDescription = desc }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var holdTriggered = false
                    val holdJob = scope.launch {
                        delay(320L)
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
        val innerSize = if (isRecording) 30.dp else 58.dp
        val innerShape = if (isRecording) RoundedCornerShape(8.dp) else CircleShape
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(innerShape)
                .background(innerColor)
        )
    }
}

/** Circular frosted gallery preview button opening the last capture in the system gallery. */
@Composable
fun GalleryPreviewButton(
    thumbnail: Bitmap?,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = spring(stiffness = 380f),
        label = "gallery_rot"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(52.dp)
            .frostedGlass(shape = CircleShape, borderColor = Color(0x66FFFFFF))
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
                    .size(22.dp)
                    .graphicsLayer { rotationZ = animatedRot }
            )
        }
    }
}

/** Quick EIS On/Off frosted pill matching the bottom shutter bar. */
@Composable
fun EisTogglePill(
    eisEnabled: Boolean,
    iconRotationDeg: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedRot by animateFloatAsState(
        targetValue = iconRotationDeg,
        animationSpec = spring(stiffness = 380f),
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
                    .clip(CircleShape)
                    .background(if (eisEnabled) FocusGreen else TextMuted)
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

/** Compact Photo / Video mode switch pill so users can either hold shutter or switch modes. */
@Composable
fun ModeSwitchStrip(
    currentMode: CaptureMode,
    onSelectMode: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier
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
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(OpticalAmber.copy(alpha = 0.22f))
                        } else {
                            Modifier
                        }
                    )
                    .heightIn(min = 48.dp)
                    .testTag("mode_${mode.name.lowercase(Locale.US)}")
                    .clickable { onSelectMode(mode) }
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
