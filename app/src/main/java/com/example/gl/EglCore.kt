package com.example.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

/**
 * Minimal zero-dependency EGL 14 wrapper supporting OpenGL ES 3.0 (with ES 2.0 fallback)
 * and EGL_RECORDABLE_ANDROID so preview and MediaCodec H.264 share one context.
 */
class EglCore {

    var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private set
    var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private set
    var eglConfig: EGLConfig? = null
        private set
    var isEs3: Boolean = false
        private set
    private var currentSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            "Unable to initialize EGL14"
        }

        // Try OpenGL ES 3.0 first (Samsung Galaxy F12 Mali-G52 MP1 supports ES 3.2)
        val config3 = chooseConfig(es3 = true, requireRecordable = true)
            ?: chooseConfig(es3 = true, requireRecordable = false)
        if (config3 != null) {
            EGL14.eglGetError() // clear any prior probe error
            val ctxAttribs3 = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            val ctx3 = EGL14.eglCreateContext(eglDisplay, config3, EGL14.EGL_NO_CONTEXT, ctxAttribs3, 0)
            val err3 = EGL14.eglGetError()
            if (ctx3 != null && ctx3 != EGL14.EGL_NO_CONTEXT && err3 == EGL14.EGL_SUCCESS) {
                eglConfig = config3
                eglContext = ctx3
                isEs3 = true
            }
        }

        // Safe fallback to ES 2.0 if device/emulator doesn't expose a valid ES3 context
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            EGL14.eglGetError()
            val config2 = chooseConfig(es3 = false, requireRecordable = true)
                ?: chooseConfig(es3 = false, requireRecordable = false)
                ?: error("Unable to find compatible EGLConfig")
            val ctxAttribs2 = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val ctx2 = EGL14.eglCreateContext(eglDisplay, config2, EGL14.EGL_NO_CONTEXT, ctxAttribs2, 0)
            check(ctx2 != null && ctx2 != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL context" }
            eglConfig = config2
            eglContext = ctx2
            isEs3 = false
        }
    }

    private fun chooseConfig(es3: Boolean, requireRecordable: Boolean): EGLConfig? {
        val renderable = if (es3) {
            EGL14.EGL_OPENGL_ES2_BIT or EGLExt.EGL_OPENGL_ES3_BIT_KHR
        } else {
            EGL14.EGL_OPENGL_ES2_BIT
        }
        val attribs = if (requireRecordable) {
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, renderable,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
        } else {
            intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, renderable,
                EGL14.EGL_NONE
            )
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        val ok = EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0)
        if (!ok || numConfigs[0] <= 0) {
            EGL14.eglGetError()
            return null
        }
        return configs[0]
    }

    fun createWindowSurface(surface: Surface): EGLSurface {
        val attribs = intArrayOf(EGL14.EGL_NONE)
        val eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
        check(eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) {
            "Failed to create EGL window surface"
        }
        return eglSurface
    }

    fun createOffscreenSurface(width: Int, height: Int): EGLSurface {
        val attribs = intArrayOf(
            EGL14.EGL_WIDTH, width,
            EGL14.EGL_HEIGHT, height,
            EGL14.EGL_NONE
        )
        val eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, attribs, 0)
        check(eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) {
            "Failed to create EGL pbuffer surface"
        }
        return eglSurface
    }

    fun makeCurrent(surface: EGLSurface) {
        if (currentSurface == surface) return
        if (EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)) {
            currentSurface = surface
        }
    }

    fun makeNothingCurrent() {
        currentSurface = EGL14.EGL_NO_SURFACE
        EGL14.eglMakeCurrent(
            eglDisplay,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )
    }

    fun swapBuffers(surface: EGLSurface): Boolean {
        return EGL14.eglSwapBuffers(eglDisplay, surface)
    }

    fun setPresentationTime(surface: EGLSurface, nsecs: Long) {
        EGLExt.eglPresentationTimeANDROID(eglDisplay, surface, nsecs)
    }

    fun releaseSurface(surface: EGLSurface?) {
        if (surface != null && surface != EGL14.EGL_NO_SURFACE) {
            if (currentSurface == surface) currentSurface = EGL14.EGL_NO_SURFACE
            EGL14.eglDestroySurface(eglDisplay, surface)
        }
    }

    fun querySurfaceSize(surface: EGLSurface): Pair<Int, Int> {
        val w = IntArray(1)
        val h = IntArray(1)
        EGL14.eglQuerySurface(eglDisplay, surface, EGL14.EGL_WIDTH, w, 0)
        EGL14.eglQuerySurface(eglDisplay, surface, EGL14.EGL_HEIGHT, h, 0)
        return w[0] to h[0]
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            makeNothingCurrent()
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglConfig = null
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
