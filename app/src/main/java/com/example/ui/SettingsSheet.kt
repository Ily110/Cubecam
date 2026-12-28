package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.CameraSettings
import com.example.data.CompositionGuide
import com.example.data.MotionBlurMode
import com.example.data.PreviewResolution
import com.example.data.SelfTimerOption
import com.example.data.VideoFps
import com.example.data.VideoResolution
import com.example.ui.theme.DividerSubtle
import com.example.ui.theme.FrostedGlassFillStrong
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.PureBlack
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Clean dark hardware Settings bottom sheet:
 * - Video Resolution (1080p / 720p)
 * - Video Frame Rate (24 / 30 / 60 fps)
 * - Video Bitrate (12 / 20 / 30 Mbps)
 * - Preview Resolution (720p / 540p)
 * - Composition Guides (Off / 3×3 Grid / 65:24 XPan)
 * - Self-Timer (Off / 3s / 10s)
 * - Mirror Front Camera
 * - Audio Recording
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    visible: Boolean,
    settings: CameraSettings,
    onDismiss: () -> Unit,
    onVideoResSelected: (VideoResolution) -> Unit,
    onVideoFpsSelected: (VideoFps) -> Unit,
    onBitrateSelected: (Int) -> Unit,
    onMotionBlurSelected: (MotionBlurMode) -> Unit,
    onPreviewResSelected: (PreviewResolution) -> Unit,
    onGuideSelected: (CompositionGuide) -> Unit,
    onSelfTimerSelected: (SelfTimerOption) -> Unit,
    onMirrorFrontToggled: (Boolean) -> Unit,
    onAudioToggled: (Boolean) -> Unit
) {
    if (!visible) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FrostedGlassFillStrong,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .align(Alignment.CenterHorizontally)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("settings_sheet")
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.settings_engine_note),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Video Resolution
            SettingRowLabel(stringResource(R.string.settings_video_res))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = VideoResolution.entries,
                selected = settings.videoResolution,
                labelOf = {
                    when (it) {
                        VideoResolution.P1080 -> stringResource(R.string.res_1080p)
                        VideoResolution.P720 -> stringResource(R.string.res_720p)
                    }
                },
                tagPrefix = "setting_vres_",
                onSelect = onVideoResSelected
            )

            SettingDivider()

            // Video Frame Rate
            SettingRowLabel(stringResource(R.string.settings_video_fps))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = VideoFps.entries,
                selected = settings.videoFps,
                labelOf = {
                    when (it) {
                        VideoFps.FPS_24 -> stringResource(R.string.fps_24)
                        VideoFps.FPS_30 -> stringResource(R.string.fps_30)
                        VideoFps.FPS_60 -> stringResource(R.string.fps_60)
                    }
                },
                tagPrefix = "setting_fps_",
                onSelect = onVideoFpsSelected
            )

            SettingDivider()

            // Video Bitrate
            SettingRowLabel(stringResource(R.string.settings_bitrate))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = listOf(12, 20, 30),
                selected = settings.videoBitrateMbps,
                labelOf = { stringResource(R.string.bitrate_format, it) },
                tagPrefix = "setting_bitrate_",
                onSelect = onBitrateSelected
            )

            SettingDivider()

            // Video Motion Blur
            SettingRowLabel(stringResource(R.string.settings_motion_blur))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = MotionBlurMode.entries,
                selected = settings.motionBlurMode,
                labelOf = {
                    when (it) {
                        MotionBlurMode.OFF -> stringResource(R.string.motion_blur_off)
                        MotionBlurMode.NATURAL -> stringResource(R.string.motion_blur_180)
                        MotionBlurMode.STRONG -> stringResource(R.string.motion_blur_strong)
                    }
                },
                tagPrefix = "setting_mblur_",
                onSelect = onMotionBlurSelected
            )

            SettingDivider()

            // Preview Resolution
            SettingRowLabel(stringResource(R.string.settings_preview_res))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = PreviewResolution.entries,
                selected = settings.previewResolution,
                labelOf = {
                    when (it) {
                        PreviewResolution.P720 -> stringResource(R.string.res_720p)
                        PreviewResolution.P540 -> stringResource(R.string.res_540p)
                    }
                },
                tagPrefix = "setting_res_",
                onSelect = onPreviewResSelected
            )

            SettingDivider()

            // Composition Guides
            SettingRowLabel(stringResource(R.string.settings_guides))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = CompositionGuide.entries,
                selected = settings.compositionGuide,
                labelOf = {
                    when (it) {
                        CompositionGuide.OFF -> stringResource(R.string.guide_off)
                        CompositionGuide.GRID_3X3 -> stringResource(R.string.guide_grid_3x3)
                        CompositionGuide.XPAN_65_24 -> stringResource(R.string.guide_xpan)
                    }
                },
                tagPrefix = "setting_guide_",
                onSelect = onGuideSelected
            )

            SettingDivider()

            // Self-Timer
            SettingRowLabel(stringResource(R.string.settings_self_timer))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = SelfTimerOption.entries,
                selected = settings.selfTimer,
                labelOf = {
                    when (it) {
                        SelfTimerOption.OFF -> stringResource(R.string.timer_off)
                        SelfTimerOption.S3 -> stringResource(R.string.timer_3s)
                        SelfTimerOption.S10 -> stringResource(R.string.timer_10s)
                    }
                },
                tagPrefix = "setting_timer_",
                onSelect = onSelfTimerSelected
            )

            SettingDivider()

            // Mirror Front Camera
            SettingRowLabel(stringResource(R.string.settings_mirror_front))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = listOf(true, false),
                selected = settings.mirrorFrontCamera,
                labelOf = { if (it) stringResource(R.string.option_on) else stringResource(R.string.option_off) },
                tagPrefix = "setting_mirror_",
                onSelect = onMirrorFrontToggled
            )

            SettingDivider()

            // Audio
            SettingRowLabel(stringResource(R.string.settings_audio))
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedOptionRow(
                options = listOf(true, false),
                selected = settings.audioEnabled,
                labelOf = { if (it) stringResource(R.string.option_on) else stringResource(R.string.option_off) },
                tagPrefix = "setting_audio_",
                onSelect = onAudioToggled
            )
        }
    }
}

@Composable
private fun SettingDivider() {
    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = DividerSubtle)
    Spacer(modifier = Modifier.height(16.dp))
}

@Composable
private fun SettingRowLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = TextSecondary
    )
}

@Composable
private fun <T> SegmentedOptionRow(
    options: List<T>,
    selected: T,
    labelOf: @Composable (T) -> String,
    tagPrefix: String,
    onSelect: (T) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val interaction = androidx.compose.runtime.remember(option) {
                androidx.compose.foundation.interaction.MutableInteractionSource()
            }
            val fillColor by androidx.compose.animation.animateColorAsState(
                targetValue = if (isSelected) OpticalAmber else Color(0x9E0E0E10),
                animationSpec = androidx.compose.animation.core.tween(160),
                label = "seg_fill"
            )
            val borderColor by androidx.compose.animation.animateColorAsState(
                targetValue = if (isSelected) OpticalAmber else Color(0x33FFFFFF),
                animationSpec = androidx.compose.animation.core.tween(160),
                label = "seg_border"
            )
            val textColor by androidx.compose.animation.animateColorAsState(
                targetValue = if (isSelected) PureBlack else TextPrimary,
                animationSpec = androidx.compose.animation.core.tween(160),
                label = "seg_text"
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .pressBounce(interaction, scaleDown = 0.94f)
                    .frostedGlass(
                        shape = RoundedCornerShape(12.dp),
                        fillColor = fillColor,
                        borderColor = borderColor
                    )
                    .testTag("$tagPrefix$option")
                    .clickable(
                        interactionSource = interaction,
                        indication = null
                    ) { onSelect(option) }
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = labelOf(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = textColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}
