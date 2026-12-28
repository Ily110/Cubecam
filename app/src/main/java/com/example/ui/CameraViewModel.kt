package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.Camera2Controller
import com.example.camera.MediaStoreSaver
import com.example.camera.VideoRecorder
import com.example.data.CameraSettings
import com.example.data.CompositionGuide
import com.example.data.PreviewResolution
import com.example.data.SettingsRepository
import com.example.data.WhiteBalancePreset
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

enum class ManualDialType { EV, WB, LUT }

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
    val isShutterBlinkVisible: Boolean = false,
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
    val pendingDeleteLut: LutPreset? = null,
    val cameraError: String? = null
)

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    private val lutRepo = LutRepository(application)
    private val videoRecorder = VideoRecorder(application)
    private val soundPlayer = ShutterSoundPlayer()

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    private var cameraSurfaceTexture: SurfaceTexture? = null
    private var recordingTimerJob: Job? = null
    private var hasCameraPermission = false
    private var hasAudioPermission = false
    private var isResumed = false
    private var displayRotationDegrees = 0
    private var focusSeq = 0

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
                focusPoint = if (!afLocked) null else state.focusPoint
            )
        }
    }

    private fun cameraControllerZoomMin(): Float = runCatching { cameraController.minZoomRatio }.getOrDefault(1f)
    private fun cameraControllerZoomMax(): Float = runCatching { cameraController.maxZoomRatio }.getOrDefault(4f)
    private fun cameraControllerEvMin(): Float = runCatching { cameraController.minEvStops }.getOrDefault(-2f)
    private fun cameraControllerEvMax(): Float = runCatching { cameraController.maxEvStops }.getOrDefault(2f)

    val glRenderer = LutCameraRenderer(
        onCameraTextureReady = { st ->
            cameraSurfaceTexture = st
            if (hasCameraPermission && isResumed) {
                openCameraInternal()
            }
        }
    )

    init {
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
                _uiState.update { cur ->
                    cur.copy(
                        settings = saved,
                        lutIntensity = saved.lutIntensity
                    )
                }
                glRenderer.lutIntensity = saved.lutIntensity
                glRenderer.xpanEnabled = (saved.compositionGuide == CompositionGuide.XPAN_65_24)
                cameraController.setEisEnabled(saved.eisEnabled)

                val presets = _uiState.value.lutPresets
                if (presets.isNotEmpty()) {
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
    }

    fun onSensorRotationChanged(iconRotationDeg: Float) {
        if (_uiState.value.sensorRotationDeg != iconRotationDeg) {
            _uiState.update { it.copy(sensorRotationDeg = iconRotationDeg) }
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
        if (hasCameraPermission && cameraSurfaceTexture != null) {
            openCameraInternal()
        }
    }

    fun onAppPaused() {
        isResumed = false
        if (_uiState.value.isRecording) {
            stopVideoRecording()
        }
        cameraController.close()
    }

    private fun openCameraInternal() {
        val st = cameraSurfaceTexture ?: return
        if (cameraController.isCameraActiveFor(cameraController.isFrontCamera)) return
        val eis = _uiState.value.settings.eisEnabled
        cameraController.openCamera(
            surfaceTexture = st,
            front = cameraController.isFrontCamera,
            eis = eis,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = cameraController.isFrontCamera
                _uiState.update {
                    it.copy(
                        minZoomRatio = cameraController.minZoomRatio,
                        maxZoomRatio = cameraController.maxZoomRatio,
                        minEvStops = cameraController.minEvStops,
                        maxEvStops = cameraController.maxEvStops,
                        evStops = it.evStops.coerceIn(cameraController.minEvStops, cameraController.maxEvStops),
                        zoomRatio = it.zoomRatio.coerceIn(cameraController.minZoomRatio, cameraController.maxZoomRatio)
                    )
                }
            }
        )
    }

    fun switchCamera() {
        if (_uiState.value.isRecording) return
        val st = cameraSurfaceTexture ?: return
        val nextFront = !cameraController.isFrontCamera
        cameraController.setZoomRatio(1.0f)
        cameraController.openCamera(
            surfaceTexture = st,
            front = nextFront,
            eis = _uiState.value.settings.eisEnabled,
            forceReopen = true,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = nextFront
                _uiState.update {
                    it.copy(
                        zoomRatio = 1.0f,
                        minZoomRatio = cameraController.minZoomRatio,
                        maxZoomRatio = cameraController.maxZoomRatio
                    )
                }
            }
        )
        _uiState.update { it.copy(focusPoint = null, afLocked = false, zoomRatio = 1.0f) }
    }

    fun retryOpenCamera() {
        val st = cameraSurfaceTexture ?: return
        _uiState.update { it.copy(cameraError = null) }
        cameraController.openCamera(
            surfaceTexture = st,
            front = cameraController.isFrontCamera,
            eis = _uiState.value.settings.eisEnabled,
            forceReopen = true,
            onStreamSizeSelected = { size, _ ->
                glRenderer.updateStreamSize(size.width, size.height)
                glRenderer.isFrontCamera = cameraController.isFrontCamera
            }
        )
    }

    // --- Hardware Zoom Actions ---

    fun setZoomRatio(targetZoom: Float) {
        val minZ = _uiState.value.minZoomRatio
        val maxZ = _uiState.value.maxZoomRatio
        val clamped = targetZoom.coerceIn(minZ, maxZ)
        cameraController.setZoomRatio(clamped)
        _uiState.update { it.copy(zoomRatio = clamped) }
    }

    fun cycleQuickZoom() {
        val cur = _uiState.value.zoomRatio
        val maxZ = _uiState.value.maxZoomRatio
        val next = when {
            cur < 1.5f && maxZ >= 2.0f -> 2.0f
            cur < 2.5f && maxZ >= 3.0f -> 3.0f
            else -> 1.0f
        }
        setZoomRatio(next)
    }

    // --- Manual Tap-to-Open Hemisphere Dial Actions ---

    fun toggleDial(type: ManualDialType) {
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
        cameraController.setEvAdjusting(false)
        _uiState.update { it.copy(activeDial = null) }
        if (closing == ManualDialType.LUT) {
            viewModelScope.launch {
                settingsRepo.setLutIntensity(_uiState.value.lutIntensity)
            }
        }
    }

    fun onDialDragStarted() {
        if (_uiState.value.activeDial == ManualDialType.EV) {
            cameraController.setEvAdjusting(true)
        }
    }

    fun onDialDragFinished() {
        closeDial()
    }

    /** Real Camera2 hardware exposure compensation — ZERO fake shader darkening! */
    fun setEvStops(ev: Float) {
        val minEv = _uiState.value.minEvStops
        val maxEv = _uiState.value.maxEvStops
        val clamped = (kotlin.math.round(ev * 10f) / 10f).coerceIn(minEv, maxEv)
        if (clamped == _uiState.value.evStops) return
        glRenderer.evStops = 0f
        cameraController.setExposureCompensationStops(clamped)
        _uiState.update { it.copy(evStops = clamped) }
    }

    fun setWhiteBalance(preset: WhiteBalancePreset) {
        if (preset == _uiState.value.wbPreset) return
        glRenderer.wbKelvin = preset.kelvin
        _uiState.update { it.copy(wbPreset = preset) }
    }

    fun setLutIntensity(intensity: Float) {
        val clamped = (kotlin.math.round(intensity * 100f) / 100f).coerceIn(0f, 1f)
        if (clamped == _uiState.value.lutIntensity) return
        glRenderer.lutIntensity = clamped
        _uiState.update { it.copy(lutIntensity = clamped) }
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
    }

    fun unlockFocus() {
        _uiState.update { it.copy(focusPoint = null, afLocked = false) }
        cameraController.unlockFocus()
    }

    // --- Capture & Recording ---

    fun setCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecording) return
        _uiState.update { it.copy(captureMode = mode) }
    }

    fun onShutterTap() {
        val state = _uiState.value
        if (state.isRecording) {
            stopVideoRecording()
            return
        }
        if (state.captureMode == CaptureMode.VIDEO) {
            startVideoRecording()
        } else {
            captureStillPhoto()
        }
    }

    fun onShutterLongPressStart() {
        if (!_uiState.value.isRecording) {
            startVideoRecording()
        }
    }

    fun onShutterLongPressEnd() {
        if (_uiState.value.isRecording && _uiState.value.captureMode == CaptureMode.PHOTO) {
            stopVideoRecording()
        }
    }

    fun onVolumeShutterPressed() {
        if (_uiState.value.isRecording) {
            stopVideoRecording()
        } else {
            captureStillPhoto()
        }
    }

    fun captureStillPhoto() {
        if (_uiState.value.isCapturingPhoto) return
        _uiState.update { it.copy(isCapturingPhoto = true, isShutterBlinkVisible = true) }
        soundPlayer.playShutter()

        viewModelScope.launch {
            delay(80L)
            _uiState.update { it.copy(isShutterBlinkVisible = false) }
        }

        val stream = cameraController.streamSize
        val capW = maxOf(stream.width, stream.height).coerceAtLeast(1280)
        val capH = minOf(stream.width, stream.height).coerceAtLeast(720)
        val isPortraitScreen = displayRotationDegrees == 0 || displayRotationDegrees == 180
        val isXpan = _uiState.value.settings.compositionGuide == CompositionGuide.XPAN_65_24

        // True XPan panoramic JPEG crop matching the phone's physical bar orientation:
        // Portrait = vertical 24:65 (708 x 1920), Landscape = horizontal 65:24 (1920 x 708)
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
                    isFrontCamera = false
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
        if (_uiState.value.isRecording) return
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

        // True native 65:24 XPan video (1920x704 mod-16 H.264) in Landscape,
        // with automatic fallback to 1080p baked matte bars so EVERY phone records real XPan!
        var recW: Int
        var recH: Int
        var bakeBars = false
        var started: Boolean

        if (isXpan && !isPortrait) {
            // Try genuine native 65:24 ultrawide H.264 first (1920x704)
            recW = (longEdge / 16) * 16
            recH = ((longEdge / LutCameraRenderer.XPAN_ASPECT).toInt() / 16) * 16
            started = videoRecorder.start(
                width = recW,
                height = recH,
                bitrateMbps = settings.videoBitrateMbps,
                fps = 30,
                recordAudio = recordAudio,
                orientationHint = 0
            )
            if (!started) {
                // Safe universal fallback: 1080p with baked-in cinema matte bars
                recW = longEdge
                recH = shortEdge
                bakeBars = true
                started = videoRecorder.start(
                    width = recW,
                    height = recH,
                    bitrateMbps = settings.videoBitrateMbps,
                    fps = 30,
                    recordAudio = recordAudio,
                    orientationHint = 0
                )
            }
        } else {
            recW = if (isPortrait) shortEdge else longEdge
            recH = if (isPortrait) longEdge else shortEdge
            bakeBars = isXpan // Bake real 65:24 cinema matte bars in Portrait XPan recordings
            started = videoRecorder.start(
                width = recW,
                height = recH,
                bitrateMbps = settings.videoBitrateMbps,
                fps = 30,
                recordAudio = recordAudio,
                orientationHint = 0
            )
        }

        if (!started) {
            _toasts.tryEmit("Could not start video recording")
            return
        }

        val encSurface = videoRecorder.inputSurface
        if (encSurface != null) {
            glRenderer.attachVideoEncoderSurface(encSurface, recW, recH, bakeXpanBars = bakeBars)
        }
        soundPlayer.playStartRecord()
        _uiState.update { it.copy(isRecording = true, recordingElapsedSec = 0L) }

        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            while (true) {
                delay(500L)
                val sec = (System.currentTimeMillis() - startMs) / 1000L
                _uiState.update { it.copy(recordingElapsedSec = sec) }
            }
        }
    }

    fun stopVideoRecording() {
        if (!_uiState.value.isRecording) return
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        glRenderer.detachVideoEncoderSurface()
        soundPlayer.playStopRecord()
        _uiState.update { it.copy(isRecording = false, recordingElapsedSec = 0L) }

        viewModelScope.launch(Dispatchers.IO) {
            val (uri, ok) = videoRecorder.stop()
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
        _uiState.update { it.copy(isLutDrawerOpen = !it.isLutDrawerOpen, isSettingsOpen = false) }
    }

    fun selectNoneLut() {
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

    fun setVideoBitrate(mbps: Int) {
        viewModelScope.launch { settingsRepo.setBitrateMbps(mbps) }
    }

    fun setPreviewResolution(res: PreviewResolution) {
        glRenderer.updatePreviewSize(res.width, res.height)
        viewModelScope.launch { settingsRepo.setPreviewResolution(res) }
    }

    fun setCompositionGuide(guide: CompositionGuide) {
        glRenderer.xpanEnabled = (guide == CompositionGuide.XPAN_65_24)
        viewModelScope.launch { settingsRepo.setCompositionGuide(guide) }
    }

    fun setAudioEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAudioEnabled(enabled) }
    }

    fun toggleEis() {
        val next = !_uiState.value.settings.eisEnabled
        cameraController.setEisEnabled(next)
        viewModelScope.launch { settingsRepo.setEisEnabled(next) }
    }

    override fun onCleared() {
        super.onCleared()
        recordingTimerJob?.cancel()
        if (_uiState.value.isRecording) {
            videoRecorder.stop()
        }
        cameraController.release()
        glRenderer.release()
        soundPlayer.release()
    }
}
