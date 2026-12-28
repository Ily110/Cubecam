package com.example.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.example.camera.MotionStabilizer
import com.example.lut.CubeLut
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Arrays
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Lightweight immutable snapshot of the live viewfinder histogram (24 bins, 0..1 normalized). */
class HistogramData(
    val luma: FloatArray,
    val red: FloatArray,
    val green: FloatArray,
    val blue: FloatArray,
    val shadowClipped: Boolean = false,
    val highlightClipped: Boolean = false
) {
    companion object {
        const val BINS = 24
        val EMPTY = HistogramData(
            luma = FloatArray(BINS),
            red = FloatArray(BINS),
            green = FloatArray(BINS),
            blue = FloatArray(BINS)
        )
    }
}

/**
 * Dedicated OpenGL ES 3.0 rendering engine:
 * - Renders live camera preview with PERFECT 1:1 square-pixel center-crop (zero stretching!).
 * - Simultaneously drives a 1080p (or true 65:24 XPan 1920x704!) MediaCodec H.264 encoder surface.
 * - Captures instant LUT-graded JPEG still bitmaps (true 65:24 panoramic crop when XPan is active).
 * - Computes a throttled, zero-lag 32-bin luma/RGB histogram from a tiny 32x18 offscreen buffer.
 */
class LutCameraRenderer(
    private val onCameraTextureReady: (SurfaceTexture) -> Unit,
    private val onVideoFrameEncoded: (Long) -> Unit = {},
    private val onHistogramUpdated: (HistogramData) -> Unit = {}
) {
    private val glThread = HandlerThread("CubeCamGL", Process.THREAD_PRIORITY_DEFAULT)
    private lateinit var glHandler: Handler

    private var eglCore: EglCore? = null
    private var dummySurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderWidth: Int = 1920
    private var encoderHeight: Int = 1080
    private var encoderBakesXpanBars: Boolean = false

    private var program = 0
    private var passthroughProgram = 0
    private var copyProgram = 0
    private var cameraTexId = 0
    private var lutTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null

    private var uTexMatrixLoc = -1
    private var uMvpMatrixLoc = -1
    private var uCameraTexLoc = -1
    private var uLutTexLoc = -1
    private var uHasLutLoc = -1
    private var uLutSizeLoc = -1
    private var uAtlasColsLoc = -1
    private var uAtlasSizeLoc = -1
    private var uLutIntensityLoc = -1
    private var uEvScaleLoc = -1
    private var uWbGainLoc = -1
    private var uXpanMaskLoc = -1
    private var uXpanRectLoc = -1

    private var uPtTexMatrixLoc = -1
    private var uPtMvpMatrixLoc = -1
    private var uPtCameraTexLoc = -1
    private var uCopyTexLoc = -1

    // Single lazy accumulation FBO for cinematic shutter motion blur (allocated ONLY while recording!)
    private var mbFboId = 0
    private var mbTexId = 0
    private var mbWidth = 0
    private var mbHeight = 0
    private var mbPrimed = false
    private var lastMbStrength = -1f
    @Volatile var motionBlurStrength: Float = 0.42f

    private val texMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val recordMvpMatrix = FloatArray(16)
    private val histMvpMatrix = FloatArray(16)
    private val xpanRectBuf = FloatArray(4)

    // Tiny 24x14 FBO + async ES3 PBOs with non-blocking GLsync fences (zero eglMakeCurrent flush!)
    private var histFboId = 0
    private var histTexId = 0
    private val histPbos = IntArray(2)
    private val histFences = LongArray(2)
    private var histPboIndex = 0
    private var histPboPrimed = false
    private var histUsesPbo = false
    private val histBuf: ByteBuffer = ByteBuffer.allocateDirect(HIST_W * HIST_H * 4)
        .order(ByteOrder.nativeOrder())
    private val rawLuma = IntArray(HistogramData.BINS)
    private val rawRed = IntArray(HistogramData.BINS)
    private val rawGreen = IntArray(HistogramData.BINS)
    private val rawBlue = IntArray(HistogramData.BINS)
    private val lastEmittedLuma = FloatArray(HistogramData.BINS)
    private var lastEmittedShadowClip = false
    private var lastEmittedHighlightClip = false
    private var lastHistTimeMs = 0L
    @Volatile var histogramEnabled: Boolean = true
    @Volatile var pauseHistogram: Boolean = false
    @Volatile private var histPauseUntilMs: Long = 0L

    fun pauseHistogramFor(durationMs: Long) {
        val target = SystemClock.uptimeMillis() + durationMs
        if (target > histPauseUntilMs) histPauseUntilMs = target
    }

    // Real-time OIS-style MotionStabilizer attached by ViewModel
    @Volatile var motionStabilizer: MotionStabilizer? = null
    @Volatile var eisEnabled: Boolean = true
    private var currentEisScale: Float = 1.0f

    // Full-screen quad (positions NDC, texture coords 0..1)
    private val quadPos: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
    private val quadTex: FloatBuffer = ByteBuffer.allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
            position(0)
        }

    // Lock-free real-time render uniforms updated from UI thread
    @Volatile var evStops: Float = 0f
    @Volatile var wbKelvin: Int = 0
    @Volatile var lutIntensity: Float = 1f
    @Volatile var xpanEnabled: Boolean = false
    @Volatile var streamWidth: Int = 1920
    @Volatile var streamHeight: Int = 1080
    @Volatile var previewWidth: Int = 720
    @Volatile var previewHeight: Int = 1600
    @Volatile private var cachedSurfaceW: Int = 0
    @Volatile private var cachedSurfaceH: Int = 0
    @Volatile var displayRotationDegrees: Int = 0
    @Volatile var isFrontCamera: Boolean = false
    @Volatile var isRecording: Boolean = false

    private val pendingLut = AtomicReference<CubeLut?>(null)
    private val pendingLutClear = AtomicBoolean(false)
    private var activeLutLoaded = false
    private var activeLutSize = 1f
    private var activeAtlasCols = 1f
    private var activeAtlasW = 1f
    private var activeAtlasH = 1f

    private var recordStartNs = 0L
    private var hasFrame = false
    private val released = AtomicBoolean(false)

    private data class CaptureRequest(
        val width: Int,
        val height: Int,
        val cropToXpan: Boolean,
        val onCaptured: (Bitmap?) -> Unit
    )
    private val pendingCapture = AtomicReference<CaptureRequest?>(null)

    fun start() {
        glThread.start()
        glHandler = Handler(glThread.looper)
        glHandler.post { initGl() }
    }

    private fun initGl() {
        try {
            val core = EglCore()
            eglCore = core
            dummySurface = core.createOffscreenSurface(16, 16)
            core.makeCurrent(dummySurface)

            // Tiny 24x14 FBO eliminates eglMakeCurrent tile-buffer flushes on Mali-G52 MP1
            runCatching {
                val fbos = IntArray(1)
                val hTex = IntArray(1)
                GLES20.glGenFramebuffers(1, fbos, 0)
                GLES20.glGenTextures(1, hTex, 0)
                histTexId = hTex[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, histTexId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                    HIST_W, HIST_H, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                )
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
                GLES20.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                    GLES20.GL_TEXTURE_2D, histTexId, 0
                )
                val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                if (status == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                    histFboId = fbos[0]
                } else {
                    GLES20.glDeleteFramebuffers(1, fbos, 0)
                    GLES20.glDeleteTextures(1, hTex, 0)
                    histFboId = 0
                    histTexId = 0
                }
            }.onFailure {
                histFboId = 0
                histTexId = 0
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            }

            // Double-buffered ES 3.0 Pixel Buffer Objects + GLsync fences eliminate glReadPixels stalls!
            if (core.isEs3 && histFboId != 0) {
                runCatching {
                    GLES30.glGenBuffers(2, histPbos, 0)
                    val byteCount = HIST_W * HIST_H * 4
                    for (i in 0..1) {
                        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, histPbos[i])
                        GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, byteCount, null, GLES30.GL_STREAM_READ)
                    }
                    GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
                    histUsesPbo = true
                }.onFailure {
                    histUsesPbo = false
                }
            }

            var usedEs3 = core.isEs3
            program = GlShaders.createProgram(usedEs3)
            if (program == 0 && usedEs3) {
                Log.w(TAG, "ES3 shader failed, retrying ES2 shader")
                usedEs3 = false
                program = GlShaders.createProgram(isEs3 = false)
            }
            check(program != 0) { "Failed to link GLSL program" }

            passthroughProgram = GlShaders.createPassthroughProgram(usedEs3)
            if (passthroughProgram != 0) {
                uPtTexMatrixLoc = GLES20.glGetUniformLocation(passthroughProgram, "uTexMatrix")
                uPtMvpMatrixLoc = GLES20.glGetUniformLocation(passthroughProgram, "uMvpMatrix")
                uPtCameraTexLoc = GLES20.glGetUniformLocation(passthroughProgram, "uCameraTex")
            }

            copyProgram = GlShaders.createCopy2dProgram(usedEs3)
            if (copyProgram != 0) {
                uCopyTexLoc = GLES20.glGetUniformLocation(copyProgram, "uTex")
            }

            uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
            uMvpMatrixLoc = GLES20.glGetUniformLocation(program, "uMvpMatrix")
            uCameraTexLoc = GLES20.glGetUniformLocation(program, "uCameraTex")
            uLutTexLoc = GLES20.glGetUniformLocation(program, "uLutTex")
            uHasLutLoc = GLES20.glGetUniformLocation(program, "uHasLut")
            uLutSizeLoc = GLES20.glGetUniformLocation(program, "uLutSize")
            uAtlasColsLoc = GLES20.glGetUniformLocation(program, "uAtlasCols")
            uAtlasSizeLoc = GLES20.glGetUniformLocation(program, "uAtlasSize")
            uLutIntensityLoc = GLES20.glGetUniformLocation(program, "uLutIntensity")
            uEvScaleLoc = GLES20.glGetUniformLocation(program, "uEvScale")
            uWbGainLoc = GLES20.glGetUniformLocation(program, "uWbGain")
            uXpanMaskLoc = GLES20.glGetUniformLocation(program, "uXpanMask")
            uXpanRectLoc = GLES20.glGetUniformLocation(program, "uXpanRect")

            val textures = IntArray(2)
            GLES20.glGenTextures(2, textures, 0)
            cameraTexId = textures[0]
            lutTexId = textures[1]

            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val initBuf = ByteBuffer.allocateDirect(4).apply {
                put(byteArrayOf(0, 0, 0, 255.toByte()))
                position(0)
            }
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, initBuf
            )

            Matrix.setIdentityM(texMatrix, 0)
            Matrix.setIdentityM(mvpMatrix, 0)
            Matrix.setIdentityM(recordMvpMatrix, 0)

            val st = SurfaceTexture(cameraTexId).apply {
                setDefaultBufferSize(streamWidth, streamHeight)
                setOnFrameAvailableListener({ renderFrame() }, glHandler)
            }
            cameraSurfaceTexture = st
            onCameraTextureReady(st)
        } catch (t: Throwable) {
            Log.e(TAG, "GL init error", t)
        }
    }

    fun setPreviewSurface(surface: Surface?, width: Int, height: Int) {
        if (!::glHandler.isInitialized || released.get()) return
        glHandler.post {
            val core = eglCore ?: return@post
            core.makeCurrent(dummySurface)
            core.releaseSurface(previewEglSurface)
            previewEglSurface = EGL14.EGL_NO_SURFACE
            if (surface != null && surface.isValid) {
                previewEglSurface = try {
                    core.createWindowSurface(surface)
                } catch (t: Throwable) {
                    Log.e(TAG, "createWindowSurface preview failed", t)
                    EGL14.EGL_NO_SURFACE
                }
                previewWidth = width.coerceAtLeast(1)
                previewHeight = height.coerceAtLeast(1)
                cachedSurfaceW = 0
                cachedSurfaceH = 0
            }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        previewWidth = width.coerceAtLeast(1)
        previewHeight = height.coerceAtLeast(1)
        cachedSurfaceW = 0
        cachedSurfaceH = 0
    }

    fun updateStreamSize(width: Int, height: Int) {
        streamWidth = width.coerceAtLeast(1)
        streamHeight = height.coerceAtLeast(1)
        if (!::glHandler.isInitialized || released.get()) return
        glHandler.post {
            cameraSurfaceTexture?.setDefaultBufferSize(streamWidth, streamHeight)
        }
    }

    fun setLut(lut: CubeLut?) {
        if (lut == null) {
            pendingLut.set(null)
            pendingLutClear.set(true)
        } else {
            pendingLutClear.set(false)
            pendingLut.set(lut)
        }
    }

    fun attachVideoEncoderSurface(
        surface: Surface,
        width: Int,
        height: Int,
        bakeXpanBars: Boolean = false
    ) {
        if (!::glHandler.isInitialized || released.get()) return
        glHandler.post {
            val core = eglCore ?: return@post
            core.releaseSurface(encoderEglSurface)
            encoderEglSurface = try {
                core.createWindowSurface(surface)
            } catch (t: Throwable) {
                Log.e(TAG, "createWindowSurface encoder failed", t)
                EGL14.EGL_NO_SURFACE
            }
            encoderWidth = width
            encoderHeight = height
            encoderBakesXpanBars = bakeXpanBars
            recordStartNs = 0L
            mbPrimed = false
            isRecording = encoderEglSurface != EGL14.EGL_NO_SURFACE
        }
    }

    fun detachVideoEncoderSurface() {
        if (!::glHandler.isInitialized || released.get()) return
        glHandler.post {
            isRecording = false
            encoderBakesXpanBars = false
            val core = eglCore ?: return@post
            core.makeCurrent(dummySurface)
            releaseMotionBlurFbo()
            core.releaseSurface(encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    fun requestStillCapture(
        width: Int,
        height: Int,
        cropToXpan: Boolean,
        onCaptured: (Bitmap?) -> Unit
    ) {
        if (!::glHandler.isInitialized || released.get()) {
            onCaptured(null)
            return
        }
        pendingCapture.set(CaptureRequest(width, height, cropToXpan, onCaptured))
        glHandler.post {
            if (hasFrame && pendingCapture.get() != null) {
                processPendingCapture()
            }
        }
    }

    private fun uploadPendingLutIfNeeded() {
        if (pendingLutClear.compareAndSet(true, false)) {
            activeLutLoaded = false
            return
        }
        val lut = pendingLut.getAndSet(null) ?: return
        val buf = lut.toRgbaAtlasBuffer()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            lut.atlasWidth,
            lut.atlasHeight,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            buf
        )
        activeLutSize = lut.size.toFloat()
        activeAtlasCols = lut.atlasCols.toFloat()
        activeAtlasW = lut.atlasWidth.toFloat()
        activeAtlasH = lut.atlasHeight.toFloat()
        activeLutLoaded = true
    }

    private fun renderFrame() {
        if (released.get()) return
        val core = eglCore ?: return
        val st = cameraSurfaceTexture ?: return

        try {
            // Make preview surface current once (eliminates redundant eglMakeCurrent switch per frame!)
            val hasPreview = previewEglSurface != EGL14.EGL_NO_SURFACE
            core.makeCurrent(if (hasPreview) previewEglSurface else dummySurface)
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            hasFrame = true
            uploadPendingLutIfNeeded()

            // Smoothly engage/disengage the 22% overscan stabilization margin
            val targetEisScale = if (eisEnabled && (motionStabilizer?.hasMotionSensor == true)) {
                EIS_OVERSCAN_SCALE
            } else {
                1.0f
            }
            currentEisScale += (targetEisScale - currentEisScale) * 0.22f
            if (abs(targetEisScale - currentEisScale) < 0.002f) currentEisScale = targetEisScale

            // 1. Render to viewfinder preview surface (exact 1:1 square-pixel center crop + real EIS!)
            if (hasPreview) {
                var sw = cachedSurfaceW
                var sh = cachedSurfaceH
                if (sw <= 0 || sh <= 0) {
                    val queried = core.querySurfaceSize(previewEglSurface)
                    sw = queried.first
                    sh = queried.second
                    cachedSurfaceW = sw
                    cachedSurfaceH = sh
                }
                if (sw > 0 && sh > 0) {
                    computeExactCenterCropMvp(mvpMatrix, sw, sh, flipY = false, applyEis = true)
                    drawQuad(sw, sh, mvpMatrix, applyXpanMask = false)
                    if (!core.swapBuffers(previewEglSurface)) {
                        core.makeCurrent(dummySurface)
                        core.releaseSurface(previewEglSurface)
                        previewEglSurface = EGL14.EGL_NO_SURFACE
                        cachedSurfaceW = 0
                        cachedSurfaceH = 0
                    }
                }
            }

            // 2. Render directly to MediaCodec encoder surface (with optional temporal shutter motion blur!)
            if (isRecording && encoderEglSurface != EGL14.EGL_NO_SURFACE) {
                core.makeCurrent(encoderEglSurface)
                val tsNs = System.nanoTime()
                if (recordStartNs == 0L) recordStartNs = tsNs
                computeExactCenterCropMvp(recordMvpMatrix, encoderWidth, encoderHeight, flipY = false, applyEis = true)

                val blur = motionBlurStrength.coerceIn(0f, 0.80f)
                if (abs(blur - lastMbStrength) > 0.01f) {
                    lastMbStrength = blur
                    mbPrimed = false
                }
                val useMotionBlur = blur > 0.01f && copyProgram != 0 &&
                    ensureMotionBlurFbo(encoderWidth, encoderHeight)

                if (useMotionBlur) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, mbFboId)
                    if (!mbPrimed) {
                        GLES20.glDisable(GLES20.GL_BLEND)
                        drawQuad(encoderWidth, encoderHeight, recordMvpMatrix, applyXpanMask = encoderBakesXpanBars)
                        mbPrimed = true
                    } else {
                        val newAlpha = (1f - blur).coerceIn(0.15f, 1f)
                        GLES20.glEnable(GLES20.GL_BLEND)
                        GLES20.glBlendColor(0f, 0f, 0f, newAlpha)
                        GLES20.glBlendFunc(GLES20.GL_CONSTANT_ALPHA, GLES20.GL_ONE_MINUS_CONSTANT_ALPHA)
                        drawQuad(encoderWidth, encoderHeight, recordMvpMatrix, applyXpanMask = encoderBakesXpanBars)
                        GLES20.glDisable(GLES20.GL_BLEND)
                    }
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    drawCopy2d(encoderWidth, encoderHeight, mbTexId)
                } else {
                    if (mbFboId != 0) releaseMotionBlurFbo()
                    drawQuad(
                        encoderWidth,
                        encoderHeight,
                        recordMvpMatrix,
                        applyXpanMask = encoderBakesXpanBars
                    )
                }

                core.setPresentationTime(encoderEglSurface, tsNs)
                if (core.swapBuffers(encoderEglSurface)) {
                    onVideoFrameEncoded(tsNs)
                } else {
                    isRecording = false
                    core.makeCurrent(dummySurface)
                    releaseMotionBlurFbo()
                    core.releaseSurface(encoderEglSurface)
                    encoderEglSurface = EGL14.EGL_NO_SURFACE
                }
            }

            // 3. Process pending LUT-graded JPEG still capture
            if (pendingCapture.get() != null) {
                processPendingCapture()
            }

            // 4. Zero-flush FBO + non-blocking GLsync histogram (paused during recording & touch interactions!)
            if (histogramEnabled && !pauseHistogram && !isRecording && histFboId != 0) {
                val nowMs = SystemClock.uptimeMillis()
                if (nowMs >= histPauseUntilMs && nowMs - lastHistTimeMs >= 500L) {
                    lastHistTimeMs = nowMs
                    sampleHistogram()
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "renderFrame error", t)
        }
    }

    private fun sampleHistogram() {
        if (released.get() || histFboId == 0) return

        if (histUsesPbo) {
            val writeIdx = histPboIndex
            val readIdx = 1 - histPboIndex
            val byteCount = HIST_W * HIST_H * 4

            // Harvest PREVIOUS PBO first ONLY if its GLsync fence is already signaled (timeout = 0L)
            val readFence = histFences[readIdx]
            if (histPboPrimed && readFence != 0L) {
                val waitRes = GLES30.glClientWaitSync(readFence, 0, 0L)
                if (waitRes != GLES30.GL_ALREADY_SIGNALED && waitRes != GLES30.GL_CONDITION_SATISFIED) {
                    // GPU still busy with previous sample; skip this cycle to stay strictly zero-stall!
                    return
                }
                GLES30.glDeleteSync(readFence)
                histFences[readIdx] = 0L
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, histPbos[readIdx])
                val mapped = GLES30.glMapBufferRange(
                    GLES30.GL_PIXEL_PACK_BUFFER,
                    0,
                    byteCount,
                    GLES30.GL_MAP_READ_BIT
                ) as? ByteBuffer
                if (mapped != null) {
                    mapped.position(0)
                    parseHistogramBuffer(mapped)
                    GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
                }
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            }

            // Render tiny 24x14 FBO and queue async GPU -> PBO pack
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, histFboId)
            computeExactCenterCropMvp(histMvpMatrix, HIST_W, HIST_H, flipY = false, applyEis = false)
            drawQuad(HIST_W, HIST_H, histMvpMatrix, applyXpanMask = false)
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, histPbos[writeIdx])
            GLES30.glReadPixels(0, 0, HIST_W, HIST_H, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
            if (histFences[writeIdx] != 0L) {
                GLES30.glDeleteSync(histFences[writeIdx])
            }
            histFences[writeIdx] = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            histPboPrimed = true
            histPboIndex = readIdx
        } else {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, histFboId)
            computeExactCenterCropMvp(histMvpMatrix, HIST_W, HIST_H, flipY = false, applyEis = false)
            drawQuad(HIST_W, HIST_H, histMvpMatrix, applyXpanMask = false)
            histBuf.position(0)
            GLES20.glReadPixels(0, 0, HIST_W, HIST_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, histBuf)
            histBuf.position(0)
            parseHistogramBuffer(histBuf)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
    }

    private fun parseHistogramBuffer(buf: ByteBuffer) {
        Arrays.fill(rawLuma, 0)
        Arrays.fill(rawRed, 0)
        Arrays.fill(rawGreen, 0)
        Arrays.fill(rawBlue, 0)

        val pixels = HIST_W * HIST_H
        var shadowClipCount = 0
        var highlightClipCount = 0
        for (i in 0 until pixels) {
            val r = buf.get().toInt() and 0xFF
            val g = buf.get().toInt() and 0xFF
            val b = buf.get().toInt() and 0xFF
            buf.get() // alpha
            val y = ((r * 54 + g * 183 + b * 19) shr 8).coerceIn(0, 255)
            // Map 0..255 into 24 crisp bins (fast integer scale)
            rawLuma[(y * 24) shr 8]++
            rawRed[(r * 24) shr 8]++
            rawGreen[(g * 24) shr 8]++
            rawBlue[(b * 24) shr 8]++
            if (y <= 6) shadowClipCount++
            if (y >= 249) highlightClipCount++
        }

        var maxLuma = 1
        var maxRgb = 1
        for (i in 0 until HistogramData.BINS) {
            if (rawLuma[i] > maxLuma) maxLuma = rawLuma[i]
            if (rawRed[i] > maxRgb) maxRgb = rawRed[i]
            if (rawGreen[i] > maxRgb) maxRgb = rawGreen[i]
            if (rawBlue[i] > maxRgb) maxRgb = rawBlue[i]
        }

        val invL = 1f / maxLuma.toFloat()
        val invC = 1f / maxRgb.toFloat()
        val invP = 1f / pixels.toFloat()
        val shadowClip = shadowClipCount * invP > 0.08f
        val highlightClip = highlightClipCount * invP > 0.08f

        var maxDelta = 0f
        val lumaNorm = FloatArray(HistogramData.BINS)
        val rNorm = FloatArray(HistogramData.BINS)
        val gNorm = FloatArray(HistogramData.BINS)
        val bNorm = FloatArray(HistogramData.BINS)
        for (i in 0 until HistogramData.BINS) {
            val lv = sqrt(rawLuma[i] * invL)
            lumaNorm[i] = lv
            rNorm[i] = sqrt(rawRed[i] * invC)
            gNorm[i] = sqrt(rawGreen[i] * invC)
            bNorm[i] = sqrt(rawBlue[i] * invC)
            val d = abs(lv - lastEmittedLuma[i])
            if (d > maxDelta) maxDelta = d
        }

        // Skip UI emission completely if the scene didn't change meaningfully!
        if (maxDelta < 0.035f &&
            shadowClip == lastEmittedShadowClip &&
            highlightClip == lastEmittedHighlightClip
        ) {
            return
        }
        System.arraycopy(lumaNorm, 0, lastEmittedLuma, 0, HistogramData.BINS)
        lastEmittedShadowClip = shadowClip
        lastEmittedHighlightClip = highlightClip

        onHistogramUpdated(
            HistogramData(
                luma = lumaNorm,
                red = rNorm,
                green = gNorm,
                blue = bNorm,
                shadowClipped = shadowClip,
                highlightClipped = highlightClip
            )
        )
    }

    private fun processPendingCapture() {
        val req = pendingCapture.getAndSet(null) ?: return
        val core = eglCore ?: return
        var pbuf: EGLSurface = EGL14.EGL_NO_SURFACE
        try {
            val w = req.width
            val h = req.height
            pbuf = core.createOffscreenSurface(w, h)
            core.makeCurrent(pbuf)

            val capMvp = FloatArray(16)
            computeExactCenterCropMvp(capMvp, w, h, flipY = true)
            // Note: native XPan stills pass w=1920, h=708 (exact 65:24 crop!) directly
            drawQuad(w, h, capMvp, applyXpanMask = false)

            val pixelBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixelBuf)
            pixelBuf.rewind()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(pixelBuf)
            req.onCaptured(bmp)
        } catch (t: Throwable) {
            Log.e(TAG, "Still capture GL readback failed", t)
            req.onCaptured(null)
        } finally {
            core.makeCurrent(dummySurface)
            core.releaseSurface(pbuf)
        }
    }

    private fun drawQuad(
        viewportW: Int,
        viewportH: Int,
        mvp: FloatArray,
        applyXpanMask: Boolean
    ) {
        GLES20.glViewport(0, 0, viewportW, viewportH)

        val useFastPassthrough = passthroughProgram != 0 &&
            !activeLutLoaded &&
            wbKelvin == 0 &&
            abs(evStops) < 0.01f &&
            !applyXpanMask

        if (useFastPassthrough) {
            GLES20.glUseProgram(passthroughProgram)
            GLES20.glEnableVertexAttribArray(0)
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quadPos)
            GLES20.glEnableVertexAttribArray(1)
            GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 0, quadTex)
            GLES20.glUniformMatrix4fv(uPtTexMatrixLoc, 1, false, texMatrix, 0)
            GLES20.glUniformMatrix4fv(uPtMvpMatrixLoc, 1, false, mvp, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glUniform1i(uPtCameraTexLoc, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(0)
            GLES20.glDisableVertexAttribArray(1)
            return
        }

        GLES20.glUseProgram(program)

        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quadPos)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 0, quadTex)

        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(uMvpMatrixLoc, 1, false, mvp, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
        GLES20.glUniform1i(uCameraTexLoc, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glUniform1i(uLutTexLoc, 1)

        GLES20.glUniform1f(uHasLutLoc, if (activeLutLoaded) 1f else 0f)
        GLES20.glUniform1f(uLutSizeLoc, activeLutSize)
        GLES20.glUniform1f(uAtlasColsLoc, activeAtlasCols)
        GLES20.glUniform2f(uAtlasSizeLoc, activeAtlasW, activeAtlasH)
        GLES20.glUniform1f(uLutIntensityLoc, lutIntensity.coerceIn(0f, 1f))
        GLES20.glUniform1f(uEvScaleLoc, 2.0f.pow(evStops.coerceIn(-2f, 2f)))

        val wb = GlShaders.kelvinToWbGain(wbKelvin)
        GLES20.glUniform3f(uWbGainLoc, wb[0], wb[1], wb[2])

        // Bake real 65:24 cinema letterbox matte bars when needed for universal playback
        if (applyXpanMask) {
            fillXpanNormalizedRect(viewportW, viewportH, xpanRectBuf)
            GLES20.glUniform1f(uXpanMaskLoc, 1f)
            GLES20.glUniform4f(uXpanRectLoc, xpanRectBuf[0], xpanRectBuf[1], xpanRectBuf[2], xpanRectBuf[3])
        } else {
            GLES20.glUniform1f(uXpanMaskLoc, 0f)
            GLES20.glUniform4f(uXpanRectLoc, 0f, 0f, 1f, 1f)
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(0)
        GLES20.glDisableVertexAttribArray(1)
    }

    private fun ensureMotionBlurFbo(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        if (mbFboId != 0 && mbTexId != 0 && mbWidth == width && mbHeight == height) {
            return true
        }
        releaseMotionBlurFbo()
        return runCatching {
            val fbos = IntArray(1)
            val texs = IntArray(1)
            GLES20.glGenFramebuffers(1, fbos, 0)
            GLES20.glGenTextures(1, texs, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texs[0], 0
            )
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status == GLES20.GL_FRAMEBUFFER_COMPLETE) {
                mbFboId = fbos[0]
                mbTexId = texs[0]
                mbWidth = width
                mbHeight = height
                mbPrimed = false
                true
            } else {
                GLES20.glDeleteFramebuffers(1, fbos, 0)
                GLES20.glDeleteTextures(1, texs, 0)
                false
            }
        }.getOrElse {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            false
        }
    }

    private fun releaseMotionBlurFbo() {
        if (mbTexId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(mbTexId), 0)
            mbTexId = 0
        }
        if (mbFboId != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(mbFboId), 0)
            mbFboId = 0
        }
        mbWidth = 0
        mbHeight = 0
        mbPrimed = false
    }

    private fun drawCopy2d(viewportW: Int, viewportH: Int, texId: Int) {
        GLES20.glViewport(0, 0, viewportW, viewportH)
        GLES20.glUseProgram(copyProgram)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quadPos)
        GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 0, quadTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(uCopyTexLoc, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(0)
        GLES20.glDisableVertexAttribArray(1)
    }

    /**
     * Exact square-pixel center-crop transform:
     * Inspects the actual Camera2 SurfaceTexture transform matrix to detect whether the sensor
     * buffer is rotated 90° relative to the target viewport, ensuring ZERO image stretching
     * across both Portrait and Landscape on every Android device (including Galaxy F12 Exynos 850).
     */
    private fun computeExactCenterCropMvp(
        out: FloatArray,
        targetW: Int,
        targetH: Int,
        flipY: Boolean,
        applyEis: Boolean = false
    ) {
        Matrix.setIdentityM(out, 0)
        // Determine whether texMatrix swaps U and V axes (90°/270° rotation)
        val swapsAxes = abs(texMatrix[1]) > abs(texMatrix[0])

        // Sensor buffer dimensions are always raw landscape (long x short)
        val rawLong = maxOf(streamWidth, streamHeight).toFloat()
        val rawShort = minOf(streamWidth, streamHeight).toFloat()

        // Effective upright aspect of the camera feed after texMatrix rotation
        val feedW = if (swapsAxes) rawShort else rawLong
        val feedH = if (swapsAxes) rawLong else rawShort
        val feedAspect = feedW / feedH
        val targetAspect = targetW.toFloat() / targetH.toFloat().coerceAtLeast(1f)

        // Base square-pixel center-crop scale
        val baseSx: Float
        val baseSy: Float
        if (targetAspect > feedAspect) {
            baseSx = 1f
            baseSy = targetAspect / feedAspect
        } else {
            baseSx = feedAspect / targetAspect
            baseSy = 1f
        }

        val eisScale = if (applyEis) currentEisScale else 1.0f
        val sx = baseSx * eisScale
        val sy = baseSy * eisScale

        if (applyEis && eisScale > 1.01f) {
            val stab = motionStabilizer
            if (stab != null) {
                val rollDeg = stab.rollDeg.coerceIn(-MotionStabilizer.MAX_ROLL_DEG, MotionStabilizer.MAX_ROLL_DEG)
                val absSin = abs(sin(Math.toRadians(rollDeg.toDouble())).toFloat())
                // Exact square-space corner pull-in prevents ANY black triangle from ever showing
                val pullX = absSin * (1f / targetAspect)
                val pullY = absSin * targetAspect
                val maxMarginX = (sx - 1f - pullX - 0.01f).coerceAtLeast(0f)
                val maxMarginY = (sy - 1f - pullY - 0.01f).coerceAtLeast(0f)
                val tx = stab.shiftX.coerceIn(-maxMarginX, maxMarginX)
                val ty = stab.shiftY.coerceIn(-maxMarginY, maxMarginY)

                Matrix.translateM(out, 0, tx, ty, 0f)
                if (abs(rollDeg) > 0.02f) {
                    // Rotate inside distortion-free square aspect space
                    Matrix.scaleM(out, 0, 1f, targetAspect, 1f)
                    Matrix.rotateM(out, 0, rollDeg, 0f, 0f, 1f)
                    Matrix.scaleM(out, 0, 1f, 1f / targetAspect, 1f)
                }
            }
        }

        Matrix.scaleM(out, 0, sx, if (flipY) -sy else sy, 1f)
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        if (::glHandler.isInitialized) {
            glHandler.post {
                try {
                    cameraSurfaceTexture?.setOnFrameAvailableListener(null)
                    cameraSurfaceTexture?.release()
                    cameraSurfaceTexture = null

                    val core = eglCore
                    if (core != null) {
                        core.makeCurrent(dummySurface)
                        if (cameraTexId != 0 || lutTexId != 0) {
                            GLES20.glDeleteTextures(2, intArrayOf(cameraTexId, lutTexId), 0)
                        }
                        if (histTexId != 0) {
                            GLES20.glDeleteTextures(1, intArrayOf(histTexId), 0)
                            histTexId = 0
                        }
                        if (histFboId != 0) {
                            GLES20.glDeleteFramebuffers(1, intArrayOf(histFboId), 0)
                            histFboId = 0
                        }
                        if (histUsesPbo) {
                            for (i in 0..1) {
                                if (histFences[i] != 0L) {
                                    GLES30.glDeleteSync(histFences[i])
                                    histFences[i] = 0L
                                }
                            }
                            GLES30.glDeleteBuffers(2, histPbos, 0)
                            histUsesPbo = false
                        }
                        releaseMotionBlurFbo()
                        if (program != 0) GLES20.glDeleteProgram(program)
                        if (passthroughProgram != 0) GLES20.glDeleteProgram(passthroughProgram)
                        if (copyProgram != 0) GLES20.glDeleteProgram(copyProgram)
                        core.releaseSurface(previewEglSurface)
                        core.releaseSurface(encoderEglSurface)
                        core.releaseSurface(dummySurface)
                        core.release()
                    }
                    eglCore = null
                } catch (t: Throwable) {
                    Log.e(TAG, "GL release error", t)
                } finally {
                    glThread.quitSafely()
                }
            }
        }
    }

    companion object {
        private const val TAG = "LutCameraRenderer"
        private const val HIST_W = 24
        private const val HIST_H = 14
        private const val EIS_OVERSCAN_SCALE = 1.22f
        const val XPAN_ASPECT = 65f / 24f // ~2.7083 classic Hasselblad XPan

        /**
         * Returns normalized [left, bottom, right, top] in 0..1 for the active XPan window.
         * The matte bars are LOCKED to the physical long edges of the phone:
         * - Portrait (h > w): vertical bars on LEFT and RIGHT edges (24:65 vertical strip).
         * - Landscape (w >= h): the exact same physical bars on TOP and BOTTOM edges (65:24 strip).
         */
        fun computeXpanNormalizedRect(viewportW: Int, viewportH: Int): FloatArray {
            val out = FloatArray(4)
            fillXpanNormalizedRect(viewportW, viewportH, out)
            return out
        }

        fun fillXpanNormalizedRect(viewportW: Int, viewportH: Int, out: FloatArray) {
            if (viewportW <= 0 || viewportH <= 0) {
                out[0] = 0f; out[1] = 0f; out[2] = 1f; out[3] = 1f
                return
            }
            if (viewportH > viewportW) {
                val activeW = (viewportH.toFloat() / XPAN_ASPECT).coerceAtMost(viewportW.toFloat())
                val activeFracW = (activeW / viewportW.toFloat()).coerceIn(0.1f, 1f)
                val pad = (1f - activeFracW) * 0.5f
                out[0] = pad; out[1] = 0f; out[2] = 1f - pad; out[3] = 1f
            } else {
                val activeH = (viewportW.toFloat() / XPAN_ASPECT).coerceAtMost(viewportH.toFloat())
                val activeFracH = (activeH / viewportH.toFloat()).coerceIn(0.1f, 1f)
                val pad = (1f - activeFracH) * 0.5f
                out[0] = 0f; out[1] = pad; out[2] = 1f; out[3] = 1f - pad
            }
        }
    }
}
