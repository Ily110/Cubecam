package com.example.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.abs

/**
 * Lightweight native Camera2 controller tuned for Exynos 850 (Samsung Galaxy F12):
 * - Single 1080p SurfaceTexture feeding the OpenGL ES 3.0 live LUT engine.
 * - Continuous live AE (CONTROL_AE_LOCK = false) so EV bias re-meters dynamically when zooming or panning.
 * - Continuous video AF (CONTROL_AF_MODE_CONTINUOUS_VIDEO).
 * - Focus-only tap lock (FLAG_AF via CONTROL_AF_REGIONS while keeping AE live).
 * - Instant live hardware EIS toggle (CONTROL_VIDEO_STABILIZATION_MODE).
 */
class Camera2Controller(
    context: Context,
    private val onStateChanged: (aeLocked: Boolean, afLocked: Boolean, error: String?) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val camThread = HandlerThread("CubeCamCam2")
    private lateinit var camHandler: Handler

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var requestBuilder: CaptureRequest.Builder? = null
    private var targetSurface: Surface? = null
    private var activeCharacteristics: CameraCharacteristics? = null
    private var activeArrayRect: Rect? = null

    var isFrontCamera: Boolean = false
        private set
    var sensorOrientation: Int = 90
        private set
    var streamSize: Size = Size(1920, 1080)
        private set
    var eisSupported: Boolean = false
        private set
    var flashSupported: Boolean = false
        private set
    var minZoomRatio: Float = 1.0f
        private set
    var maxZoomRatio: Float = 4.0f
        private set
    var minEvIndex: Int = -20
        private set
    var maxEvIndex: Int = 20
        private set
    var evStepFloat: Float = 0.1f
        private set
    var minEvStops: Float = -2.0f
        private set
    var maxEvStops: Float = 2.0f
        private set
    var evSupported: Boolean = false
        private set
    var actualFps: Int = 30
        private set
    var manualSensorSupported: Boolean = false
        private set
    var minIso: Int = 100
        private set
    var maxIso: Int = 3200
        private set
    var minExposureTimeNs: Long = 250_000L // 1/4000s
        private set
    var maxExposureTimeNs: Long = 250_000_000L // 1/4s capped for live viewfinder
        private set
    var availableIsoSteps: List<Int> = DEFAULT_ISO_STEPS
        private set
    var availableShutterStepsNs: List<Long> = DEFAULT_SHUTTER_STEPS_NS
        private set
    var apertureSupported: Boolean = false
        private set
    var availableApertures: List<Float> = emptyList()
        private set
    var currentAperture: Float? = null
        private set

    @Volatile private var targetVideoWidth: Int = 1920
    @Volatile private var targetVideoHeight: Int = 1080
    @Volatile private var targetFps: Int = 30
    @Volatile private var currentEvIndex: Int = 0
    @Volatile private var evAdjusting: Boolean = false
    @Volatile private var currentZoomRatio: Float = 1.0f
    @Volatile private var manualIso: Int? = null
    @Volatile private var manualShutterNs: Long? = null
    @Volatile private var lastAutoIso: Int = 200
    @Volatile private var lastAutoExposureNs: Long = 16_666_666L
    @Volatile private var lastZoomApplyMs: Long = 0L
    @Volatile private var lastExposureApplyMs: Long = 0L
    @Volatile private var eisEnabled: Boolean = true
    @Volatile private var torchEnabled: Boolean = false
    /** Only enable HAL multi-frame EIS when our real-time GL MotionStabilizer has no sensor. */
    @Volatile var useHalEis: Boolean = false
    @Volatile private var aeLocked: Boolean = false
    @Volatile private var afLocked: Boolean = false
    @Volatile private var isOpeningOrOpen: Boolean = false
    @Volatile private var activeCamId: String? = null
    @Volatile private var openGeneration: Long = 0L
    @Volatile private var closedExplicitly: Boolean = false
    private var retryCount: Int = 0
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var focusTriggerPending = false

    private val applyPendingZoomRunnable = Runnable {
        lastZoomApplyMs = SystemClock.uptimeMillis()
        val session = captureSession ?: return@Runnable
        val builder = requestBuilder ?: return@Runnable
        applyZoomToBuilder(builder, currentZoomRatio)
        val isManualExp = manualSensorSupported && (manualIso != null || manualShutterNs != null)
        if (!isManualExp) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            applyEvToBuilder(builder, currentEvIndex)
        }
        runCatching {
            session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
        }
    }
    private val applyPendingExposureRunnable = Runnable {
        lastExposureApplyMs = SystemClock.uptimeMillis()
        val session = captureSession ?: return@Runnable
        val builder = requestBuilder ?: return@Runnable
        applyExposureModeToBuilder(builder)
        applyApertureToBuilder(builder)
        runCatching {
            session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
        }
    }

    private fun scheduleZoomApply() {
        if (!::camHandler.isInitialized) return
        val elapsed = SystemClock.uptimeMillis() - lastZoomApplyMs
        val delayMs = (ZOOM_THROTTLE_MS - elapsed).coerceAtLeast(0L)
        camHandler.removeCallbacks(applyPendingZoomRunnable)
        if (delayMs == 0L) {
            camHandler.post(applyPendingZoomRunnable)
        } else {
            camHandler.postDelayed(applyPendingZoomRunnable, delayMs)
        }
    }

    private fun scheduleExposureApply() {
        if (!::camHandler.isInitialized) return
        val elapsed = SystemClock.uptimeMillis() - lastExposureApplyMs
        val delayMs = (EXPOSURE_THROTTLE_MS - elapsed).coerceAtLeast(0L)
        camHandler.removeCallbacks(applyPendingExposureRunnable)
        if (delayMs == 0L) {
            camHandler.post(applyPendingExposureRunnable)
        } else {
            camHandler.postDelayed(applyPendingExposureRunnable, delayMs)
        }
    }

    fun isCameraActiveFor(front: Boolean): Boolean {
        return isOpeningOrOpen && isFrontCamera == front && !closedExplicitly
    }

    fun start() {
        if (!camThread.isAlive) {
            camThread.start()
            camHandler = Handler(camThread.looper)
        }
    }

    @SuppressLint("MissingPermission")
    fun openCamera(
        surfaceTexture: SurfaceTexture,
        front: Boolean = false,
        eis: Boolean = true,
        targetWidth: Int = targetVideoWidth,
        targetHeight: Int = targetVideoHeight,
        fps: Int = targetFps,
        forceReopen: Boolean = false,
        onStreamSizeSelected: (Size, Int) -> Unit = { _, _ -> }
    ) {
        if (!::camHandler.isInitialized) start()
        val sizeChanged = (targetWidth != targetVideoWidth || targetHeight != targetVideoHeight)
        targetVideoWidth = targetWidth
        targetVideoHeight = targetHeight
        targetFps = fps
        if (!forceReopen && !sizeChanged && isOpeningOrOpen && isFrontCamera == front && currentSurfaceTexture === surfaceTexture && !closedExplicitly) {
            return
        }
        currentSurfaceTexture = surfaceTexture
        isFrontCamera = front
        eisEnabled = eis
        closedExplicitly = false
        val gen = ++openGeneration

        camHandler.post {
            if (gen != openGeneration || closedExplicitly) return@post
            openInternal(gen, surfaceTexture, front, onStreamSizeSelected)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openInternal(
        gen: Long,
        surfaceTexture: SurfaceTexture,
        front: Boolean,
        onStreamSizeSelected: (Size, Int) -> Unit
    ) {
        closeInternal(preserveGeneration = true)
        isOpeningOrOpen = true
        try {
            val camId = chooseCameraId(front)
                ?: run {
                    isOpeningOrOpen = false
                    onStateChanged(false, false, "No camera found")
                    return
                }
            activeCamId = camId
            val chars = cameraManager.getCameraCharacteristics(camId)
            activeCharacteristics = chars
            activeArrayRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            // Read hardware zoom range cleanly for API 30+ (Galaxy F12) and legacy API 24-29
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val zRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                minZoomRatio = zRange?.lower ?: 1.0f
                maxZoomRatio = (zRange?.upper ?: 4.0f).coerceAtMost(8.0f)
            } else {
                minZoomRatio = 1.0f
                maxZoomRatio = (chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f)
                    .coerceIn(1.0f, 8.0f)
            }
            currentZoomRatio = currentZoomRatio.coerceIn(minZoomRatio, maxZoomRatio)

            // Read REAL hardware EV compensation range & step (e.g. Exynos 850: -20..+20 at 0.1 EV)
            val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            if (aeRange != null && aeStep != null && aeRange.upper > aeRange.lower && aeStep.denominator != 0) {
                minEvIndex = aeRange.lower
                maxEvIndex = aeRange.upper
                evStepFloat = aeStep.toFloat().coerceAtLeast(0.01f)
                minEvStops = minEvIndex * evStepFloat
                maxEvStops = maxEvIndex * evStepFloat
                evSupported = true
            } else {
                minEvIndex = 0
                maxEvIndex = 0
                evStepFloat = 0.1f
                minEvStops = -2.0f
                maxEvStops = 2.0f
                evSupported = false
            }
            currentEvIndex = currentEvIndex.coerceIn(minEvIndex, maxEvIndex)

            // Read REAL hardware manual sensor capabilities (ISO & Shutter Speed)
            // Support devices exposing MANUAL_SENSOR OR CONTROL_AE_MODE_OFF with valid sensor ranges
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            val hasManualCap = caps?.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
            ) == true
            val aeModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
            val hasAeOff = aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_OFF) == true
            val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            if ((hasManualCap || hasAeOff) && isoRange != null && expRange != null &&
                isoRange.upper > isoRange.lower && expRange.upper > expRange.lower
            ) {
                manualSensorSupported = true
                minIso = isoRange.lower.coerceAtLeast(16)
                maxIso = isoRange.upper.coerceAtLeast(minIso)
                minExposureTimeNs = expRange.lower.coerceAtLeast(100_000L)
                // Cap manual shutter at 1/4s so live viewfinder never freezes
                maxExposureTimeNs = expRange.upper.coerceAtMost(250_000_000L)
                    .coerceAtLeast(minExposureTimeNs)
                availableIsoSteps = buildIsoSteps(minIso, maxIso)
                availableShutterStepsNs = buildShutterSteps(minExposureTimeNs, maxExposureTimeNs)
            } else {
                manualSensorSupported = false
                minIso = 100
                maxIso = 3200
                minExposureTimeNs = 250_000L
                maxExposureTimeNs = 250_000_000L
                availableIsoSteps = DEFAULT_ISO_STEPS
                availableShutterStepsNs = DEFAULT_SHUTTER_STEPS_NS
            }
            manualIso = manualIso?.coerceIn(minIso, maxIso)
            manualShutterNs = manualShutterNs?.coerceIn(minExposureTimeNs, maxExposureTimeNs)

            // Read REAL hardware variable aperture list (2+ f-stops = variable aperture supported)
            val rawApertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
                ?.filter { it > 0f }
                ?.distinct()
                ?.sorted()
                ?: emptyList()
            availableApertures = rawApertures
            apertureSupported = rawApertures.size > 1
            currentAperture = rawApertures.firstOrNull()

            val stabModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            eisSupported = stabModes?.contains(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            ) == true
            flashSupported = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val choices = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
            streamSize = pickBestSizeFor(choices, targetVideoWidth, targetVideoHeight)
            surfaceTexture.setDefaultBufferSize(streamSize.width, streamSize.height)
            onStreamSizeSelected(streamSize, sensorOrientation)

            cameraManager.openCamera(
                camId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (gen != openGeneration || closedExplicitly) {
                            runCatching { camera.close() }
                            return
                        }
                        retryCount = 0
                        cameraDevice = camera
                        createSession(gen, camera, surfaceTexture, front, onStreamSizeSelected)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        val isCurrent = (cameraDevice === camera) || (gen == openGeneration)
                        runCatching { camera.close() }
                        if (cameraDevice === camera) cameraDevice = null
                        if (isCurrent) {
                            isOpeningOrOpen = false
                            scheduleRetryIfAppropriate(gen, surfaceTexture, front, onStreamSizeSelected)
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        val isCurrent = (cameraDevice === camera) || (gen == openGeneration)
                        runCatching { camera.close() }
                        if (cameraDevice === camera) cameraDevice = null
                        if (isCurrent) {
                            isOpeningOrOpen = false
                            if (error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE) {
                                scheduleRetryIfAppropriate(gen, surfaceTexture, front, onStreamSizeSelected)
                            } else {
                                onStateChanged(false, false, "Camera error $error")
                            }
                        }
                    }
                },
                camHandler
            )
        } catch (e: android.hardware.camera2.CameraAccessException) {
            isOpeningOrOpen = false
            if (e.reason == android.hardware.camera2.CameraAccessException.CAMERA_DISCONNECTED ||
                e.reason == android.hardware.camera2.CameraAccessException.CAMERA_IN_USE
            ) {
                Log.w(TAG, "openCamera transient ${e.reason}, retrying")
                scheduleRetryIfAppropriate(gen, surfaceTexture, front, onStreamSizeSelected)
            } else {
                Log.e(TAG, "openCamera failed", e)
                onStateChanged(false, false, e.message ?: "Camera unavailable")
            }
        } catch (t: Throwable) {
            isOpeningOrOpen = false
            Log.e(TAG, "openCamera failed", t)
            onStateChanged(false, false, t.message ?: "Camera unavailable")
        }
    }

    private fun scheduleRetryIfAppropriate(
        gen: Long,
        surfaceTexture: SurfaceTexture,
        front: Boolean,
        onStreamSizeSelected: (Size, Int) -> Unit
    ) {
        if (closedExplicitly || gen != openGeneration || retryCount >= 2) return
        retryCount++
        val delayMs = 400L * retryCount
        camHandler.postDelayed({
            if (!closedExplicitly && gen == openGeneration) {
                openInternal(gen, surfaceTexture, front, onStreamSizeSelected)
            }
        }, delayMs)
    }

    fun switchCamera() {
        val st = currentSurfaceTexture ?: return
        openCamera(st, front = !isFrontCamera, eis = eisEnabled, forceReopen = true)
    }

    private fun createSession(
        gen: Long,
        camera: CameraDevice,
        surfaceTexture: SurfaceTexture,
        front: Boolean,
        onStreamSizeSelected: (Size, Int) -> Unit
    ) {
        if (gen != openGeneration || closedExplicitly || cameraDevice !== camera) {
            runCatching { camera.close() }
            return
        }
        try {
            val surf = Surface(surfaceTexture)
            targetSurface = surf
            val builder = try {
                camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            } catch (e: android.hardware.camera2.CameraAccessException) {
                if (e.reason == android.hardware.camera2.CameraAccessException.CAMERA_DISCONNECTED) {
                    throw e
                }
                camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            }.apply {
                addTarget(surf)
                // Continuous video AF by default
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AE_LOCK, false)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.CONTROL_AWB_LOCK, false)
                pickTargetFpsRange(targetFps)?.let {
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it)
                    actualFps = it.upper
                } ?: run { actualFps = 30 }
                set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    if (eisEnabled && eisSupported && useHalEis) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                    else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                )
                applyZoomToBuilder(this, currentZoomRatio)
                applyExposureModeToBuilder(this)
                applyApertureToBuilder(this)
                applyFlashToBuilder(this)
            }
            requestBuilder = builder
            aeLocked = false
            afLocked = false

            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(surf),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (gen != openGeneration || closedExplicitly || cameraDevice !== camera) {
                            runCatching { session.close() }
                            return
                        }
                        captureSession = session
                        runCatching {
                            session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
                        }
                        onStateChanged(false, false, null)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (gen == openGeneration && !closedExplicitly) {
                            onStateChanged(false, false, "Session configuration failed")
                        }
                    }
                },
                camHandler
            )
        } catch (e: android.hardware.camera2.CameraAccessException) {
            isOpeningOrOpen = false
            runCatching { camera.close() }
            if (cameraDevice === camera) cameraDevice = null
            if (e.reason == android.hardware.camera2.CameraAccessException.CAMERA_DISCONNECTED &&
                gen == openGeneration && !closedExplicitly
            ) {
                Log.w(TAG, "createSession disconnected transiently, retrying")
                scheduleRetryIfAppropriate(gen, surfaceTexture, front, onStreamSizeSelected)
            } else if (gen == openGeneration && !closedExplicitly) {
                Log.e(TAG, "createSession failed", e)
                onStateChanged(false, false, e.message ?: "Session error")
            }
        } catch (t: Throwable) {
            isOpeningOrOpen = false
            Log.e(TAG, "createSession failed", t)
            if (gen == openGeneration && !closedExplicitly) {
                onStateChanged(false, false, t.message ?: "Session error")
            }
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            if (manualIso == null) {
                result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { if (it > 0) lastAutoIso = it }
            }
            if (manualShutterNs == null) {
                result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { if (it > 0L) lastAutoExposureNs = it }
            }
            if (focusTriggerPending) {
                val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                ) {
                    focusTriggerPending = false
                    afLocked = true
                    onStateChanged(aeLocked, afLocked, null)
                }
            }
        }
    }

    fun lockAutoExposure() {
        // Auto-exposure stays continuously live so EV compensation dynamically adapts across zoom/pan.
        if (!::camHandler.isInitialized) return
        camHandler.post {
            if (manualIso != null || manualShutterNs != null) return@post
            val session = captureSession ?: return@post
            val builder = requestBuilder ?: return@post
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            applyEvToBuilder(builder, currentEvIndex)
            aeLocked = false
            runCatching {
                session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
            }
            onStateChanged(false, afLocked, null)
        }
    }

    /**
     * Real hardware Camera2 exposure compensation (adjusts sensor ISO / shutter speed via ISP).
     * Only issues a new repeating request when the integer hardware EV index actually changes.
     */
    fun setExposureCompensationStops(stops: Float) {
        if (!evSupported) return
        val targetIndex = kotlin.math.round(stops / evStepFloat).toInt()
            .coerceIn(minEvIndex, maxEvIndex)
        val wasManual = manualIso != null || manualShutterNs != null
        if (targetIndex == currentEvIndex && !evAdjusting && !wasManual && !aeLocked) return
        val changed = targetIndex != currentEvIndex || wasManual || aeLocked
        currentEvIndex = targetIndex
        manualIso = null
        manualShutterNs = null
        aeLocked = false
        if (!changed || !::camHandler.isInitialized) return
        scheduleExposureApply()
    }

    /** Real hardware Camera2 manual ISO (null = AUTO). Coalesced so dragging never lags! */
    fun setManualIso(iso: Int?) {
        val clamped = iso?.coerceIn(minIso, maxIso)
        if (clamped == manualIso) return
        manualIso = clamped
        if (!manualSensorSupported || !::camHandler.isInitialized) return
        aeLocked = false
        scheduleExposureApply()
    }

    /** Real hardware Camera2 manual Shutter Speed in nanoseconds (null = AUTO). Coalesced! */
    fun setManualShutterNs(exposureTimeNs: Long?) {
        val clamped = exposureTimeNs?.coerceIn(minExposureTimeNs, maxExposureTimeNs)
        if (clamped == manualShutterNs) return
        manualShutterNs = clamped
        if (!manualSensorSupported || !::camHandler.isInitialized) return
        aeLocked = false
        scheduleExposureApply()
    }

    /** Real hardware Camera2 variable aperture control (no-op when lens is fixed-aperture). */
    fun setAperture(fNumber: Float) {
        if (!apertureSupported) return
        val matched = availableApertures.minByOrNull { abs(it - fNumber) } ?: return
        if (currentAperture == matched) return
        currentAperture = matched
        if (!::camHandler.isInitialized) return
        scheduleExposureApply()
    }

    private fun applyApertureToBuilder(builder: CaptureRequest.Builder) {
        if (!apertureSupported) return
        val target = currentAperture ?: return
        if (target > 0f) {
            runCatching { builder.set(CaptureRequest.LENS_APERTURE, target) }
        }
    }

    private fun applyExposureModeToBuilder(builder: CaptureRequest.Builder) {
        val iso = manualIso
        val expNs = manualShutterNs
        if (manualSensorSupported && (iso != null || expNs != null)) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            // Clear stale EV bias so Samsung Exynos HAL never ignores manual exposure
            if (evSupported) {
                runCatching { builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0) }
            }
            val appliedIso = (iso ?: lastAutoIso).coerceIn(minIso, maxIso)
            val appliedExp = (expNs ?: lastAutoExposureNs).coerceIn(minExposureTimeNs, maxExposureTimeNs)
            val targetFrameDurNs = 1_000_000_000L / targetFps.coerceIn(15, 60)
            val frameDur = maxOf(appliedExp, targetFrameDurNs)
            // Relax fixed FPS cap when user selects shutter speeds slower than 1/targetFps
            if (appliedExp > targetFrameDurNs) {
                val neededFps = (1_000_000_000L / appliedExp).toInt().coerceAtLeast(1)
                pickSlowShutterFpsRange(neededFps)?.let {
                    runCatching { builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                }
            } else {
                pickTargetFpsRange(targetFps)?.let {
                    runCatching { builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                }
            }
            runCatching {
                builder.set(CaptureRequest.SENSOR_SENSITIVITY, appliedIso)
                builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, appliedExp)
                builder.set(CaptureRequest.SENSOR_FRAME_DURATION, frameDur)
            }
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
            pickTargetFpsRange(targetFps)?.let {
                runCatching { builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
            applyEvToBuilder(builder, currentEvIndex)
        }
    }

    private fun pickSlowShutterFpsRange(maxNeededFps: Int): Range<Int>? {
        val ranges = activeCharacteristics
            ?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return null
        return ranges.minByOrNull { it.lower } ?: ranges.firstOrNull { it.lower <= maxNeededFps }
    }

    fun setEvAdjusting(active: Boolean) {
        evAdjusting = active
    }

    private fun applyEvToBuilder(builder: CaptureRequest.Builder, evIndex: Int) {
        if (evSupported) {
            val clamped = evIndex.coerceIn(minEvIndex, maxEvIndex)
            runCatching {
                builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clamped)
            }
        }
    }

    fun setZoomRatio(zoom: Float) {
        val clamped = zoom.coerceIn(minZoomRatio, maxZoomRatio)
        if (abs(clamped - currentZoomRatio) < 0.004f) return
        currentZoomRatio = clamped
        scheduleZoomApply()
    }

    private fun applyZoomToBuilder(builder: CaptureRequest.Builder, zoom: Float) {
        val clamped = zoom.coerceIn(minZoomRatio, maxZoomRatio)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            runCatching { builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamped) }
        } else {
            val sensorRect = activeArrayRect ?: return
            val cropW = (sensorRect.width() / clamped).toInt().coerceAtLeast(16)
            val cropH = (sensorRect.height() / clamped).toInt().coerceAtLeast(16)
            val left = sensorRect.left + (sensorRect.width() - cropW) / 2
            val top = sensorRect.top + (sensorRect.height() - cropH) / 2
            builder.set(
                CaptureRequest.SCALER_CROP_REGION,
                Rect(left, top, left + cropW, top + cropH)
            )
        }
    }

    fun setEisEnabled(enabled: Boolean) {
        eisEnabled = enabled
        if (!::camHandler.isInitialized) return
        camHandler.post {
            val session = captureSession ?: return@post
            val builder = requestBuilder ?: return@post
            val mode = if (enabled && eisSupported && useHalEis) {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            } else {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            }
            builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, mode)
            runCatching {
                session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
            }
        }
    }

    /** Turns the rear camera LED torch on/off immediately on the active repeating session. */
    fun setTorchEnabled(enabled: Boolean, onApplied: () -> Unit = {}) {
        val target = enabled && flashSupported
        torchEnabled = target
        if (!::camHandler.isInitialized) {
            onApplied()
            return
        }
        camHandler.post {
            val session = captureSession
            val builder = requestBuilder
            if (session != null && builder != null) {
                applyFlashToBuilder(builder)
                runCatching {
                    session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
                }
            }
            onApplied()
        }
    }

    private fun applyFlashToBuilder(builder: CaptureRequest.Builder) {
        val mode = if (flashSupported && torchEnabled) {
            CaptureRequest.FLASH_MODE_TORCH
        } else {
            CaptureRequest.FLASH_MODE_OFF
        }
        runCatching {
            builder.set(CaptureRequest.FLASH_MODE, mode)
        }
    }

    /** Switches target video frame rate (24 / 30 / 60) live without interrupting preview. */
    fun setTargetFps(fps: Int, onResolved: (actualFps: Int) -> Unit = {}) {
        targetFps = fps
        if (!::camHandler.isInitialized) return
        camHandler.post {
            val range = pickTargetFpsRange(fps)
            val resolved = range?.upper ?: 30
            actualFps = resolved
            val session = captureSession
            val builder = requestBuilder
            if (session != null && builder != null && range != null) {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
                runCatching {
                    session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
                }
            }
            onResolved(resolved)
        }
    }

    /**
     * Focus-ONLY tap lock (FLAG_AF behavior):
     * Sets ONLY CONTROL_AF_REGIONS and triggers CONTROL_AF_TRIGGER_START while keeping
     * continuous variable AE active (CONTROL_AE_LOCK = false) with current EV bias.
     */
    fun tapToFocusOnly(normX: Float, normY: Float, displayRotationDegrees: Int) {
        if (!::camHandler.isInitialized) return
        camHandler.post {
            val session = captureSession ?: return@post
            val builder = requestBuilder ?: return@post
            val sensorRect = activeArrayRect ?: return@post

            // Convert normalized viewfinder coords (0..1) into sensor active array coords
            val (sx, sy) = mapToSensorCoords(normX, normY, displayRotationDegrees)
            val boxW = (sensorRect.width() * 0.14f).toInt().coerceAtLeast(80)
            val boxH = (sensorRect.height() * 0.14f).toInt().coerceAtLeast(80)
            val left = (sx * sensorRect.width() - boxW / 2f).toInt()
                .coerceIn(sensorRect.left, (sensorRect.right - boxW).coerceAtLeast(sensorRect.left))
            val top = (sy * sensorRect.height() - boxH / 2f).toInt()
                .coerceIn(sensorRect.top, (sensorRect.bottom - boxH).coerceAtLeast(sensorRect.top))
            val afRect = MeteringRectangle(left, top, boxW, boxH, MeteringRectangle.METERING_WEIGHT_MAX)

            // Keep manual ISO/SS untouched; otherwise keep live AE unlocked with current EV bias
            val isManualExp = manualSensorSupported && (manualIso != null || manualShutterNs != null)
            if (isManualExp) {
                applyExposureModeToBuilder(builder)
            } else {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
                applyEvToBuilder(builder, currentEvIndex)
                aeLocked = false
            }
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(afRect))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)

            focusTriggerPending = true
            afLocked = true

            runCatching {
                session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
                val triggerBuilder = cameraDevice?.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                targetSurface?.let { triggerBuilder?.addTarget(it) }
                triggerBuilder?.apply {
                    if (isManualExp) {
                        applyExposureModeToBuilder(this)
                    } else {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        set(CaptureRequest.CONTROL_AE_LOCK, false)
                        applyEvToBuilder(this, currentEvIndex)
                    }
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(afRect))
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                    set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        if (eisEnabled && eisSupported && useHalEis) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                        else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                    )
                    applyZoomToBuilder(this, currentZoomRatio)
                    applyApertureToBuilder(this)
                    applyFlashToBuilder(this)
                    session.capture(build(), captureCallback, camHandler)
                }
            }
            onStateChanged(aeLocked, afLocked, null)
        }
    }

    fun unlockFocus() {
        if (!::camHandler.isInitialized) return
        camHandler.post {
            val session = captureSession ?: return@post
            val builder = requestBuilder ?: return@post
            focusTriggerPending = false
            afLocked = false

            builder.set(CaptureRequest.CONTROL_AF_REGIONS, null)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            val isManualExp = manualSensorSupported && (manualIso != null || manualShutterNs != null)
            if (isManualExp) {
                applyExposureModeToBuilder(builder)
            } else {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                builder.set(CaptureRequest.CONTROL_AE_LOCK, false)
                applyEvToBuilder(builder, currentEvIndex)
                aeLocked = false
            }
            runCatching {
                val cancelReq = cameraDevice?.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)?.apply {
                    targetSurface?.let { addTarget(it) }
                    if (isManualExp) {
                        applyExposureModeToBuilder(this)
                    } else {
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                        set(CaptureRequest.CONTROL_AE_LOCK, false)
                        applyEvToBuilder(this, currentEvIndex)
                    }
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
                    set(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        if (eisEnabled && eisSupported && useHalEis) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                        else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
                    )
                    applyZoomToBuilder(this, currentZoomRatio)
                    applyApertureToBuilder(this)
                    applyFlashToBuilder(this)
                }
                if (cancelReq != null) session.capture(cancelReq.build(), captureCallback, camHandler)
                session.setRepeatingRequest(builder.build(), captureCallback, camHandler)
            }
            onStateChanged(aeLocked, false, null)
        }
    }

    private fun mapToSensorCoords(normX: Float, normY: Float, displayRotationDegrees: Int): Pair<Float, Float> {
        val x = normX.coerceIn(0f, 1f)
        val y = normY.coerceIn(0f, 1f)
        val relative = (sensorOrientation - displayRotationDegrees + 360) % 360
        return when (relative) {
            90 -> y to (1f - x)
            180 -> (1f - x) to (1f - y)
            270 -> (1f - y) to x
            else -> x to y
        }
    }

    private fun chooseCameraId(preferFront: Boolean): String? {
        val targetFacing = if (preferFront) CameraCharacteristics.LENS_FACING_FRONT
        else CameraCharacteristics.LENS_FACING_BACK
        return cameraManager.cameraIdList.firstOrNull { id ->
            runCatching {
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == targetFacing
            }.getOrDefault(false)
        } ?: cameraManager.cameraIdList.firstOrNull()
    }

    private fun pickBestSizeFor(sizes: Array<Size>, targetW: Int, targetH: Int): Size {
        if (sizes.isEmpty()) return Size(targetW.coerceAtMost(1280), targetH.coerceAtMost(720))
        sizes.firstOrNull { it.width == targetW && it.height == targetH }?.let { return it }
        val targetAspect = targetW.toFloat() / targetH.toFloat()
        val candidates = sizes.filter {
            it.width <= targetW && abs((it.width.toFloat() / it.height) - targetAspect) < 0.08f
        }
        return candidates.maxByOrNull { it.width * it.height }
            ?: sizes.filter { it.width <= targetW }.maxByOrNull { it.width * it.height }
            ?: sizes.first()
    }

    private fun pickTargetFpsRange(desiredFps: Int): Range<Int>? {
        val ranges = activeCharacteristics
            ?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return null
        // Exact fixed range preferred (e.g. [24,24], [30,30], [60,60])
        ranges.firstOrNull { it.lower == desiredFps && it.upper == desiredFps }?.let { return it }
        // Variable range targeting exact upper fps with highest lower bound
        ranges.filter { it.upper == desiredFps }.maxByOrNull { it.lower }?.let { return it }
        // Closest supported range capped <= desiredFps (fallback to highest available if all > desired)
        ranges.filter { it.upper <= desiredFps }
            .maxWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
            ?.let { return it }
        return ranges.maxWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
    }

    fun close() {
        closedExplicitly = true
        openGeneration++
        if (!::camHandler.isInitialized) return
        camHandler.post { closeInternal(preserveGeneration = true) }
    }

    private fun closeInternal(preserveGeneration: Boolean = false) {
        if (!preserveGeneration) openGeneration++
        isOpeningOrOpen = false
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { targetSurface?.release() }
        targetSurface = null
        requestBuilder = null
        aeLocked = false
        afLocked = false
        torchEnabled = false
        focusTriggerPending = false
    }

    fun release() {
        close()
        if (camThread.isAlive) {
            runCatching { camThread.quitSafely() }
        }
    }

    companion object {
        private const val TAG = "Camera2Controller"
        private const val ZOOM_THROTTLE_MS = 24L
        private const val EXPOSURE_THROTTLE_MS = 32L
        val DEFAULT_ISO_STEPS = listOf(100, 160, 200, 320, 400, 640, 800, 1250, 1600, 3200)
        val DEFAULT_SHUTTER_STEPS_NS = listOf(
            250_000L,     // 1/4000
            500_000L,     // 1/2000
            1_000_000L,   // 1/1000
            2_000_000L,   // 1/500
            4_000_000L,   // 1/250
            8_000_000L,   // 1/125
            10_000_000L,  // 1/100
            16_666_667L,  // 1/60
            20_000_000L,  // 1/50
            33_333_333L,  // 1/30
            40_000_000L,  // 1/25
            66_666_667L,  // 1/15
            125_000_000L, // 1/8
            250_000_000L  // 1/4
        )
        private val ALL_ISO_STOPS = listOf(
            50, 64, 80, 100, 125, 160, 200, 250, 320, 400,
            500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 6400
        )

        private fun buildIsoSteps(minIso: Int, maxIso: Int): List<Int> {
            val filtered = ALL_ISO_STOPS.filter { it in minIso..maxIso }
            return if (filtered.size >= 3) filtered else listOf(minIso, (minIso + maxIso) / 2, maxIso).distinct()
        }

        private fun buildShutterSteps(minNs: Long, maxNs: Long): List<Long> {
            val filtered = DEFAULT_SHUTTER_STEPS_NS.filter { it in minNs..maxNs }
            return if (filtered.size >= 3) filtered else listOf(minNs, 16_666_667L.coerceIn(minNs, maxNs), maxNs).distinct().sorted()
        }
    }
}
