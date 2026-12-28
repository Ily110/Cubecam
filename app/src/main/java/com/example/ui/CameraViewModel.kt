package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.SystemClock
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.Camera2Controller
import com.example.camera.MediaStoreSaver
import com.example.camera.MotionStabilizer
import com.example.camera.VideoRecorder
import com.example.data.CameraSettings
import com.example.data.CompositionGuide
import com.example.data.FlashMode
import com.example.data.PreviewResolution
import com.example.data.SelfTimerOption
import com.example.data.SettingsRepository
import com.example.data.VideoFps
import com.example.data.VideoResolution
import com.example.data.WhiteBalancePreset
import com.example.gl.HistogramData
import com.example.gl.LutCameraRenderer
import com.example.lut.LutPreset
import com.example.lut.LutRepository
import com.example.util.ShutterSoundPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CaptureMode { PHOTO, VIDEO }

enum class ManualDialType { EV, ISO, SS, AP, WB, LUT }

data class FocusPointUi(
    val normX: Float,
    val normY: Float,
    val isLocked: Boolean = true,
    val seq: Int = 0
)

data class CameraUiState(
    val settings: CameraSettings = CameraSettings(),
    val lutPresets: List<LutPreset> = emptyList(),
    val isLutDrawerOpen: Boolean = false,
    val isSettingsOpen: Boolean = false,
    val captureMode: CaptureMode = CaptureMode.PHOTO,
    val isRecording: Boolean = false,
    val recordingElapsedSec: Long = 0L,
    val shutterFlashSeq: Int = 0,
    val isCapturingPhoto: Boolean = false,
    val activeDial: ManualDialType? = null,
    val evStops: Float = 0.0f,
    val minEvStops: Float = -2.0f,
    val maxEvStops: Float = 2.0f,
    val wbPreset: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val lutIntensity: Float = 1.0f,
    val zoomRatio: Float = 1.0f,
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 4.0f,
    val aeLocked: Boolean = false,
    val afLocked: Boolean = false,
    val focusPoint: FocusPointUi? = null,
    val lastMediaUri: Uri? = null,
    val lastMediaThumb: Bitmap? = null,
    val sensorRotationDeg: Float = 0f,
    val countdownSec: Int = 0,
    val actualVideoFps: Int = 30,
    val flashMode: FlashMode = FlashMode.OFF,
    val flashSupported: Boolean = false,
    val manualSensorSupported: Boolean = false,
    val apertureSupported: Boolean = false,
    val availableApertures: List<Float> = emptyList(),
    val isoSteps: List<Int> = Camera2Controller.DEFAULT_ISO_STEPS,
    val shutterStepsNs: List<Long> = Camera2Controller.DEFAULT_SHUTTER_STEPS_NS,
    val pendingDeleteLut: LutPreset? = null,
    val cameraError: String? = null
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val lutRepo = LutRepository(application)
    private val videoRecorder = VideoRecorder(application)
    private val soundPlayer = ShutterSoundPlayer(application)
    private val motionStabilizer = MotionStabilizer(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    // Isolated high-frequency StateFlows so histogram updates, timer ticks, zoom pinches,
    // and device rotation never trigger full-screen CameraScreen recompositions.
    private val _histogramData = MutableStateFlow(HistogramData.EMPTY)
    val histogramData: StateFlow<HistogramData> = _histogramData.asStateFlow()

    private val _recordingElapsedSec = MutableStateFlow(0L)
    val recordingElapsedSec: StateFlow<Long> = _recordingElapsedSec.asStateFlow()

    private val _zoomRatio = MutableStateFlow(1.0f)
    val zoomRatio: StateFlow<Float> = _zoomRatio.asStateFlow()

    private val _sensorRotationDeg = MutableStateFlow(0f)
    val sensorRotationDeg: StateFlow<Float> = _sensorRotationDeg.asStateFlow()

    // Isolated manual dial StateFlows so dragging EV / ISO / SS / WB / LUT NEVER
    // recomposes CameraScreen, SurfaceView, TopControlCluster, or ShutterButton!
    private val _evStops = MutableStateFlow(0.0f)
    val evStops: StateFlow<Float> = _evStops.asStateFlow()

    private val _isoValue = MutableStateFlow<Int?>(null) // null = AUTO
    val isoValue: StateFlow<Int?> = _isoValue.asStateFlow()

    private val _shutterSpeedNs = MutableStateFlow<Long?>(null) // null = AUTO
    val shutterSpeedNs: StateFlow<Long?> = _shutterSpeedNs.asStateFlow()

    private val _apertureValue = MutableStateFlow<Float?>(null)
    val apertureValue: StateFlow<Float?> = _apertureValue.asStateFlow()

    private val _wbPreset = MutableStateFlow(WhiteBalancePreset.AUTO)
    val wbPreset: StateFlow<WhiteBalancePreset> = _wbPreset.asStateFlow()

    private val _lutIntensity = MutableStateFlow(1.0f)
    val lutIntensity: StateFlow<Float> = _lutIntensity.asStateFlow()

    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var recordingTimerJob: Job? = null
    private var selfTimerJob: Job? = null
    private var hasCameraPermission = false
    private var hasAudioPermission = false
    private var isResumed = false
    private var displayRotationDegrees = 0
    private var focusSeq = 0
    private var lastAppliedLutId: String? = "__unset__"
    private var lastStabilizerActive: Boolean? = null
    @Volatile private var isStartingRecording = false
    @Volatile private var pendingStopAfterStart = false

    val cameraController: Camera2Controller = Camera2Controller(application) { aeLocked, afLocked, error ->
        _uiState.update { state ->
            state.copy(
                aeLocked = aeLocked,
                afLocked = afLocked,
                cameraError = error,
                minZoomRatio = cameraControllerZoomMin(),
                maxZoomRatio = cameraControllerZoomMax(),
                minEvStops = cameraControllerEvMin(),
                maxEvStops = cameraControllerEvMax(),
                flashSupported = cameraControllerFlashSupported(),
                manualSensorSupported = runCatching { cameraController.manualSensorSupported }.getOrDefault(false),
                apertureSupported = runCatching { cameraController.apertureSupported }.getOrDefault(false),
                availableApertures = runCatching { cameraController.availableApertures }.getOrDefault(emptyList()),
                isoSteps = runCatching { cameraController.availableIsoSteps }.getOrDefault(Camera2Controller.DEFAULT_ISO_STEPS),
                shutterStepsNs = runCatching { cameraController.availableShutterStepsNs }.getOrDefault(Camera2Controller.DEFAULT_SHUTTER_STEPS_NS),
                focusPoint = if (!afLocked) null else state.focusPoint
            )
        }
        runCatching { cameraController.currentAperture }.getOrNull()?.let { _apertureValue.value = it }
    }

    private fun cameraControllerZoomMin(): Float = runCatching { cameraController.minZoomRatio }.getOrDefault(1f)
    private fun cameraControllerZoomMax(): Float = runCatching { cameraController.maxZoomRatio }.getOrDefault(4f)
    private fun cameraControllerEvMin(): Float = runCatching { cameraController.minEvStops }.getOrDefault(-2f)
    private fun cameraControllerEvMax(): Float = runCatching { cameraController.maxEvStops }.getOrDefault(2f)
    private fun cameraControllerFlashSupported(): Boolean = runCatching { cameraController.flashSupported }.getOrDefault(false)

    val glRenderer = LutCameraRenderer(
        onCameraTextureReady = { st ->
            cameraSurfaceTexture = st
            if (hasCameraPermission && isResumed) {
                openCameraInternal()
            }
        },
        onHistogramUpdated = { data ->
            _histogramData.value = data
        }
    )

    init {
        glRenderer.motionStabilizer = motionStabilizer
        cameraController.useHalEis = !motionStabilizer.hasMotionSensor
        glRenderer.start()
        cameraController.start()

        viewModelScope.launch {
            val presets = lutRepo.loadPresets()
            _uiState.update { it.copy(lutPresets = presets) }
            val activeId = _uiState.value.settings.activeLutId
            if (activeId != null) {
                presets.find { it.id == activeId }?.let { applyLutPreset(it, persist = false) }
            }
        }

        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { saved ->
                _lutIntensity.value = saved.lutIntensity
                _uiState.update { cur ->
                    cur.copy(
                        settings = saved,
                        lutIntensity = saved.lutIntensity
                    )
                }
                glRenderer.lutIntensity = saved.lutIntensity
                glRenderer.xpanEnabled = (saved.compositionGuide == CompositionGuide.XPAN_65_24)
                glRenderer.eisEnabled = saved.eisEnabled
                val shouldStabilize = isResumed && saved.eisEnabled
                if (lastStabilizerActive != shouldStabilize) {
                    lastStabilizerActive = shouldStabilize
                    if (shouldStabilize) motionStabilizer.start() else motionStabilizer.stop()
                }
                cameraController.setEisEnabled(saved.eisEnabled)

                val presets = _uiState.value.lutPresets
                if (presets.isNotEmpty() && lastAppliedLutId != saved.activeLutId) {
                    lastAppliedLutId = saved.activeLutId
                    val active = saved.activeLutId?.let { id -> presets.find { it.id == id } }
                    if (active != null) {
                        val lut = lutRepo.loadCubeLut(active)
                        glRenderer.setLut(lut)
                    } else if (saved.activeLutId == null) {
                        glRenderer.setLut(null)
                    }
                }
            }
        }
    }

    fun onPermissionsUpdated(cameraGranted: Boolean, audioGranted: Boolean) {
        val newlyGrantedCamera = cameraGranted && !hasCameraPermission
        hasCameraPermission = cameraGranted
        hasAudioPermission = audioGranted
        if (newlyGrantedCamera && isResumed && cameraSurfaceTexture != null) {
            openCameraInternal()
        }
    }

    fun onDisplayRotationChanged(degrees: Int) {
        displayRotationDegrees = degrees
        glRenderer.displayRotationDegrees = degrees
        motionStabilizer.updateDisplayRotationDegrees(degrees)
    }

    fun onSensorRotationChanged(iconRotationDeg: Float) {
        if (_sensorRotationDeg.value != iconRotationDeg) {
            _sensorRotationDeg.value = iconRotationDeg
        }
    }

    fun onPreviewSurfaceReady(surface: Surface, width: Int, height: Int) {
        glRenderer.setPreviewSurface(surface, width, height)
    }

    fun onPreviewSurfaceSizeChanged(width: Int, height: Int) {
        glRenderer.updatePreviewSize(width, height)
    }

    fun onPreviewSurfaceDestroyed() {
        glRenderer.setPreviewSurface(null, 1, 1)
    }

    fun onAppResumed() {
        isResumed = true
        if (_uiState.value.settings.eisEnabled) {
            lastStabilizerActive = true
            motionStabilizer.start()
        }
        if (hasCameraPermission && cameraSurfaceTexture != null) {
            openCameraInternal()
        }
    }

    fun onAppPaused() {
        isResumed = false
        lastStabilizerActive = false
        motionStabilizer.stop()
        if (_uiState.value.flashMode != FlashMode.OFF) {
            cameraController.setTorchEnabled(false)
            if (_uiState.value.flashMode == FlashMode.TORCH) {
                _uiState.update { it.copy(flashMode = FlashMode.OFF) }
            }
        }
        if (_uiState.value.isRecording) {
            stopVideoRecording()
        }
        cameraController.close()
    }

    private fun openCameraInternal() {
        val st = cameraSurfaceTexture ?: return
        if (cameraController.isCameraActiveFor(cameraController.isFrontCamera)) return
        val settings = _uiState.value.settings
        cameraController.openCamera(
            surfaceTexture = st,
            front = cameraController.isFrontCamera,
            eis = settings.eisEnabled,
            targetWidth = settings.videoResolution.width,
            targetHeight = settings.videoResolution.height,
            fps = settings.videoFps.fps,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = cameraController.isFrontCamera
                _zoomRatio.value = _zoomRatio.value.coerceIn(
                    cameraController.minZoomRatio,
                    cameraController.maxZoomRatio
                )
                _evStops.value = _evStops.value.coerceIn(
                    cameraController.minEvStops,
                    cameraController.maxEvStops
                )
                _uiState.update {
                    it.copy(
                        minZoomRatio = cameraController.minZoomRatio,
                        maxZoomRatio = cameraController.maxZoomRatio,
                        minEvStops = cameraController.minEvStops,
                        maxEvStops = cameraController.maxEvStops,
                        actualVideoFps = cameraController.actualFps,
                        flashSupported = cameraController.flashSupported,
                        manualSensorSupported = cameraController.manualSensorSupported,
                        apertureSupported = cameraController.apertureSupported,
                        availableApertures = cameraController.availableApertures,
                        isoSteps = cameraController.availableIsoSteps,
                        shutterStepsNs = cameraController.availableShutterStepsNs,
                        evStops = _evStops.value
                    )
                }
                _apertureValue.value = cameraController.currentAperture
            }
        )
    }

    fun switchCamera() {
        if (_uiState.value.isRecording) return
        val st = cameraSurfaceTexture ?: return
        val nextFront = !cameraController.isFrontCamera
        cameraController.setTorchEnabled(false)
        cameraController.setZoomRatio(1.0f)
        val settings = _uiState.value.settings
        cameraController.openCamera(
            surfaceTexture = st,
            front = nextFront,
            eis = settings.eisEnabled,
            targetWidth = settings.videoResolution.width,
            targetHeight = settings.videoResolution.height,
            fps = settings.videoFps.fps,
            forceReopen = true,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = nextFront
                _zoomRatio.value = 1.0f
                _uiState.update {
                    it.copy(
                        minZoomRatio = cameraController.minZoomRatio,
                        maxZoomRatio = cameraController.maxZoomRatio,
                        minEvStops = cameraController.minEvStops,
                        maxEvStops = cameraController.maxEvStops,
                        actualVideoFps = cameraController.actualFps,
                        flashSupported = cameraController.flashSupported,
                        flashMode = if (cameraController.flashSupported) it.flashMode else FlashMode.OFF,
                        manualSensorSupported = cameraController.manualSensorSupported,
                        apertureSupported = cameraController.apertureSupported,
                        availableApertures = cameraController.availableApertures,
                        isoSteps = cameraController.availableIsoSteps,
                        shutterStepsNs = cameraController.availableShutterStepsNs
                    )
                }
                _apertureValue.value = cameraController.currentAperture
            }
        )
        _zoomRatio.value = 1.0f
        _isoValue.value = null
        _shutterSpeedNs.value = null
        _uiState.update { it.copy(focusPoint = null, afLocked = false, flashMode = FlashMode.OFF) }
    }

    fun retryOpenCamera() {
        val st = cameraSurfaceTexture ?: return
        val settings = _uiState.value.settings
        _uiState.update { it.copy(cameraError = null) }
        cameraController.openCamera(
            surfaceTexture = st,
            front = cameraController.isFrontCamera,
            eis = settings.eisEnabled,
            targetWidth = settings.videoResolution.width,
            targetHeight = settings.videoResolution.height,
            fps = settings.videoFps.fps,
            forceReopen = true,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = cameraController.isFrontCamera
                _uiState.update {
                    it.copy(
                        actualVideoFps = cameraController.actualFps,
                        flashSupported = cameraController.flashSupported,
                        manualSensorSupported = cameraController.manualSensorSupported,
                        apertureSupported = cameraController.apertureSupported,
                        availableApertures = cameraController.availableApertures,
                        isoSteps = cameraController.availableIsoSteps,
                        shutterStepsNs = cameraController.availableShutterStepsNs
                    )
                }
                _apertureValue.value = cameraController.currentAperture
            }
        )
    }

    // --- Hardware Zoom Actions ---

    fun setZoomRatio(targetZoom: Float) {
        glRenderer.pauseHistogramFor(700L)
        val minZ = _uiState.value.minZoomRatio
        val maxZ = _uiState.value.maxZoomRatio
        val clamped = targetZoom.coerceIn(minZ, maxZ)
        cameraController.setZoomRatio(clamped)
        _zoomRatio.value = clamped
    }

    fun cycleQuickZoom() {
        val cur = _zoomRatio.value
        val maxZ = _uiState.value.maxZoomRatio
        val next = when {
            cur < 1.5f && maxZ >= 2.0f -> 2.0f
            cur < 2.5f && maxZ >= 3.0f -> 3.0f
            else -> 1.0f
        }
        soundPlayer.playToggleClick()
        setZoomRatio(next)
    }

    // --- Manual Tap-to-Open Hemisphere Dial Actions ---

    fun toggleDial(type: ManualDialType) {
        val state = _uiState.value
        if (type == ManualDialType.AP && !state.apertureSupported) {
            val fixed = _apertureValue.value
            val msg = if (fixed != null && fixed > 0f) {
                "Not supported (fixed ${formatApertureLabel(fixed)} lens)"
            } else {
                "Variable aperture not supported on this device"
            }
            soundPlayer.playToggleClick()
            _toasts.tryEmit(msg)
            return
        }
        if ((type == ManualDialType.ISO || type == ManualDialType.SS) && !state.manualSensorSupported) {
            soundPlayer.playToggleClick()
            _toasts.tryEmit("Manual ${type.name} not supported on this lens")
            return
        }
        glRenderer.pauseHistogramFor(500L)
        _uiState.update { cur ->
            val next = if (cur.activeDial == type) null else type
            cur.copy(activeDial = next, isLutDrawerOpen = false)
        }
    }

    fun openDial(type: ManualDialType) {
        _uiState.update { it.copy(activeDial = type, isLutDrawerOpen = false) }
    }

    fun closeDial() {
        val closing = _uiState.value.activeDial
        if (closing == null) return
        glRenderer.pauseHistogram = false
        cameraController.setEvAdjusting(false)
        _uiState.update { it.copy(activeDial = null) }
        if (closing == ManualDialType.LUT) {
            viewModelScope.launch {
                settingsRepo.setLutIntensity(_lutIntensity.value)
            }
        }
    }

    fun onDialDragStarted() {
        glRenderer.pauseHistogram = true
        if (_uiState.value.activeDial == ManualDialType.EV) {
            cameraController.setEvAdjusting(true)
        }
    }

    fun onDialDragFinished() {
        glRenderer.pauseHistogram = false
        closeDial()
    }

    /** Real Camera2 hardware exposure compensation (isolated StateFlow, zero screen churn). */
    fun setEvStops(ev: Float) {
        val minEv = _uiState.value.minEvStops
        val maxEv = _uiState.value.maxEvStops
        val clamped = (kotlin.math.round(ev * 10f) / 10f).coerceIn(minEv, maxEv)
        val wasManual = _isoValue.value != null || _shutterSpeedNs.value != null
        if (clamped == _evStops.value && !wasManual) return
        if (wasManual) {
            _isoValue.value = null
            _shutterSpeedNs.value = null
        }
        glRenderer.evStops = 0f
        cameraController.setExposureCompensationStops(clamped)
        _evStops.value = clamped
        soundPlayer.playDialTick()
    }

    /** Real Camera2 manual ISO (null = AUTO). */
    fun setIso(iso: Int?) {
        if (iso == _isoValue.value) return
        if (iso != null && !_uiState.value.manualSensorSupported) {
            _toasts.tryEmit("Manual ISO unsupported on this lens")
            return
        }
        _isoValue.value = iso
        cameraController.setManualIso(iso)
        soundPlayer.playDialTick()
    }

    /** Real Camera2 manual Shutter Speed in nanoseconds (null = AUTO). */
    fun setShutterSpeedNs(exposureNs: Long?) {
        if (exposureNs == _shutterSpeedNs.value) return
        if (exposureNs != null && !_uiState.value.manualSensorSupported) {
            _toasts.tryEmit("Manual shutter not supported on this lens")
            return
        }
        _shutterSpeedNs.value = exposureNs
        cameraController.setManualShutterNs(exposureNs)
        soundPlayer.playDialTick()
    }

    /** Real Camera2 hardware variable aperture (f-number). */
    fun setAperture(fNumber: Float?) {
        val state = _uiState.value
        if (!state.apertureSupported || fNumber == null) return
        val matched = state.availableApertures.minByOrNull { kotlin.math.abs(it - fNumber) } ?: return
        if (matched == _apertureValue.value) return
        _apertureValue.value = matched
        cameraController.setAperture(matched)
        soundPlayer.playDialTick()
    }

    fun setWhiteBalance(preset: WhiteBalancePreset) {
        if (preset == _wbPreset.value) return
        glRenderer.wbKelvin = preset.kelvin
        _wbPreset.value = preset
        soundPlayer.playDialTick()
    }

    fun setLutIntensity(intensity: Float) {
        val clamped = (kotlin.math.round(intensity * 100f) / 100f).coerceIn(0f, 1f)
        if (clamped == _lutIntensity.value) return
        glRenderer.lutIntensity = clamped
        _lutIntensity.value = clamped
        soundPlayer.playDialTick()
    }

    // --- Focus-Only Tap Lock (FLAG_AF) ---

    fun onPreviewTap(normX: Float, normY: Float) {
        if (_uiState.value.activeDial != null) {
            closeDial()
            return
        }
        if (_uiState.value.isLutDrawerOpen) {
            _uiState.update { it.copy(isLutDrawerOpen = false) }
            return
        }
        focusSeq++
        _uiState.update {
            it.copy(
                focusPoint = FocusPointUi(normX, normY, isLocked = true, seq = focusSeq),
                afLocked = true
            )
        }
        cameraController.tapToFocusOnly(normX, normY, displayRotationDegrees)
        soundPlayer.playFocusLock()
    }

    fun unlockFocus() {
        _uiState.update { it.copy(focusPoint = null, afLocked = false) }
        cameraController.unlockFocus()
    }

    // --- Capture & Recording ---

    fun setCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecording || _uiState.value.captureMode == mode) return
        glRenderer.pauseHistogramFor(600L)
        soundPlayer.playToggleClick()
        _uiState.update { it.copy(captureMode = mode) }
    }

    fun onShutterTap() {
        glRenderer.pauseHistogramFor(800L)
        val state = _uiState.value
        if (state.countdownSec > 0) {
            selfTimerJob?.cancel()
            selfTimerJob = null
            _uiState.update { it.copy(countdownSec = 0) }
            return
        }
        if (state.isRecording) {
            stopVideoRecording()
            return
        }
        if (state.captureMode == CaptureMode.VIDEO) {
            startVideoRecording()
        } else {
            val timerSec = state.settings.selfTimer.seconds
            if (timerSec > 0) {
                startSelfTimerPhoto(timerSec)
            } else {
                captureStillPhoto()
            }
        }
    }

    private fun startSelfTimerPhoto(seconds: Int) {
        selfTimerJob?.cancel()
        selfTimerJob = viewModelScope.launch {
            for (remaining in seconds downTo 1) {
                _uiState.update { it.copy(countdownSec = remaining) }
                soundPlayer.playTimerTick(isFinal = remaining == 1)
                delay(1000L)
            }
            _uiState.update { it.copy(countdownSec = 0) }
            captureStillPhoto()
        }
    }

    fun onShutterLongPressStart() {
        if (!_uiState.value.isRecording && _uiState.value.countdownSec == 0) {
            startVideoRecording()
        }
    }

    fun onShutterLongPressEnd() {
        if (_uiState.value.isRecording && _uiState.value.captureMode == CaptureMode.PHOTO) {
            stopVideoRecording()
        }
    }

    fun onVolumeShutterPressed() {
        onShutterTap()
    }

    fun captureStillPhoto() {
        val currentState = _uiState.value
        if (currentState.isCapturingPhoto) return

        val needsFlashBurst = currentState.flashMode == FlashMode.ON &&
            currentState.flashSupported &&
            !cameraController.isFrontCamera

        if (!needsFlashBurst) {
            performStillCapture(turnOffTorchAfter = false)
            return
        }

        _uiState.update { it.copy(isCapturingPhoto = true) }
        cameraController.setTorchEnabled(true)
        viewModelScope.launch {
            delay(280L)
            performStillCapture(turnOffTorchAfter = true)
        }
    }

    private fun performStillCapture(turnOffTorchAfter: Boolean) {
        // Monotonic sequence counter guarantees the shutter curtain animation NEVER gets cancelled mid-fade
        _uiState.update {
            it.copy(
                isCapturingPhoto = true,
                shutterFlashSeq = it.shutterFlashSeq + 1
            )
        }
        soundPlayer.playShutter()

        val settings = _uiState.value.settings
        val stream = cameraController.streamSize
        val capW = maxOf(stream.width, stream.height).coerceAtLeast(1280)
        val capH = minOf(stream.width, stream.height).coerceAtLeast(720)
        val isPortraitScreen = displayRotationDegrees == 0 || displayRotationDegrees == 180
        val isXpan = settings.compositionGuide == CompositionGuide.XPAN_65_24
        val mirrorFront = cameraController.isFrontCamera && settings.mirrorFrontCamera

        // Capture native 65:24 cropped frame when XPan guide is enabled
        val outW: Int
        val outH: Int
        if (isXpan) {
            val shortXpan = ((capW / LutCameraRenderer.XPAN_ASPECT).toInt() / 2) * 2
            if (isPortraitScreen) {
                outW = shortXpan
                outH = capW
            } else {
                outW = capW
                outH = shortXpan
            }
        } else {
            outW = if (isPortraitScreen) capH else capW
            outH = if (isPortraitScreen) capW else capH
        }

        glRenderer.requestStillCapture(outW, outH, cropToXpan = isXpan) { bitmap ->
            if (turnOffTorchAfter && _uiState.value.flashMode != FlashMode.TORCH) {
                cameraController.setTorchEnabled(false)
            }
            if (bitmap == null) {
                _uiState.update { it.copy(isCapturingPhoto = false) }
                _toasts.tryEmit("Could not capture photo")
                return@requestStillCapture
            }
            viewModelScope.launch(Dispatchers.IO) {
                val saved = MediaStoreSaver.saveJpegPhoto(
                    context = getApplication(),
                    bitmap = bitmap,
                    rotationDegrees = 0,
                    isFrontCamera = mirrorFront
                )
                bitmap.recycle()
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            isCapturingPhoto = false,
                            lastMediaUri = saved?.uri ?: it.lastMediaUri,
                            lastMediaThumb = saved?.thumbnail ?: it.lastMediaThumb
                        )
                    }
                    if (saved == null) _toasts.tryEmit("Could not save photo")
                }
            }
        }
    }

    fun startVideoRecording() {
        if (_uiState.value.isRecording || isStartingRecording) return
        val settings = _uiState.value.settings
        val recordAudio = settings.audioEnabled && hasAudioPermission
        if (settings.audioEnabled && !hasAudioPermission) {
            _toasts.tryEmit("Audio permission denied. Recording without sound.")
        }

        val stream = cameraController.streamSize
        val longEdge = maxOf(stream.width, stream.height)
        val shortEdge = minOf(stream.width, stream.height)
        val isPortrait = displayRotationDegrees == 0 || displayRotationDegrees == 180
        val isXpan = settings.compositionGuide == CompositionGuide.XPAN_65_24
        val targetFps = cameraController.actualFps.coerceIn(24, 60)

        // Mute ALL software SFX before AudioRecord opens so zero clicks/ticks/chimes enter the clip
        isStartingRecording = true
        pendingStopAfterStart = false
        soundPlayer.mutedForRecording = true
        if (_uiState.value.flashMode == FlashMode.ON && _uiState.value.flashSupported) {
            cameraController.setTorchEnabled(true)
        }
        _recordingElapsedSec.value = 0L
        _uiState.update { it.copy(isRecording = true) }

        viewModelScope.launch(Dispatchers.IO) {
            var recW: Int
            var recH: Int
            var bakeBars = false
            var started: Boolean

            if (isXpan && !isPortrait) {
                recW = (longEdge / 16) * 16
                recH = ((longEdge / LutCameraRenderer.XPAN_ASPECT).toInt() / 16) * 16
                started = videoRecorder.start(
                    width = recW,
                    height = recH,
                    bitrateMbps = settings.videoBitrateMbps,
                    fps = targetFps,
                    recordAudio = recordAudio,
                    orientationHint = 0
                )
                if (!started) {
                    recW = longEdge
                    recH = shortEdge
                    bakeBars = true
                    started = videoRecorder.start(
                        width = recW,
                        height = recH,
                        bitrateMbps = settings.videoBitrateMbps,
                        fps = targetFps,
                        recordAudio = recordAudio,
                        orientationHint = 0
                    )
                }
            } else {
                recW = if (isPortrait) shortEdge else longEdge
                recH = if (isPortrait) longEdge else shortEdge
                bakeBars = isXpan
                started = videoRecorder.start(
                    width = recW,
                    height = recH,
                    bitrateMbps = settings.videoBitrateMbps,
                    fps = targetFps,
                    recordAudio = recordAudio,
                    orientationHint = 0
                )
            }

            withContext(Dispatchers.Main) {
                isStartingRecording = false
                if (!started) {
                    pendingStopAfterStart = false
                    soundPlayer.mutedForRecording = false
                    if (_uiState.value.flashMode == FlashMode.ON) {
                        cameraController.setTorchEnabled(false)
                    }
                    _uiState.update { it.copy(isRecording = false) }
                    _toasts.tryEmit("Could not start video recording")
                    return@withContext
                }
                if (pendingStopAfterStart || !isResumed) {
                    pendingStopAfterStart = false
                    if (_uiState.value.flashMode == FlashMode.ON) {
                        cameraController.setTorchEnabled(false)
                    }
                    _uiState.update { it.copy(isRecording = false) }
                    viewModelScope.launch(Dispatchers.IO) {
                        try {
                            videoRecorder.stop()
                        } finally {
                            withContext(Dispatchers.Main) {
                                soundPlayer.mutedForRecording = false
                            }
                        }
                    }
                    return@withContext
                }

                val encSurface = videoRecorder.inputSurface
                if (encSurface != null) {
                    glRenderer.attachVideoEncoderSurface(encSurface, recW, recH, bakeXpanBars = bakeBars)
                }
                recordingTimerJob?.cancel()
                recordingTimerJob = viewModelScope.launch {
                    val startMs = SystemClock.elapsedRealtime()
                    while (true) {
                        delay(1000L)
                        val sec = (SystemClock.elapsedRealtime() - startMs) / 1000L
                        _recordingElapsedSec.value = sec
                    }
                }
            }
        }
    }

    fun stopVideoRecording() {
        if (!_uiState.value.isRecording && !isStartingRecording) return
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        if (_uiState.value.flashMode == FlashMode.ON) {
            cameraController.setTorchEnabled(false)
        }
        _recordingElapsedSec.value = 0L
        _uiState.update { it.copy(isRecording = false) }

        if (isStartingRecording) {
            pendingStopAfterStart = true
            return
        }

        glRenderer.detachVideoEncoderSurface()
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                videoRecorder.stop()
            } finally {
                withContext(Dispatchers.Main) {
                    soundPlayer.mutedForRecording = false
                }
            }
            val (uri, ok) = result
            withContext(Dispatchers.Main) {
                if (ok && uri != null) {
                    _uiState.update { it.copy(lastMediaUri = uri) }
                    _toasts.tryEmit("Saved to Movies/CubeCam")
                } else {
                    _toasts.tryEmit("Recording too short")
                }
            }
        }
    }

    // --- Live LUT Drawer Actions ---

    fun toggleLutDrawer() {
        glRenderer.pauseHistogramFor(500L)
        _uiState.update { it.copy(isLutDrawerOpen = !it.isLutDrawerOpen, isSettingsOpen = false) }
    }

    fun selectNoneLut() {
        glRenderer.pauseHistogramFor(500L)
        lastAppliedLutId = null
        glRenderer.setLut(null)
        viewModelScope.launch { settingsRepo.setActiveLutId(null) }
    }

    fun selectLutPreset(preset: LutPreset) {
        applyLutPreset(preset, persist = true)
    }

    private fun applyLutPreset(preset: LutPreset, persist: Boolean) {
        viewModelScope.launch {
            val lut = lutRepo.loadCubeLut(preset)
            if (lut != null) {
                lastAppliedLutId = preset.id
                glRenderer.setLut(lut)
                if (persist) settingsRepo.setActiveLutId(preset.id)
            } else {
                _toasts.tryEmit("Could not load ${preset.name}")
            }
        }
    }

    fun importCubeFile(uri: Uri) {
        viewModelScope.launch {
            val result = lutRepo.importCubeUri(uri)
            result.onSuccess { (preset, lut) ->
                val updatedList = lutRepo.loadPresets()
                _uiState.update { it.copy(lutPresets = updatedList) }
                lastAppliedLutId = preset.id
                glRenderer.setLut(lut)
                settingsRepo.setActiveLutId(preset.id)
                _toasts.tryEmit("Imported ${preset.name} (${preset.size}³)")
            }.onFailure { err ->
                _toasts.tryEmit("Invalid .cube: ${err.message ?: "parse error"}")
            }
        }
    }

    fun requestDeleteLut(preset: LutPreset) {
        if (preset.isBuiltIn) return
        _uiState.update { it.copy(pendingDeleteLut = preset) }
    }

    fun dismissDeleteLut() {
        _uiState.update { it.copy(pendingDeleteLut = null) }
    }

    fun confirmDeleteLut() {
        val target = _uiState.value.pendingDeleteLut ?: return
        _uiState.update { it.copy(pendingDeleteLut = null) }
        viewModelScope.launch {
            val remaining = lutRepo.deletePreset(target.id)
            val wasActive = _uiState.value.settings.activeLutId == target.id
            _uiState.update { it.copy(lutPresets = remaining) }
            if (wasActive) {
                lastAppliedLutId = null
                glRenderer.setLut(null)
                settingsRepo.setActiveLutId(null)
            }
        }
    }

    // --- Settings Sheet Actions ---

    fun openSettings() {
        _uiState.update { it.copy(isSettingsOpen = true, isLutDrawerOpen = false) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(isSettingsOpen = false) }
    }

    fun setVideoResolution(res: VideoResolution) {
        viewModelScope.launch { settingsRepo.setVideoResolution(res) }
        val st = cameraSurfaceTexture ?: return
        if (!_uiState.value.isRecording) {
            cameraController.openCamera(
                surfaceTexture = st,
                front = cameraController.isFrontCamera,
                eis = _uiState.value.settings.eisEnabled,
                targetWidth = res.width,
                targetHeight = res.height,
                fps = _uiState.value.settings.videoFps.fps,
                forceReopen = true,
                onStreamSizeSelected = { size, _ ->
                    glRenderer.updateStreamSize(size.width, size.height)
                    _uiState.update { it.copy(actualVideoFps = cameraController.actualFps) }
                }
            )
        }
    }

    fun setVideoFps(fps: VideoFps) {
        viewModelScope.launch { settingsRepo.setVideoFps(fps) }
        cameraController.setTargetFps(fps.fps) { actual ->
            _uiState.update { it.copy(actualVideoFps = actual) }
            if (actual < fps.fps) {
                _toasts.tryEmit("Camera supports up to ${actual}fps on this lens")
            }
        }
    }

    fun setVideoBitrate(mbps: Int) {
        viewModelScope.launch { settingsRepo.setBitrateMbps(mbps) }
    }

    fun cycleFlashMode() {
        val state = _uiState.value
        if (!state.flashSupported) return
        glRenderer.pauseHistogramFor(400L)
        val next = when (state.flashMode) {
            FlashMode.OFF -> FlashMode.ON
            FlashMode.ON -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _uiState.update { it.copy(flashMode = next) }
        val torchOn = next == FlashMode.TORCH || (next == FlashMode.ON && state.isRecording)
        cameraController.setTorchEnabled(torchOn)
        soundPlayer.playToggleClick()
        val label = when (next) {
            FlashMode.OFF -> "Flash OFF"
            FlashMode.ON -> "Flash ON"
            FlashMode.TORCH -> "Torch ON"
        }
        _toasts.tryEmit(label)
    }

    fun setPreviewResolution(res: PreviewResolution) {
        glRenderer.updatePreviewSize(res.width, res.height)
        viewModelScope.launch { settingsRepo.setPreviewResolution(res) }
    }

    fun setCompositionGuide(guide: CompositionGuide) {
        glRenderer.xpanEnabled = (guide == CompositionGuide.XPAN_65_24)
        viewModelScope.launch { settingsRepo.setCompositionGuide(guide) }
    }

    fun setSelfTimer(timer: SelfTimerOption) {
        viewModelScope.launch { settingsRepo.setSelfTimer(timer) }
    }

    fun setMirrorFrontCamera(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setMirrorFrontCamera(enabled) }
    }

    fun setAudioEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAudioEnabled(enabled) }
    }

    fun toggleEis() {
        glRenderer.pauseHistogramFor(600L)
        val next = !_uiState.value.settings.eisEnabled
        glRenderer.eisEnabled = next
        if (next && isResumed) {
            lastStabilizerActive = true
            motionStabilizer.start()
            _toasts.tryEmit("${motionStabilizer.modeLabel} ON")
        } else {
            lastStabilizerActive = false
            motionStabilizer.stop()
            _toasts.tryEmit("EIS OFF")
        }
        soundPlayer.playToggleClick()
        cameraController.setEisEnabled(next)
        viewModelScope.launch { settingsRepo.setEisEnabled(next) }
    }

    override fun onCleared() {
        super.onCleared()
        recordingTimerJob?.cancel()
        selfTimerJob?.cancel()
        motionStabilizer.release()
        if (_uiState.value.isRecording) {
            videoRecorder.stop()
        }
        cameraController.release()
        glRenderer.release()
        soundPlayer.mutedForRecording = false
        soundPlayer.release()
    }
}
