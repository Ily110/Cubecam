package com.example.ui

import android.content.Intent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.PureBlack
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Main CubeCam full-bleed viewfinder screen tuned for silky smooth Exynos 850 performance:
 * - Zero-stretch SurfaceView matching exact screen aspect & orientation (no resize flicker).
 * - Tap circular EV/WB/LUT button once -> full-width HemisphereArcDial opens directly above
 *   (Portrait) or left (Landscape); touch & drag anywhere on the hemisphere; release to fade out.
 * - Real hardware Camera2 EV compensation (no fake shader darkening!).
 * - XPan matte bars stay locked to the phone's physical long edges (vertical in Portrait,
 *   horizontal top/bottom in Landscape).
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current

    val cubePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { viewModel.importCubeFile(it) } }
    )

    LaunchedEffect(Unit) {
        viewModel.toasts.collectLatest { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val openGallery: () -> Unit = remember(state.lastMediaUri) {
        {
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
    }

    val previewRes = state.settings.previewResolution
    val currentZoomRef by rememberUpdatedState(state.zoomRatio)
    val minZoomRef by rememberUpdatedState(state.minZoomRatio)
    val maxZoomRef by rememberUpdatedState(state.maxZoomRatio)

    // Track last active dial so the hemisphere renders cleanly during fadeOut animation
    var lastDialType by remember { mutableStateOf(ManualDialType.EV) }
    if (state.activeDial != null) {
        lastDialType = state.activeDial!!
    }

    val auxControlsAlpha by animateFloatAsState(
        targetValue = if (state.activeDial == null) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "aux_controls_alpha"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(PureBlack)
    ) {
        val isLandscape = maxWidth > maxHeight
        val viewWpx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewHpx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        val shortTarget = minOf(previewRes.width, previewRes.height).toFloat()
        val bufW: Int
        val bufH: Int
        if (isLandscape) {
            val scale = shortTarget / viewHpx
            bufH = shortTarget.roundToInt().coerceAtLeast(2)
            bufW = (((viewWpx * scale).roundToInt() / 2) * 2).coerceAtLeast(2)
        } else {
            val scale = shortTarget / viewWpx
            bufW = shortTarget.roundToInt().coerceAtLeast(2)
            bufH = (((viewHpx * scale).roundToInt() / 2) * 2).coerceAtLeast(2)
        }

        // 1. Live OpenGL ES 3.0 SurfaceView viewfinder (orientation-matched aspect, zero resize flicker)
        key(previewRes) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        val sizeKey = bufW * 100000 + bufH
                        tag = sizeKey
                        holder.setFixedSize(bufW, bufH)
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                viewModel.onPreviewSurfaceReady(holder.surface, bufW, bufH)
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int
                            ) {
                                viewModel.onPreviewSurfaceSizeChanged(width, height)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                viewModel.onPreviewSurfaceDestroyed()
                            }
                        })
                    }
                },
                update = { sv ->
                    val sizeKey = bufW * 100000 + bufH
                    if (sv.tag != sizeKey) {
                        sv.tag = sizeKey
                        sv.holder.setFixedSize(bufW, bufH)
                        viewModel.onPreviewSurfaceSizeChanged(bufW, bufH)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("camera_preview_surface")
            )
        }

        // 2. Gesture plane: single-tap -> close open dial/drawer or AF-only lock; pinch -> hardware zoom
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        var zoomed = false
                        var movedTooFar = false
                        var lastZoom = currentZoomRef

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                if (!zoomed && !movedTooFar) {
                                    val nx = (downPos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    val ny = (downPos.y / size.height.toFloat()).coerceIn(0f, 1f)
                                    viewModel.onPreviewTap(nx, ny)
                                }
                                break
                            }

                            if (pressed.size >= 2) {
                                val zoomFactor = event.calculateZoom()
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                if (centroidSize > 0f && abs(zoomFactor - 1f) > 0.005f) {
                                    zoomed = true
                                    lastZoom = (lastZoom * zoomFactor)
                                        .coerceIn(minZoomRef, maxZoomRef)
                                    viewModel.setZoomRatio(lastZoom)
                                    event.changes.forEach { it.consume() }
                                }
                            } else {
                                val dist = (pressed.first().position - downPos).getDistance()
                                if (dist > 22f) movedTooFar = true
                            }
                        }
                    }
                }
        )

        // 3. Composition Guides (XPan matte bars locked to physical long edges: vertical in Portrait!)
        key(state.settings.compositionGuide, isLandscape) {
            CompositionGuidesOverlay(guide = state.settings.compositionGuide)
        }

        // 3b. Zero-lag Horizon Spirit Level
        HorizonLevelOverlay(
            tiltDegrees = state.horizonTiltDeg,
            visible = state.settings.levelGaugeEnabled && state.activeDial == null
        )

        // 4. Focus-Only Optical Reticle
        FocusRingOverlay(
            focusPoint = state.focusPoint,
            onUnlockTap = { viewModel.unlockFocus() }
        )

        // 4b. Top-Right Minimal Spec Readout (e.g. "1080P · 30FPS")
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 18.dp)
                .frostedGlass()
                .padding(horizontal = 10.dp, vertical = 5.dp)
                .testTag("video_spec_badge")
        ) {
            val resTag = state.settings.videoResolution.label.uppercase()
            val fpsTag = "${state.actualVideoFps}FPS"
            val timerTag = if (state.settings.selfTimer.seconds > 0) " · ${state.settings.selfTimer.label.uppercase()}" else ""
            Text(
                text = "$resTag · $fpsTag$timerTag",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
        }

        // 5. Top-Left Minimal Control Cluster + Live LUT Drawer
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
                onImportClick = { cubePickerLauncher.launch(arrayOf("*/*")) },
                onSelectNone = { viewModel.selectNoneLut() },
                onSelectPreset = { viewModel.selectLutPreset(it) },
                onLongPressPreset = { viewModel.requestDeleteLut(it) }
            )
        }

        // 6. Full-Width Interactive Hemisphere Dial (opens on single button tap, fades out on lift!)
        val evSpan = (state.maxEvStops - state.minEvStops).coerceAtLeast(0.1f)
        val evNorm = ((state.evStops - state.minEvStops) / evSpan).coerceIn(0f, 1f)
        val wbNorm = wbToNormalized(state.wbPreset)
        val lutNorm = state.lutIntensity.coerceIn(0f, 1f)

        val dialAlign = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
        val dialPositionMod = if (isLandscape) {
            Modifier
                .safeDrawingPadding()
                .padding(end = 164.dp)
        } else {
            Modifier
                .navigationBarsPadding()
                .padding(bottom = if (state.isRecording) 162.dp else 224.dp)
        }

        Box(
            modifier = Modifier
                .align(dialAlign)
                .then(dialPositionMod)
                .zIndex(4f)
        ) {
            AnimatedVisibility(
                visible = state.activeDial != null,
                enter = fadeIn(animationSpec = tween(durationMillis = 140)),
                exit = fadeOut(animationSpec = tween(durationMillis = 220))
            ) {
                val dial = state.activeDial ?: lastDialType
                val (norm, readout, title) = when (dial) {
                    ManualDialType.EV -> Triple(
                        evNorm,
                        "${formatEvLabel(state.evStops)} EV",
                        stringResource(R.string.dial_ev_label)
                    )
                    ManualDialType.WB -> Triple(
                        wbNorm,
                        state.wbPreset.shortLabel,
                        stringResource(R.string.dial_wb_label)
                    )
                    ManualDialType.LUT -> Triple(
                        lutNorm,
                        "${(state.lutIntensity * 100f).roundToInt()}%",
                        stringResource(R.string.dial_lut_label)
                    )
                }
                HemisphereArcDial(
                    dialType = dial,
                    normalizedValue = norm,
                    readoutText = readout,
                    titleText = title,
                    isLandscape = isLandscape,
                    onDragStart = { viewModel.onDialDragStarted() },
                    onNormalizedChange = { nextNorm ->
                        when (dial) {
                            ManualDialType.EV -> viewModel.setEvStops(state.minEvStops + nextNorm * evSpan)
                            ManualDialType.WB -> viewModel.setWhiteBalance(normalizedToWb(nextNorm))
                            ManualDialType.LUT -> viewModel.setLutIntensity(nextNorm)
                        }
                    },
                    onDragEnd = { viewModel.onDialDragFinished() }
                )
            }
        }

        // 7. Responsive Portrait Bottom Deck / Landscape Right-Edge Deck
        if (isLandscape) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .safeDrawingPadding()
                    .padding(end = 16.dp, top = 16.dp, bottom = 16.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ZoomCircleButton(
                        zoomRatio = state.zoomRatio,
                        iconRotationDeg = state.sensorRotationDeg,
                        enabled = state.activeDial == null,
                        onClick = { viewModel.cycleQuickZoom() },
                        modifier = Modifier.graphicsLayer { alpha = auxControlsAlpha }
                    )
                    ManualButtonsStrip(
                        evStops = state.evStops,
                        wbPreset = state.wbPreset,
                        lutIntensity = state.lutIntensity,
                        activeDial = state.activeDial,
                        isLandscape = true,
                        iconRotationDeg = state.sensorRotationDeg,
                        onToggleDial = { viewModel.toggleDial(it) }
                    )
                }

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
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                ZoomCircleButton(
                    zoomRatio = state.zoomRatio,
                    iconRotationDeg = state.sensorRotationDeg,
                    enabled = state.activeDial == null,
                    onClick = { viewModel.cycleQuickZoom() },
                    modifier = Modifier.graphicsLayer { alpha = auxControlsAlpha }
                )

                ManualButtonsStrip(
                    evStops = state.evStops,
                    wbPreset = state.wbPreset,
                    lutIntensity = state.lutIntensity,
                    activeDial = state.activeDial,
                    isLandscape = false,
                    iconRotationDeg = state.sensorRotationDeg,
                    onToggleDial = { viewModel.toggleDial(it) }
                )

                if (!state.isRecording) {
                    ModeSwitchStrip(
                        currentMode = state.captureMode,
                        enabled = state.activeDial == null,
                        onSelectMode = { viewModel.setCaptureMode(it) },
                        modifier = Modifier.graphicsLayer { alpha = auxControlsAlpha }
                    )
                }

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

        // 8. Subtle camera reconnect banner (only shown on persistent HAL error)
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
                Text(
                    text = camError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
                TextButton(onClick = { viewModel.retryOpenCamera() }) {
                    Text(text = "Retry", color = OpticalAmber)
                }
            }
        }

        // 8b. Crisp center self-timer countdown display
        if (state.countdownSec > 0) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .frostedGlassElevated()
                    .padding(horizontal = 28.dp, vertical = 14.dp)
                    .testTag("self_timer_countdown")
            ) {
                Text(
                    text = state.countdownSec.toString(),
                    style = MaterialTheme.typography.displaySmall,
                    color = OpticalAmber
                )
            }
        }

        // 9. Crisp 80ms black shutter blink flash overlay
        if (state.isShutterBlinkVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PureBlack)
            )
        }

        // 10. Settings Bottom Sheet
        SettingsBottomSheet(
            visible = state.isSettingsOpen,
            settings = state.settings,
            onDismiss = { viewModel.closeSettings() },
            onVideoResSelected = { viewModel.setVideoResolution(it) },
            onVideoFpsSelected = { viewModel.setVideoFps(it) },
            onBitrateSelected = { viewModel.setVideoBitrate(it) },
            onPreviewResSelected = { viewModel.setPreviewResolution(it) },
            onGuideSelected = { viewModel.setCompositionGuide(it) },
            onXpanStampToggled = { viewModel.setXpanStampEnabled(it) },
            onLevelGaugeToggled = { viewModel.setLevelGaugeEnabled(it) },
            onSelfTimerSelected = { viewModel.setSelfTimer(it) },
            onMirrorFrontToggled = { viewModel.setMirrorFrontCamera(it) },
            onAudioToggled = { enabled ->
                if (enabled && !hasAudioPermission) {
                    onRequestAudioPermission()
                }
                viewModel.setAudioEnabled(enabled)
            }
        )

        // 11. Custom LUT deletion confirmation dialog
        DeleteLutConfirmDialog(
            preset = state.pendingDeleteLut,
            onConfirm = { viewModel.confirmDeleteLut() },
            onDismiss = { viewModel.dismissDeleteLut() }
        )
    }
}
