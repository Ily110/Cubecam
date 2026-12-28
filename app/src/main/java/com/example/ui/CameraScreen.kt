package com.example.ui

import android.content.Intent
import android.graphics.Bitmap
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.graphics.TransformOrigin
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
import com.example.data.FlashMode
import com.example.data.PreviewResolution
import com.example.data.WhiteBalancePreset
import com.example.ui.theme.OpticalAmber
import com.example.ui.theme.PureBlack
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Main CubeCam full-bleed viewfinder screen tuned for silky smooth Exynos 850 performance:
 * - Completely isolated SurfaceView, LiveHistogramIsolated, TopControlCluster, ZoomButton,
 *   ManualButtons, GalleryButton, and EisToggle so histogram updates, timer ticks, zoom pinches,
 *   and device rotation NEVER trigger full-screen CameraScreen recompositions.
 * - Clean, quiet rangefinder layout with unified top-left capsule and integrated top-right histogram.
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
    val minZoomRef by rememberUpdatedState(state.minZoomRatio)
    val maxZoomRef by rememberUpdatedState(state.maxZoomRatio)

    var lastDialType by remember { mutableStateOf(ManualDialType.EV) }
    if (state.activeDial != null) {
        lastDialType = state.activeDial!!
    }

    val auxControlsAlpha by animateFloatAsState(
        targetValue = if (state.activeDial == null) 1f else 0f,
        animationSpec = tween(durationMillis = 110),
        label = "aux_controls_alpha"
    )
    val auxControlsScale by animateFloatAsState(
        targetValue = if (state.activeDial == null) 1f else 0.95f,
        animationSpec = tween(durationMillis = 110),
        label = "aux_controls_scale"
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

        // 1. Live OpenGL ES 3.0 SurfaceView viewfinder (completely isolated from UI recomposition!)
        CameraViewfinderHost(
            previewRes = previewRes,
            bufW = bufW,
            bufH = bufH,
            onReady = viewModel::onPreviewSurfaceReady,
            onSizeChanged = viewModel::onPreviewSurfaceSizeChanged,
            onDestroyed = viewModel::onPreviewSurfaceDestroyed
        )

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
                        var lastZoom = viewModel.zoomRatio.value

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

        // 3. Composition Guides (XPan matte bars locked to physical long edges)
        key(state.settings.compositionGuide, isLandscape) {
            CompositionGuidesOverlay(guide = state.settings.compositionGuide)
        }

        // 4. Focus-Only Optical Reticle
        FocusRingOverlay(
            focusPoint = state.focusPoint,
            onUnlockTap = viewModel::unlockFocus
        )

        // 4b. Top-Right Rotating Live Histogram (integrates compact video spec readout)
        val resShort = state.settings.videoResolution.label.uppercase().replace("P", "")
        val timerShort = if (state.settings.selfTimer.seconds > 0) "·${state.settings.selfTimer.label.uppercase()}" else ""
        val specTag = "${resShort}·${state.actualVideoFps}$timerShort"
        LiveHistogramIsolated(
            histogramFlow = viewModel.histogramData,
            sensorRotationFlow = viewModel.sensorRotationDeg,
            specText = specTag,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(
                    top = 12.dp,
                    end = if (isLandscape) 156.dp else 16.dp
                )
        )

        // 5. Top-Left Minimal Control Cluster + Live LUT Drawer
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            TopControlClusterIsolated(
                isLutDrawerOpen = state.isLutDrawerOpen,
                hasActiveLut = state.settings.activeLutId != null,
                flashMode = state.flashMode,
                flashSupported = state.flashSupported,
                aeLocked = state.aeLocked,
                isRecording = state.isRecording,
                recordingElapsedFlow = viewModel.recordingElapsedSec,
                sensorRotationFlow = viewModel.sensorRotationDeg,
                onSmileyClick = viewModel::toggleLutDrawer,
                onSettingsClick = viewModel::openSettings,
                onFlashClick = viewModel::cycleFlashMode,
                onSwitchCameraClick = viewModel::switchCamera
            )

            LiveLutDrawer(
                visible = state.isLutDrawerOpen,
                presets = state.lutPresets,
                activeLutId = state.settings.activeLutId,
                onImportClick = { cubePickerLauncher.launch(arrayOf("*/*")) },
                onSelectNone = viewModel::selectNoneLut,
                onSelectPreset = viewModel::selectLutPreset,
                onLongPressPreset = viewModel::requestDeleteLut
            )
        }

        // 6. Full-Width Interactive Hemisphere Dial with isolated StateFlow reads (zero screen lag!)
        val dialAlign = if (isLandscape) Alignment.CenterEnd else Alignment.BottomCenter
        val dialPositionMod = if (isLandscape) {
            Modifier
                .safeDrawingPadding()
                .padding(end = 160.dp)
        } else {
            Modifier
                .navigationBarsPadding()
                .padding(bottom = if (state.isRecording) 128.dp else 174.dp)
        }

        Box(
            modifier = Modifier
                .align(dialAlign)
                .then(dialPositionMod)
                .zIndex(4f)
        ) {
            val enterAnim = if (isLandscape) {
                fadeIn(tween(150)) +
                    slideInHorizontally(spring(dampingRatio = 0.8f, stiffness = 500f)) { it / 4 } +
                    scaleIn(initialScale = 0.94f, transformOrigin = TransformOrigin(1f, 0.5f), animationSpec = tween(160))
            } else {
                fadeIn(tween(150)) +
                    slideInVertically(spring(dampingRatio = 0.8f, stiffness = 500f)) { it / 3 } +
                    scaleIn(initialScale = 0.94f, transformOrigin = TransformOrigin(0.5f, 1f), animationSpec = tween(160))
            }
            val exitAnim = if (isLandscape) {
                fadeOut(tween(160)) +
                    slideOutHorizontally(tween(160)) { it / 5 } +
                    scaleOut(targetScale = 0.95f, transformOrigin = TransformOrigin(1f, 0.5f), animationSpec = tween(160))
            } else {
                fadeOut(tween(160)) +
                    slideOutVertically(tween(160)) { it / 4 } +
                    scaleOut(targetScale = 0.95f, transformOrigin = TransformOrigin(0.5f, 1f), animationSpec = tween(160))
            }

            AnimatedVisibility(
                visible = state.activeDial != null,
                enter = enterAnim,
                exit = exitAnim
            ) {
                val dial = state.activeDial ?: lastDialType
                HemisphereArcDialIsolated(
                    dialType = dial,
                    minEvStops = state.minEvStops,
                    maxEvStops = state.maxEvStops,
                    isoSteps = state.isoSteps,
                    shutterStepsNs = state.shutterStepsNs,
                    apertureSteps = state.availableApertures,
                    evFlow = viewModel.evStops,
                    isoFlow = viewModel.isoValue,
                    shutterFlow = viewModel.shutterSpeedNs,
                    apertureFlow = viewModel.apertureValue,
                    wbFlow = viewModel.wbPreset,
                    lutFlow = viewModel.lutIntensity,
                    isLandscape = isLandscape,
                    onDragStart = viewModel::onDialDragStarted,
                    onEvChange = viewModel::setEvStops,
                    onIsoChange = viewModel::setIso,
                    onShutterChange = viewModel::setShutterSpeedNs,
                    onApertureChange = viewModel::setAperture,
                    onWbChange = viewModel::setWhiteBalance,
                    onLutChange = viewModel::setLutIntensity,
                    onDragEnd = viewModel::onDialDragFinished
                )
            }
        }

        // 7. Responsive Portrait Bottom Deck / Landscape Right-Edge Deck
        val auxLayerMod = if (state.activeDial != null || auxControlsAlpha < 0.999f) {
            Modifier.graphicsLayer {
                alpha = auxControlsAlpha
                scaleX = auxControlsScale
                scaleY = auxControlsScale
            }
        } else {
            Modifier
        }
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
                    ZoomCircleButtonIsolated(
                        zoomFlow = viewModel.zoomRatio,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
                        enabled = state.activeDial == null,
                        onClick = viewModel::cycleQuickZoom,
                        modifier = auxLayerMod
                    )
                    ManualButtonsStripIsolated(
                        evFlow = viewModel.evStops,
                        isoFlow = viewModel.isoValue,
                        shutterFlow = viewModel.shutterSpeedNs,
                        apertureFlow = viewModel.apertureValue,
                        apertureSupported = state.apertureSupported,
                        manualSensorSupported = state.manualSensorSupported,
                        wbFlow = viewModel.wbPreset,
                        lutFlow = viewModel.lutIntensity,
                        activeDial = state.activeDial,
                        isLandscape = true,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
                        onToggleDial = viewModel::toggleDial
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
                    EisTogglePillIsolated(
                        eisEnabled = state.settings.eisEnabled,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
                        onClick = viewModel::toggleEis
                    )

                    DualPurposeShutterButton(
                        captureMode = state.captureMode,
                        isRecording = state.isRecording,
                        onTap = viewModel::onShutterTap,
                        onHoldStart = viewModel::onShutterLongPressStart,
                        onHoldEnd = viewModel::onShutterLongPressEnd
                    )

                    GalleryPreviewButtonIsolated(
                        thumbnail = state.lastMediaThumb,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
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
                    .padding(horizontal = 12.dp, vertical = 14.dp)
            ) {
                ManualButtonsStripIsolated(
                    evFlow = viewModel.evStops,
                    isoFlow = viewModel.isoValue,
                    shutterFlow = viewModel.shutterSpeedNs,
                    apertureFlow = viewModel.apertureValue,
                    apertureSupported = state.apertureSupported,
                    manualSensorSupported = state.manualSensorSupported,
                    wbFlow = viewModel.wbPreset,
                    lutFlow = viewModel.lutIntensity,
                    activeDial = state.activeDial,
                    isLandscape = false,
                    sensorRotationFlow = viewModel.sensorRotationDeg,
                    onToggleDial = viewModel::toggleDial
                )

                // Merged compact Mode Switch + thumb-side Zoom row opens up the viewfinder
                Box(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !state.isRecording,
                        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(180)),
                        exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(140)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        ModeSwitchStrip(
                            currentMode = state.captureMode,
                            enabled = state.activeDial == null,
                            onSelectMode = viewModel::setCaptureMode,
                            modifier = auxLayerMod
                        )
                    }

                    ZoomCircleButtonIsolated(
                        zoomFlow = viewModel.zoomRatio,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
                        enabled = state.activeDial == null,
                        onClick = viewModel::cycleQuickZoom,
                        modifier = auxLayerMod
                            .align(Alignment.CenterEnd)
                            .padding(end = 6.dp)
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
                    GalleryPreviewButtonIsolated(
                        thumbnail = state.lastMediaThumb,
                        sensorRotationFlow = viewModel.sensorRotationDeg,
                        onClick = openGallery
                    )

                    DualPurposeShutterButton(
                        captureMode = state.captureMode,
                        isRecording = state.isRecording,
                        onTap = viewModel::onShutterTap,
                        onHoldStart = viewModel::onShutterLongPressStart,
                        onHoldEnd = viewModel::onShutterLongPressEnd
                    )

                    Box(
                        contentAlignment = Alignment.CenterEnd,
                        modifier = Modifier.widthIn(min = 68.dp)
                    ) {
                        EisTogglePillIsolated(
                            eisEnabled = state.settings.eisEnabled,
                            sensorRotationFlow = viewModel.sensorRotationDeg,
                            onClick = viewModel::toggleEis
                        )
                    }
                }
            }
        }

        // 8. Subtle animated camera reconnect banner (only shown on persistent HAL error)
        AnimatedVisibility(
            visible = state.cameraError != null && !state.isRecording,
            enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(180)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .frostedGlassElevated()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("camera_error_banner")
            ) {
                Text(
                    text = state.cameraError.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
                TextButton(onClick = viewModel::retryOpenCamera) {
                    Text(text = "Retry", color = OpticalAmber)
                }
            }
        }

        // 8b. Crisp center self-timer countdown display with per-second spring pop
        AnimatedVisibility(
            visible = state.countdownSec > 0,
            enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.8f, animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.86f, animationSpec = tween(120)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            val tickScale = remember { Animatable(1f) }
            LaunchedEffect(state.countdownSec) {
                tickScale.snapTo(1.26f)
                tickScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 480f))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = tickScale.value
                        scaleY = tickScale.value
                    }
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

        // 9. Unbreakable twin-blade mechanical shutter curtain effect
        ShutterBlinkOverlay(flashSeq = state.shutterFlashSeq)

        // 10. Settings Bottom Sheet
        SettingsBottomSheet(
            visible = state.isSettingsOpen,
            settings = state.settings,
            onDismiss = viewModel::closeSettings,
            onVideoResSelected = viewModel::setVideoResolution,
            onVideoFpsSelected = viewModel::setVideoFps,
            onBitrateSelected = viewModel::setVideoBitrate,
            onPreviewResSelected = viewModel::setPreviewResolution,
            onGuideSelected = viewModel::setCompositionGuide,
            onSelfTimerSelected = viewModel::setSelfTimer,
            onMirrorFrontToggled = viewModel::setMirrorFrontCamera,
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
            onConfirm = viewModel::confirmDeleteLut,
            onDismiss = viewModel::dismissDeleteLut
        )
    }
}

@Composable
private fun ShutterBlinkOverlay(flashSeq: Int) {
    val curtain = remember { Animatable(0f) }
    val flashAlpha = remember { Animatable(0f) }
    var isAnimating by remember { mutableStateOf(false) }

    LaunchedEffect(flashSeq) {
        if (flashSeq <= 0) return@LaunchedEffect
        isAnimating = true
        try {
            curtain.snapTo(0f)
            flashAlpha.snapTo(0.24f)
            // Fast mechanical leaf/curtain closure
            curtain.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 48, easing = androidx.compose.animation.core.FastOutLinearInEasing)
            )
            flashAlpha.snapTo(0f)
            // Crisp mechanical spring reopening
            curtain.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 105, easing = androidx.compose.animation.core.LinearOutSlowInEasing)
            )
        } finally {
            isAnimating = false
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                curtain.snapTo(0f)
                flashAlpha.snapTo(0f)
            }
        }
    }

    if (!isAnimating) return

    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle optical exposure flash sheen
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = flashAlpha.value }
                .background(androidx.compose.ui.graphics.Color.White)
        )
        // Top mechanical shutter blade
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.51f)
                .graphicsLayer {
                    scaleY = curtain.value
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .background(PureBlack)
        )
        // Bottom mechanical shutter blade
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.51f)
                .graphicsLayer {
                    scaleY = curtain.value
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .background(PureBlack)
        )
    }
}

@Composable
private fun CameraViewfinderHost(
    previewRes: PreviewResolution,
    bufW: Int,
    bufH: Int,
    onReady: (Surface, Int, Int) -> Unit,
    onSizeChanged: (Int, Int) -> Unit,
    onDestroyed: () -> Unit
) {
    key(previewRes) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    val sizeKey = bufW * 100000 + bufH
                    tag = sizeKey
                    holder.setFixedSize(bufW, bufH)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            onReady(holder.surface, bufW, bufH)
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            onSizeChanged(width, height)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            onDestroyed()
                        }
                    })
                }
            },
            update = { sv ->
                val sizeKey = bufW * 100000 + bufH
                if (sv.tag != sizeKey) {
                    sv.tag = sizeKey
                    sv.holder.setFixedSize(bufW, bufH)
                    onSizeChanged(bufW, bufH)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("camera_preview_surface")
        )
    }
}

@Composable
private fun TopControlClusterIsolated(
    isLutDrawerOpen: Boolean,
    hasActiveLut: Boolean,
    flashMode: FlashMode,
    flashSupported: Boolean,
    aeLocked: Boolean,
    isRecording: Boolean,
    recordingElapsedFlow: StateFlow<Long>,
    sensorRotationFlow: StateFlow<Float>,
    onSmileyClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onFlashClick: () -> Unit,
    onSwitchCameraClick: () -> Unit
) {
    val elapsed by recordingElapsedFlow.collectAsStateWithLifecycle()
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    TopControlCluster(
        isLutDrawerOpen = isLutDrawerOpen,
        hasActiveLut = hasActiveLut,
        flashMode = flashMode,
        flashSupported = flashSupported,
        aeLocked = aeLocked,
        isRecording = isRecording,
        recordingElapsedSec = elapsed,
        iconRotationDeg = rot,
        onSmileyClick = onSmileyClick,
        onSettingsClick = onSettingsClick,
        onFlashClick = onFlashClick,
        onSwitchCameraClick = onSwitchCameraClick
    )
}

@Composable
private fun ZoomCircleButtonIsolated(
    zoomFlow: StateFlow<Float>,
    sensorRotationFlow: StateFlow<Float>,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val zoom by zoomFlow.collectAsStateWithLifecycle()
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    ZoomCircleButton(
        zoomRatio = zoom,
        iconRotationDeg = rot,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier
    )
}

@Composable
private fun HemisphereArcDialIsolated(
    dialType: ManualDialType,
    minEvStops: Float,
    maxEvStops: Float,
    isoSteps: List<Int>,
    shutterStepsNs: List<Long>,
    apertureSteps: List<Float>,
    evFlow: StateFlow<Float>,
    isoFlow: StateFlow<Int?>,
    shutterFlow: StateFlow<Long?>,
    apertureFlow: StateFlow<Float?>,
    wbFlow: StateFlow<WhiteBalancePreset>,
    lutFlow: StateFlow<Float>,
    isLandscape: Boolean,
    onDragStart: () -> Unit,
    onEvChange: (Float) -> Unit,
    onIsoChange: (Int?) -> Unit,
    onShutterChange: (Long?) -> Unit,
    onApertureChange: (Float?) -> Unit,
    onWbChange: (WhiteBalancePreset) -> Unit,
    onLutChange: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val evSpan = (maxEvStops - minEvStops).coerceAtLeast(0.1f)
    val norm: Float
    val readout: String
    val title: String
    val stepOverride: Int

    when (dialType) {
        ManualDialType.EV -> {
            val ev by evFlow.collectAsStateWithLifecycle()
            norm = ((ev - minEvStops) / evSpan).coerceIn(0f, 1f)
            readout = "${formatEvLabel(ev)} EV"
            title = stringResource(R.string.dial_ev_label)
            stepOverride = 0
        }
        ManualDialType.ISO -> {
            val iso by isoFlow.collectAsStateWithLifecycle()
            norm = isoToNormalized(iso, isoSteps)
            readout = if (iso == null) "AUTO" else "ISO $iso"
            title = stringResource(R.string.dial_iso_label)
            stepOverride = isoSteps.size.coerceAtLeast(1)
        }
        ManualDialType.SS -> {
            val ss by shutterFlow.collectAsStateWithLifecycle()
            norm = shutterToNormalized(ss, shutterStepsNs)
            readout = formatShutterLabel(ss)
            title = stringResource(R.string.dial_ss_label)
            stepOverride = shutterStepsNs.size.coerceAtLeast(1)
        }
        ManualDialType.AP -> {
            val ap by apertureFlow.collectAsStateWithLifecycle()
            norm = apertureToNormalized(ap, apertureSteps)
            readout = formatApertureLabel(ap)
            title = stringResource(R.string.dial_ap_label)
            stepOverride = (apertureSteps.size - 1).coerceAtLeast(1)
        }
        ManualDialType.WB -> {
            val wb by wbFlow.collectAsStateWithLifecycle()
            norm = wbToNormalized(wb)
            readout = wb.shortLabel
            title = stringResource(R.string.dial_wb_label)
            stepOverride = 0
        }
        ManualDialType.LUT -> {
            val lut by lutFlow.collectAsStateWithLifecycle()
            norm = lut.coerceIn(0f, 1f)
            readout = "${(lut * 100f).roundToInt()}%"
            title = stringResource(R.string.dial_lut_label)
            stepOverride = 0
        }
    }

    HemisphereArcDial(
        dialType = dialType,
        normalizedValue = norm,
        readoutText = readout,
        titleText = title,
        isLandscape = isLandscape,
        onDragStart = onDragStart,
        onNormalizedChange = { nextNorm ->
            when (dialType) {
                ManualDialType.EV -> onEvChange(minEvStops + nextNorm * evSpan)
                ManualDialType.ISO -> onIsoChange(normalizedToIso(nextNorm, isoSteps))
                ManualDialType.SS -> onShutterChange(normalizedToShutter(nextNorm, shutterStepsNs))
                ManualDialType.AP -> onApertureChange(normalizedToAperture(nextNorm, apertureSteps))
                ManualDialType.WB -> onWbChange(normalizedToWb(nextNorm))
                ManualDialType.LUT -> onLutChange(nextNorm)
            }
        },
        onDragEnd = onDragEnd,
        stepCountOverride = stepOverride
    )
}

@Composable
private fun ManualButtonsStripIsolated(
    evFlow: StateFlow<Float>,
    isoFlow: StateFlow<Int?>,
    shutterFlow: StateFlow<Long?>,
    apertureFlow: StateFlow<Float?>,
    apertureSupported: Boolean,
    manualSensorSupported: Boolean,
    wbFlow: StateFlow<WhiteBalancePreset>,
    lutFlow: StateFlow<Float>,
    activeDial: ManualDialType?,
    isLandscape: Boolean,
    sensorRotationFlow: StateFlow<Float>,
    onToggleDial: (ManualDialType) -> Unit
) {
    val ev by evFlow.collectAsStateWithLifecycle()
    val iso by isoFlow.collectAsStateWithLifecycle()
    val ss by shutterFlow.collectAsStateWithLifecycle()
    val ap by apertureFlow.collectAsStateWithLifecycle()
    val wb by wbFlow.collectAsStateWithLifecycle()
    val lut by lutFlow.collectAsStateWithLifecycle()
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    ManualButtonsStrip(
        evStops = ev,
        isoValue = iso,
        shutterSpeedNs = ss,
        apertureValue = ap,
        apertureSupported = apertureSupported,
        manualSensorSupported = manualSensorSupported,
        wbPreset = wb,
        lutIntensity = lut,
        activeDial = activeDial,
        isLandscape = isLandscape,
        iconRotationDeg = rot,
        onToggleDial = onToggleDial
    )
}

@Composable
private fun EisTogglePillIsolated(
    eisEnabled: Boolean,
    sensorRotationFlow: StateFlow<Float>,
    onClick: () -> Unit
) {
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    EisTogglePill(
        eisEnabled = eisEnabled,
        iconRotationDeg = rot,
        onClick = onClick
    )
}

@Composable
private fun GalleryPreviewButtonIsolated(
    thumbnail: Bitmap?,
    sensorRotationFlow: StateFlow<Float>,
    onClick: () -> Unit
) {
    val rot by sensorRotationFlow.collectAsStateWithLifecycle()
    GalleryPreviewButton(
        thumbnail = thumbnail,
        iconRotationDeg = rot,
        onClick = onClick
    )
}
