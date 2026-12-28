package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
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
 * Smooth GPU-backed expand/scale reveal + tactile pressBounce on every chip.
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
        enter = fadeIn(tween(150)) +
            expandHorizontally(
                expandFrom = Alignment.Start,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 480f)
            ) +
            scaleIn(
                initialScale = 0.94f,
                transformOrigin = TransformOrigin(0f, 0.5f),
                animationSpec = tween(160)
            ),
        exit = fadeOut(tween(120)) +
            shrinkHorizontally(
                shrinkTowards = Alignment.Start,
                animationSpec = tween(140)
            ) +
            scaleOut(
                targetScale = 0.96f,
                transformOrigin = TransformOrigin(0f, 0.5f),
                animationSpec = tween(120)
            ),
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
            val importInteraction = remember { MutableInteractionSource() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .pressBounce(importInteraction, scaleDown = 0.92f)
                    .frostedGlass(
                        shape = RoundedCornerShape(50),
                        borderColor = OpticalAmber.copy(alpha = 0.7f)
                    )
                    .testTag("import_cube_button")
                    .combinedClickable(
                        interactionSource = importInteraction,
                        indication = null,
                        onClick = onImportClick
                    )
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
            val noneInteraction = remember { MutableInteractionSource() }
            val noneTextColor by animateColorAsState(
                targetValue = if (isNoneSelected) OpticalAmber else TextPrimary,
                animationSpec = tween(150),
                label = "lut_none_text"
            )
            val noneIconColor by animateColorAsState(
                targetValue = if (isNoneSelected) OpticalAmber else TextSecondary,
                animationSpec = tween(150),
                label = "lut_none_icon"
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .pressBounce(noneInteraction, scaleDown = 0.92f)
                    .then(
                        if (isNoneSelected) Modifier.frostedGlassActive(accentBorder = OpticalAmber)
                        else Modifier.frostedGlass()
                    )
                    .testTag("lut_chip_none")
                    .combinedClickable(
                        interactionSource = noneInteraction,
                        indication = null,
                        onClick = onSelectNone
                    )
                    .padding(horizontal = 12.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_block),
                    contentDescription = null,
                    tint = noneIconColor,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = stringResource(R.string.lut_none),
                    style = MaterialTheme.typography.labelLarge,
                    color = noneTextColor,
                    maxLines = 1
                )
            }

            // Saved LUT pills (lightweight text + color dot)
            for (preset in presets) {
                val selected = preset.id == activeLutId
                val chipInteraction = remember(preset.id) { MutableInteractionSource() }
                val chipTextColor by animateColorAsState(
                    targetValue = if (selected) OpticalAmber else TextPrimary,
                    animationSpec = tween(150),
                    label = "lut_chip_text"
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .pressBounce(chipInteraction, scaleDown = 0.92f)
                        .then(
                            if (selected) Modifier.frostedGlassActive(accentBorder = OpticalAmber)
                            else Modifier.frostedGlass()
                        )
                        .testTag("lut_chip_${preset.id}")
                        .combinedClickable(
                            interactionSource = chipInteraction,
                            indication = null,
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
                        color = chipTextColor,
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
