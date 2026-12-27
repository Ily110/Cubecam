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
import com.example.data.PreviewResolution
import com.example.ui.theme.DividerSubtle
import com.example.ui.theme.FrostedGlassFillStrong
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.PureBlack
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Minimal frosted bottom sheet exposing only essential controls:
 * - Video Bitrate (12 / 20 / 30 Mbps)
 * - Preview Resolution (720p / 540p)
 * - Composition Guides (Off / 3×3 Grid / 65:24 XPan Bars)
 * - Audio (On / Off)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    visible: Boolean,
    settings: CameraSettings,
    onDismiss: () -> Unit,
    onBitrateSelected: (Int) -> Unit,
    onPreviewResSelected: (PreviewResolution) -> Unit,
    onGuideSelected: (CompositionGuide) -> Unit,
    onAudioToggled: (Boolean) -> Unit
) {
    if (!visible) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = FrostedGlassFillStrong,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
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

            Spacer(modifier = Modifier.height(20.dp))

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

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(modifier = Modifier.height(18.dp))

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

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(modifier = Modifier.height(18.dp))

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

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(color = DividerSubtle)
            Spacer(modifier = Modifier.height(18.dp))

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
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .then(
                        if (isSelected) {
                            Modifier.frostedGlass(
                                shape = RoundedCornerShape(14.dp),
                                fillColor = OpticalAmber,
                                borderColor = OpticalAmber,
                                highlightEnabled = false
                            )
                        } else {
                            Modifier.frostedGlass(shape = RoundedCornerShape(14.dp))
                        }
                    )
                    .testTag("$tagPrefix$option")
                    .clickable { onSelect(option) }
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = labelOf(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) PureBlack else TextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}
