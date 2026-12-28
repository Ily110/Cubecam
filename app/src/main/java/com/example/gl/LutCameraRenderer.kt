package com.example.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.example.lut.CubeLut
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Arrays
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Lightweight immutable snapshot of the live viewfinder histogram (32 bins, 0..1 normalized). */
class HistogramData(
    val luma: FloatArray,
    val red: FloatArray,
    val green: FloatArray,
    val blue: FloatArray,
    val shadowClipped: Boolean = false,
    val highlightClipped: Boolean = false
) {
    companion object {
        const val BINS = 32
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
    private var histEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderWidth: Int = 1920
    private var encoderHeight: Int = 1080
    private var encoderBakesXpanBars: Boolean = false

    private var program = 0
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

    private val texMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val recordMvpMatrix = FloatArray(16)
    private val histMvpMatrix = FloatArray(16)
    private val xpanRectBuf = FloatArray(4)

    // Pre-allocated histogram readback buffers (only 32x18 = 576 pixels, ~2.3KB)
    private val histBuf: ByteBuffer = ByteBuffer.allocateDirect(HIST_W * HIST_H * 4)
        .order(ByteOrder.nativeOrder())
    private val rawLuma = IntArray(HistogramData.BINS)
    private val rawRed = IntArray(HistogramData.BINS)
    private val rawGreen = IntArray(HistogramData.BINS)
    private val rawBlue = IntArray(HistogramData.BINS)
    private var lastHistTimeMs = 0L
    @Volatile var histogramEnabled: Boolean = true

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
            histEglSurface = runCatching { core.createOffscreenSurface(HIST_W, HIST_H) }
                .getOrDefault(EGL14.EGL_NO_SURFACE)
            core.makeCurrent(dummySurface)

            program = GlShaders.createProgram(core.isEs3)
            if (program == 0 && core.isEs3) {
                Log.w(TAG, "ES3 shader failed, retrying ES2 shader")
                program = GlShaders.createProgram(isEs3 = false)
            }
            check(program != 0) { "Failed to link GLSL program" }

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

            // 1. Render to viewfinder preview surface (exact 1:1 square-pixel center crop)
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
                    computeExactCenterCropMvp(mvpMatrix, sw, sh, flipY = false)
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

            // 2. Render directly to MediaCodec encoder surface (1080p OR native 65:24 1920x704!)
            if (isRecording && encoderEglSurface != EGL14.EGL_NO_SURFACE) {
                core.makeCurrent(encoderEglSurface)
                val tsNs = System.nanoTime()
                if (recordStartNs == 0L) recordStartNs = tsNs
                computeExactCenterCropMvp(recordMvpMatrix, encoderWidth, encoderHeight, flipY = false)
                drawQuad(
                    encoderWidth,
                    encoderHeight,
                    recordMvpMatrix,
                    applyXpanMask = encoderBakesXpanBars
                )
                core.setPresentationTime(encoderEglSurface, tsNs)
                if (core.swapBuffers(encoderEglSurface)) {
                    onVideoFrameEncoded(tsNs)
                } else {
                    isRecording = false
                    core.makeCurrent(dummySurface)
                    core.releaseSurface(encoderEglSurface)
                    encoderEglSurface = EGL14.EGL_NO_SURFACE
                }
            }

            // 3. Process pending LUT-graded JPEG still capture
            if (pendingCapture.get() != null) {
                processPendingCapture()
            }

            // 4. Throttled live luma/RGB histogram sample (~7 Hz idle, ~4.5 Hz recording)
            if (histogramEnabled && histEglSurface != EGL14.EGL_NO_SURFACE) {
                val nowMs = SystemClock.uptimeMillis()
                val intervalMs = if (isRecording) 220L else 140L
                if (nowMs - lastHistTimeMs >= intervalMs) {
                    lastHistTimeMs = nowMs
                    sampleHistogram(core)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "renderFrame error", t)
        }
    }

    private fun sampleHistogram(core: EglCore) {
        if (released.get()) return
        core.makeCurrent(histEglSurface)
        computeExactCenterCropMvp(histMvpMatrix, HIST_W, HIST_H, flipY = false)
        drawQuad(HIST_W, HIST_H, histMvpMatrix, applyXpanMask = false)
        histBuf.position(0)
        GLES20.glReadPixels(0, 0, HIST_W, HIST_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, histBuf)

        Arrays.fill(rawLuma, 0)
        Arrays.fill(rawRed, 0)
        Arrays.fill(rawGreen, 0)
        Arrays.fill(rawBlue, 0)

        val pixels = HIST_W * HIST_H
        var shadowClipCount = 0
        var highlightClipCount = 0
        histBuf.position(0)
        for (i in 0 until pixels) {
            val r = histBuf.get().toInt() and 0xFF
            val g = histBuf.get().toInt() and 0xFF
            val b = histBuf.get().toInt() and 0xFF
            histBuf.get() // alpha
            // Rec.709 fast integer luminance
            val y = ((r * 54 + g * 183 + b * 19) shr 8).coerceIn(0, 255)
            rawLuma[y shr 3]++
            rawRed[r shr 3]++
            rawGreen[g shr 3]++
            rawBlue[b shr 3]++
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
        val lumaNorm = FloatArray(HistogramData.BINS)
        val rNorm = FloatArray(HistogramData.BINS)
        val gNorm = FloatArray(HistogramData.BINS)
        val bNorm = FloatArray(HistogramData.BINS)
        for (i in 0 until HistogramData.BINS) {
            lumaNorm[i] = sqrt(rawLuma[i] * invL)
            rNorm[i] = sqrt(rawRed[i] * invC)
            gNorm[i] = sqrt(rawGreen[i] * invC)
            bNorm[i] = sqrt(rawBlue[i] * invC)
        }

        val invP = 1f / pixels.toFloat()
        onHistogramUpdated(
            HistogramData(
                luma = smoothBins(lumaNorm),
                red = smoothBins(rNorm),
                green = smoothBins(gNorm),
                blue = smoothBins(bNorm),
                shadowClipped = shadowClipCount * invP > 0.08f,
                highlightClipped = highlightClipCount * invP > 0.08f
            )
        )
    }

    private fun smoothBins(src: FloatArray): FloatArray {
        val n = src.size
        val out = FloatArray(n)
        for (i in 0 until n) {
            val prev = src[(i - 1).coerceAtLeast(0)]
            val cur = src[i]
            val next = src[(i + 1).coerceAtMost(n - 1)]
            out[i] = (prev + cur * 2f + next) * 0.25f
        }
        return out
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
        flipY: Boolean
    ) {
        Matrix.setIdentityM(out, 0)
        // Determine whether texMatrix swaps U and V axes (90°/270° rotation)
        val swapsAxes = abs(texMatrix[1]) > abs(texMatrix[0])
        val isPortraitTarget = targetH > targetW

        // Sensor buffer dimensions are always raw landscape (long x short)
        val rawLong = maxOf(streamWidth, streamHeight).toFloat()
        val rawShort = minOf(streamWidth, streamHeight).toFloat()

        // Effective upright aspect of the camera feed after texMatrix rotation
        val feedW = if (swapsAxes) rawShort else rawLong
        val feedH = if (swapsAxes) rawLong else rawShort
        val feedAspect = feedW / feedH
        val targetAspect = targetW.toFloat() / targetH.toFloat()

        // Scale the quad larger than [-1..1] along the cropped axis so pixels stay 1:1 square
        val sx: Float
        val sy: Float
        if (targetAspect > feedAspect) {
            // Target is wider than camera feed (e.g. 65:24 XPan inside 16:9 feed) -> crop top/bottom
            sx = 1f
            sy = targetAspect / feedAspect
        } else {
            // Target is taller than camera feed (e.g. 9:20 portrait phone) -> crop left/right
            sx = feedAspect / targetAspect
            sy = 1f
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
                        if (program != 0) GLES20.glDeleteProgram(program)
                        core.releaseSurface(previewEglSurface)
                        core.releaseSurface(encoderEglSurface)
                        core.releaseSurface(histEglSurface)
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
        private const val HIST_W = 32
        private const val HIST_H = 18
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
