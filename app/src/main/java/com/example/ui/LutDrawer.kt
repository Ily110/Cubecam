package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.lut.LutPreset
import com.example.ui.theme.FrostedGlassFillStrong
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.RecordCrimson
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Compact horizontal frosted LUT drawer floating directly over the live viewfinder.
 * Lightweight text + accent color dot chips only (zero live video thumbnail overhead).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiveLutDrawer(
    visible: Boolean,
    presets: List<LutPreset>,
    activeLutId: String?,
    onImportClick: () -> Unit,
    onSelectNone: () -> Unit,
    onSelectPreset: (LutPreset) -> Unit,
    onLongPressPreset: (LutPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
        exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .frostedGlassElevated(shape = RoundedCornerShape(26.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .testTag("lut_drawer_bar")
        ) {
            // "+ Import .cube" button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .frostedGlass(
                        shape = RoundedCornerShape(50),
                        borderColor = OpticalAmber.copy(alpha = 0.7f)
                    )
                    .testTag("import_cube_button")
                    .combinedClickable(onClick = onImportClick)
                    .padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = OpticalAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.lut_import),
                    style = MaterialTheme.typography.labelLarge,
                    color = OpticalAmber,
                    maxLines = 1
                )
            }

            // "None" chip
            val isNoneSelected = activeLutId == null
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .then(
                        if (isNoneSelected) Modifier.frostedGlassActive(accentBorder = OpticalAmber)
                        else Modifier.frostedGlass()
                    )
                    .testTag("lut_chip_none")
                    .combinedClickable(onClick = onSelectNone)
                    .padding(horizontal = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Block,
                    contentDescription = null,
                    tint = if (isNoneSelected) OpticalAmber else TextSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.lut_none),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isNoneSelected) OpticalAmber else TextPrimary,
                    maxLines = 1
                )
            }

            // Saved LUT pills (lightweight text + color dot)
            for (preset in presets) {
                val selected = preset.id == activeLutId
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .then(
                            if (selected) Modifier.frostedGlassActive(accentBorder = OpticalAmber)
                            else Modifier.frostedGlass()
                        )
                        .testTag("lut_chip_${preset.id}")
                        .combinedClickable(
                            onClick = { onSelectPreset(preset) },
                            onLongClick = { onLongPressPreset(preset) }
                        )
                        .padding(horizontal = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(preset.accentArgb))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) OpticalAmber else TextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun DeleteLutConfirmDialog(
    preset: LutPreset?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (preset == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FrostedGlassFillStrong,
        title = {
            Text(
                text = stringResource(R.string.lut_delete_title),
                color = TextPrimary
            )
        },
        text = {
            Text(
                text = stringResource(R.string.lut_delete_message, preset.name),
                color = TextSecondary
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.action_remove),
                    color = RecordCrimson
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = TextPrimary
                )
            }
        }
    )
}
