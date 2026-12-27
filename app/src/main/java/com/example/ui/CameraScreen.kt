package com.example.ui

import android.content.Intent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.PureBlack
import kotlinx.coroutines.flow.collectLatest

/**
 * Main CubeCam full-bleed viewfinder screen:
 * - Portrait: Bottom shutter bar + horizontal "sleeping" manual row directly above it.
 * - Landscape: Vertical right-edge shutter bar + vertical manual column directly to its left.
 * - OpenGL ES 3.0 SurfaceView fixed at 720p (or 540p) for ultra-low Mali-G52 MP1 latency.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Zero-permission .cube document picker via Storage Access Framework (OpenDocument)
    val cubePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { viewModel.importCubeFile(it) } }
    )

    LaunchedEffect(Unit) {
        viewModel.toasts.collectLatest { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val openGallery: () -> Unit = {
        val uri = state.lastMediaUri
        val intent = if (uri != null) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, if (uri.toString().contains("video")) "video/*" else "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_VIEW).apply {
                type = "image/*"
            }
        }
        runCatching { context.startActivity(intent) }
    }

    val previewRes = state.settings.previewResolution

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(PureBlack)
    ) {
        val isLandscape = maxWidth > maxHeight

        // 1. Live OpenGL ES 3.0 SurfaceView viewfinder (720p or 540p buffer size!)
        key(previewRes) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.setFixedSize(previewRes.width, previewRes.height)
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                viewModel.onPreviewSurfaceReady(
                                    holder.surface,
                                    previewRes.width,
                                    previewRes.height
                                )
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int
                            ) {
                                viewModel.onPreviewSurfaceSizeChanged(previewRes.width, previewRes.height)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                viewModel.onPreviewSurfaceDestroyed()
                            }
                        })
                    }
                },
                update = { sv ->
                    sv.holder.setFixedSize(previewRes.width, previewRes.height)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("camera_preview_surface")
            )
        }

        // 2. Tap-to-Focus-Only (FLAG_AF) gesture plane over preview
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val normX = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val normY = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                        viewModel.onPreviewTap(normX, normY)
                    }
                }
        )

        // 3. Composition Guides Overlay (Off / 3x3 Grid / 65:24 XPan Letterbox Bars)
        CompositionGuidesOverlay(guide = state.settings.compositionGuide)

        // 4. Focus-Only Optical Ring Overlay with quick unlock tap
        FocusRingOverlay(
            focusPoint = state.focusPoint,
            onUnlockTap = { viewModel.unlockFocus() }
        )

        // 5. Top-Left Smiley (Live LUT Drawer) + Gear (Settings) + Horizontal LUT Drawer
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            TopControlCluster(
                isLutDrawerOpen = state.isLutDrawerOpen,
                hasActiveLut = state.settings.activeLutId != null,
                aeLocked = state.aeLocked,
                isRecording = state.isRecording,
                recordingElapsedSec = state.recordingElapsedSec,
                iconRotationDeg = state.sensorRotationDeg,
                onSmileyClick = { viewModel.toggleLutDrawer() },
                onSettingsClick = { viewModel.openSettings() },
                onSwitchCameraClick = { viewModel.switchCamera() }
            )

            LiveLutDrawer(
                visible = state.isLutDrawerOpen,
                presets = state.lutPresets,
                activeLutId = state.settings.activeLutId,
                onImportClick = {
                    cubePickerLauncher.launch(arrayOf("*/*"))
                },
                onSelectNone = { viewModel.selectNoneLut() },
                onSelectPreset = { viewModel.selectLutPreset(it) },
                onLongPressPreset = { viewModel.requestDeleteLut(it) }
            )
        }

        // 6. Responsive Portrait & Landscape Shutter Bar + Grouped Manual Controls
        if (isLandscape) {
            // LANDSCAPE: Shutter bar anchored vertically on RIGHT edge;
            // Manual control buttons in a vertical column directly to its LEFT.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .safeDrawingPadding()
                    .padding(end = 16.dp, top = 16.dp, bottom = 16.dp)
            ) {
                ManualControlsCluster(
                    state = state,
                    isLandscape = true,
                    iconRotationDeg = state.sensorRotationDeg,
                    onOpenDial = { viewModel.openDial(it) },
                    onCloseDial = { viewModel.closeDial() },
                    onEvChange = { viewModel.setEvStops(it) },
                    onWbChange = { viewModel.setWhiteBalance(it) },
                    onLutIntensityChange = { viewModel.setLutIntensity(it) }
                )

                // Vertical right-edge shutter bar
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(vertical = 12.dp)
                        .testTag("shutter_bar_landscape")
                ) {
                    EisTogglePill(
                        eisEnabled = state.settings.eisEnabled,
                        iconRotationDeg = state.sensorRotationDeg,
                        onClick = { viewModel.toggleEis() }
                    )

                    DualPurposeShutterButton(
                        captureMode = state.captureMode,
                        isRecording = state.isRecording,
                        onTap = { viewModel.onShutterTap() },
                        onHoldStart = { viewModel.onShutterLongPressStart() },
                        onHoldEnd = { viewModel.onShutterLongPressEnd() }
                    )

                    GalleryPreviewButton(
                        thumbnail = state.lastMediaThumb,
                        iconRotationDeg = state.sensorRotationDeg,
                        onClick = openGallery
                    )
                }
            }
        } else {
            // PORTRAIT: Horizontal "sleeping" manual row directly ABOVE the bottom shutter bar
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                ManualControlsCluster(
                    state = state,
                    isLandscape = false,
                    iconRotationDeg = state.sensorRotationDeg,
                    onOpenDial = { viewModel.openDial(it) },
                    onCloseDial = { viewModel.closeDial() },
                    onEvChange = { viewModel.setEvStops(it) },
                    onWbChange = { viewModel.setWhiteBalance(it) },
                    onLutIntensityChange = { viewModel.setLutIntensity(it) }
                )

                // Compact Photo / Video mode switch pill
                if (state.activeDial == null && !state.isRecording) {
                    ModeSwitchStrip(
                        currentMode = state.captureMode,
                        onSelectMode = { viewModel.setCaptureMode(it) }
                    )
                }

                // Bottom shutter bar: Gallery (left), Shutter (center), EIS pill (right)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .testTag("shutter_bar_portrait")
                ) {
                    GalleryPreviewButton(
                        thumbnail = state.lastMediaThumb,
                        iconRotationDeg = state.sensorRotationDeg,
                        onClick = openGallery
                    )

                    DualPurposeShutterButton(
                        captureMode = state.captureMode,
                        isRecording = state.isRecording,
                        onTap = { viewModel.onShutterTap() },
                        onHoldStart = { viewModel.onShutterLongPressStart() },
                        onHoldEnd = { viewModel.onShutterLongPressEnd() }
                    )

                    Box(
                        contentAlignment = Alignment.CenterEnd,
                        modifier = Modifier.widthIn(min = 68.dp)
                    ) {
                        EisTogglePill(
                            eisEnabled = state.settings.eisEnabled,
                            iconRotationDeg = state.sensorRotationDeg,
                            onClick = { viewModel.toggleEis() }
                        )
                    }
                }
            }
        }

        // 6b. Subtle camera unavailable / reconnect pill (only shown on persistent HAL error)
        val camError = state.cameraError
        if (camError != null && !state.isRecording) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .frostedGlassElevated()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("camera_error_banner")
            ) {
                androidx.compose.material3.Text(
                    text = camError,
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = com.example.ui.theme.TextPrimary
                )
                androidx.compose.material3.TextButton(
                    onClick = { viewModel.retryOpenCamera() }
                ) {
                    androidx.compose.material3.Text(
                        text = "Retry",
                        color = com.example.ui.theme.OpticalAmber
                    )
                }
            }
        }

        // 7. Crisp 80ms black shutter blink flash overlay
        if (state.isShutterBlinkVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack)
            )
        }

        // 8. Minimal Settings Bottom Sheet
        SettingsBottomSheet(
            visible = state.isSettingsOpen,
            settings = state.settings,
            onDismiss = { viewModel.closeSettings() },
            onBitrateSelected = { viewModel.setVideoBitrate(it) },
            onPreviewResSelected = { viewModel.setPreviewResolution(it) },
            onGuideSelected = { viewModel.setCompositionGuide(it) },
            onAudioToggled = { enabled ->
                if (enabled && !hasAudioPermission) {
                    onRequestAudioPermission()
                }
                viewModel.setAudioEnabled(enabled)
            }
        )

        // 9. Custom LUT deletion confirmation dialog
        DeleteLutConfirmDialog(
            preset = state.pendingDeleteLut,
            onConfirm = { viewModel.confirmDeleteLut() },
            onDismiss = { viewModel.dismissDeleteLut() }
        )
    }
}
