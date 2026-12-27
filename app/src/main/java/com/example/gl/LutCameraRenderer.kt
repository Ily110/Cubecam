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
import android.util.Log
import android.view.Surface
import com.example.lut.CubeLut
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow

/**
 * Dedicated high-priority OpenGL ES 3.0 rendering engine:
 * - Renders live camera preview to a 720p/540p SurfaceView surface with center-crop scaling.
 * - Simultaneously drives a 1080p MediaCodec H.264 encoder EGLSurface with zero CPU copy.
 * - Captures instant 1080p LUT-graded JPEG still bitmaps via an offscreen pbuffer FBO.
 */
class LutCameraRenderer(
    private val onCameraTextureReady: (SurfaceTexture) -> Unit,
    private val onVideoFrameEncoded: (Long) -> Unit = {}
) {
    private val glThread = HandlerThread("CubeCamGL", Process.THREAD_PRIORITY_DISPLAY)
    private lateinit var glHandler: Handler

    private var eglCore: EglCore? = null
    private var dummySurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderWidth: Int = 1920
    private var encoderHeight: Int = 1080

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

    private val texMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val recordMvpMatrix = FloatArray(16)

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
    @Volatile var streamWidth: Int = 1920
    @Volatile var streamHeight: Int = 1080
    @Volatile var previewWidth: Int = 1280
    @Volatile var previewHeight: Int = 720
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

    // Pending still capture callback
    private data class CaptureRequest(
        val width: Int,
        val height: Int,
        val rotationDegrees: Int,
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

            // Create OES camera texture
            val textures = IntArray(2)
            GLES20.glGenTextures(2, textures, 0)
            cameraTexId = textures[0]
            lutTexId = textures[1]

            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            // Create tiny 1x1 dummy LUT texture so sampler2D is always complete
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
            }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        previewWidth = width.coerceAtLeast(1)
        previewHeight = height.coerceAtLeast(1)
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

    fun attachVideoEncoderSurface(surface: Surface, width: Int, height: Int) {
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
            recordStartNs = 0L
            isRecording = encoderEglSurface != EGL14.EGL_NO_SURFACE
        }
    }

    fun detachVideoEncoderSurface() {
        if (!::glHandler.isInitialized || released.get()) return
        glHandler.post {
            isRecording = false
            val core = eglCore ?: return@post
            core.makeCurrent(dummySurface)
            core.releaseSurface(encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    fun requestStillCapture(
        width: Int,
        height: Int,
        rotationDegrees: Int,
        onCaptured: (Bitmap?) -> Unit
    ) {
        if (!::glHandler.isInitialized || released.get()) {
            onCaptured(null)
            return
        }
        pendingCapture.set(CaptureRequest(width, height, rotationDegrees, onCaptured))
        // If preview is paused or static, still trigger a GL pass when a frame already exists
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
            core.makeCurrent(dummySurface)
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            hasFrame = true
            uploadPendingLutIfNeeded()

            // 1. Render to viewfinder preview surface
            if (previewEglSurface != EGL14.EGL_NO_SURFACE) {
                core.makeCurrent(previewEglSurface)
                val (sw, sh) = core.querySurfaceSize(previewEglSurface)
                if (sw > 0 && sh > 0) {
                    computeCenterCropMvp(mvpMatrix, sw, sh)
                    drawQuad(sw, sh, mvpMatrix)
                    if (!core.swapBuffers(previewEglSurface)) {
                        core.makeCurrent(dummySurface)
                        core.releaseSurface(previewEglSurface)
                        previewEglSurface = EGL14.EGL_NO_SURFACE
                    }
                }
            }

            // 2. Render directly to 1080p MediaCodec encoder surface (zero CPU copy)
            if (isRecording && encoderEglSurface != EGL14.EGL_NO_SURFACE) {
                core.makeCurrent(encoderEglSurface)
                // Use System.nanoTime() so video PTS matches AudioRecord AAC clock on all devices
                val tsNs = System.nanoTime()
                if (recordStartNs == 0L) recordStartNs = tsNs
                computeFillMvp(recordMvpMatrix, encoderWidth, encoderHeight)
                drawQuad(encoderWidth, encoderHeight, recordMvpMatrix)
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

            // 3. Process pending 1080p LUT-graded JPEG still capture
            if (pendingCapture.get() != null) {
                processPendingCapture()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "renderFrame error", t)
        }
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

            // Flip vertically for glReadPixels bottom-left origin -> upright Bitmap
            val capMvp = FloatArray(16)
            Matrix.setIdentityM(capMvp, 0)
            // Keep camera aspect filled & flip Y so Bitmap rows are top-to-bottom
            computeFillMvp(capMvp, w, h)
            Matrix.scaleM(capMvp, 0, 1f, -1f, 1f)
            drawQuad(w, h, capMvp)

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

    private fun drawQuad(viewportW: Int, viewportH: Int, mvp: FloatArray) {
        GLES20.glViewport(0, 0, viewportW, viewportH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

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

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(0)
        GLES20.glDisableVertexAttribArray(1)
    }

    /**
     * Center-crops the camera stream to fill the preview Surface cleanly with no stretching.
     */
    private fun computeCenterCropMvp(out: FloatArray, viewW: Int, viewH: Int) {
        Matrix.setIdentityM(out, 0)
        val isPortraitView = viewH > viewW
        val bufW = if (isPortraitView) minOf(streamWidth, streamHeight).toFloat()
        else maxOf(streamWidth, streamHeight).toFloat()
        val bufH = if (isPortraitView) maxOf(streamWidth, streamHeight).toFloat()
        else minOf(streamWidth, streamHeight).toFloat()

        val viewAspect = viewW.toFloat() / viewH.toFloat()
        val bufAspect = bufW / bufH

        if (viewAspect > bufAspect) {
            Matrix.scaleM(out, 0, 1f, viewAspect / bufAspect, 1f)
        } else {
            Matrix.scaleM(out, 0, bufAspect / viewAspect, 1f, 1f)
        }
    }

    private fun computeFillMvp(out: FloatArray, targetW: Int, targetH: Int) {
        Matrix.setIdentityM(out, 0)
        val isPortraitTarget = targetH > targetW
        val bufW = if (isPortraitTarget) minOf(streamWidth, streamHeight).toFloat()
        else maxOf(streamWidth, streamHeight).toFloat()
        val bufH = if (isPortraitTarget) maxOf(streamWidth, streamHeight).toFloat()
        else minOf(streamWidth, streamHeight).toFloat()
        val targetAspect = targetW.toFloat() / targetH.toFloat()
        val bufAspect = bufW / bufH
        if (targetAspect > bufAspect) {
            Matrix.scaleM(out, 0, 1f, targetAspect / bufAspect, 1f)
        } else {
            Matrix.scaleM(out, 0, bufAspect / targetAspect, 1f, 1f)
        }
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
    }
}
