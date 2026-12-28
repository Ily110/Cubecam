package com.example.gl

import android.opengl.GLES30

/**
 * Dual-tier shader definitions:
 * - Primary: OpenGL ES 3.0 (#version 300 es) optimized for Mali-G52 MP1 / Exynos 850.
 * - Fallback: OpenGL ES 2.0 (#version 100) for maximum compatibility with emulators / legacy drivers.
 *
 * Uses a tiled 2D RGBA8 atlas for 3D .cube LUT lookup: only 2 texture fetches + 1 mix() per pixel.
 * Also supports baked-in 65:24 XPan cinema matte masking directly in the shader for true playback.
 */
object GlShaders {

    val VERTEX_SHADER_ES3: String = """
        #version 300 es
        layout(location = 0) in vec4 aPosition;
        layout(location = 1) in vec4 aTexCoord;
        uniform mat4 uTexMatrix;
        uniform mat4 uMvpMatrix;
        out vec2 vTexCoord;
        out vec2 vScreenUv;
        void main() {
            gl_Position = uMvpMatrix * aPosition;
            vTexCoord = (uTexMatrix * aTexCoord).xy;
            vScreenUv = gl_Position.xy * 0.5 + 0.5;
        }
    """.trimIndent()

    val FRAGMENT_SHADER_ES3: String = """
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision mediump float;

        in vec2 vTexCoord;
        in vec2 vScreenUv;
        layout(location = 0) out vec4 fragColor;

        uniform samplerExternalOES uCameraTex;
        uniform sampler2D uLutTex;
        uniform float uHasLut;
        uniform float uLutSize;
        uniform float uAtlasCols;
        uniform vec2 uAtlasSize;
        uniform float uLutIntensity;
        uniform float uEvScale;
        uniform vec3 uWbGain;
        uniform float uXpanMask;
        uniform vec4 uXpanRect;

        vec3 applyCubeLut(vec3 color) {
            float n = uLutSize;
            vec3 c = clamp(color, 0.0, 1.0);
            float blueSlice = c.b * (n - 1.0);
            float b0 = floor(blueSlice);
            float b1 = min(b0 + 1.0, n - 1.0);
            float frac = blueSlice - b0;

            float tx0 = mod(b0, uAtlasCols);
            float ty0 = floor(b0 / uAtlasCols);
            float tx1 = mod(b1, uAtlasCols);
            float ty1 = floor(b1 / uAtlasCols);

            vec2 invAtlas = 1.0 / uAtlasSize;
            vec2 inner = c.rg * (n - 1.0) + 0.5;
            vec2 uv0 = (vec2(tx0, ty0) * n + inner) * invAtlas;
            vec2 uv1 = (vec2(tx1, ty1) * n + inner) * invAtlas;

            vec3 s0 = texture(uLutTex, uv0).rgb;
            vec3 s1 = texture(uLutTex, uv1).rgb;
            return mix(s0, s1, frac);
        }

        void main() {
            if (uXpanMask > 0.5) {
                if (vScreenUv.x < uXpanRect.x || vScreenUv.x > uXpanRect.z ||
                    vScreenUv.y < uXpanRect.y || vScreenUv.y > uXpanRect.w) {
                    fragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    return;
                }
            }
            vec3 color = texture(uCameraTex, vTexCoord).rgb;
            color = clamp(color * uWbGain * uEvScale, 0.0, 1.0);
            if (uHasLut > 0.5 && uLutIntensity > 0.001) {
                vec3 graded = applyCubeLut(color);
                color = mix(color, graded, uLutIntensity);
            }
            fragColor = vec4(color, 1.0);
        }
    """.trimIndent()

    val VERTEX_SHADER_ES2: String = """
        attribute vec4 aPosition;
        attribute vec4 aTexCoord;
        uniform mat4 uTexMatrix;
        uniform mat4 uMvpMatrix;
        varying vec2 vTexCoord;
        varying vec2 vScreenUv;
        void main() {
            gl_Position = uMvpMatrix * aPosition;
            vTexCoord = (uTexMatrix * aTexCoord).xy;
            vScreenUv = gl_Position.xy * 0.5 + 0.5;
        }
    """.trimIndent()

    val FRAGMENT_SHADER_ES2: String = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;

        varying vec2 vTexCoord;
        varying vec2 vScreenUv;

        uniform samplerExternalOES uCameraTex;
        uniform sampler2D uLutTex;
        uniform float uHasLut;
        uniform float uLutSize;
        uniform float uAtlasCols;
        uniform vec2 uAtlasSize;
        uniform float uLutIntensity;
        uniform float uEvScale;
        uniform vec3 uWbGain;
        uniform float uXpanMask;
        uniform vec4 uXpanRect;

        vec3 applyCubeLut(vec3 color) {
            float n = uLutSize;
            vec3 c = clamp(color, 0.0, 1.0);
            float blueSlice = c.b * (n - 1.0);
            float b0 = floor(blueSlice);
            float b1 = min(b0 + 1.0, n - 1.0);
            float frac = blueSlice - b0;

            float tx0 = mod(b0, uAtlasCols);
            float ty0 = floor(b0 / uAtlasCols);
            float tx1 = mod(b1, uAtlasCols);
            float ty1 = floor(b1 / uAtlasCols);

            vec2 invAtlas = 1.0 / uAtlasSize;
            vec2 inner = c.rg * (n - 1.0) + 0.5;
            vec2 uv0 = (vec2(tx0, ty0) * n + inner) * invAtlas;
            vec2 uv1 = (vec2(tx1, ty1) * n + inner) * invAtlas;

            vec3 s0 = texture2D(uLutTex, uv0).rgb;
            vec3 s1 = texture2D(uLutTex, uv1).rgb;
            return mix(s0, s1, frac);
        }

        void main() {
            if (uXpanMask > 0.5) {
                if (vScreenUv.x < uXpanRect.x || vScreenUv.x > uXpanRect.z ||
                    vScreenUv.y < uXpanRect.y || vScreenUv.y > uXpanRect.w) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    return;
                }
            }
            vec3 color = texture2D(uCameraTex, vTexCoord).rgb;
            color = clamp(color * uWbGain * uEvScale, 0.0, 1.0);
            if (uHasLut > 0.5 && uLutIntensity > 0.001) {
                vec3 graded = applyCubeLut(color);
                color = mix(color, graded, uLutIntensity);
            }
            gl_FragColor = vec4(color, 1.0);
        }
    """.trimIndent()

    val PASSTHROUGH_FRAGMENT_ES3: String = """
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision mediump float;
        in vec2 vTexCoord;
        layout(location = 0) out vec4 fragColor;
        uniform samplerExternalOES uCameraTex;
        void main() {
            fragColor = vec4(texture(uCameraTex, vTexCoord).rgb, 1.0);
        }
    """.trimIndent()

    val PASSTHROUGH_FRAGMENT_ES2: String = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTexCoord;
        uniform samplerExternalOES uCameraTex;
        void main() {
            gl_FragColor = vec4(texture2D(uCameraTex, vTexCoord).rgb, 1.0);
        }
    """.trimIndent()

    val COPY_VERTEX_ES3: String = """
        #version 300 es
        layout(location = 0) in vec4 aPosition;
        layout(location = 1) in vec4 aTexCoord;
        out vec2 vTexCoord;
        void main() {
            gl_Position = aPosition;
            vTexCoord = aTexCoord.xy;
        }
    """.trimIndent()

    val COPY_FRAGMENT_ES3: String = """
        #version 300 es
        precision mediump float;
        in vec2 vTexCoord;
        layout(location = 0) out vec4 fragColor;
        uniform sampler2D uTex;
        void main() {
            fragColor = vec4(texture(uTex, vTexCoord).rgb, 1.0);
        }
    """.trimIndent()

    val COPY_VERTEX_ES2: String = """
        attribute vec4 aPosition;
        attribute vec4 aTexCoord;
        varying vec2 vTexCoord;
        void main() {
            gl_Position = aPosition;
            vTexCoord = aTexCoord.xy;
        }
    """.trimIndent()

    val COPY_FRAGMENT_ES2: String = """
        precision mediump float;
        varying vec2 vTexCoord;
        uniform sampler2D uTex;
        void main() {
            gl_FragColor = vec4(texture2D(uTex, vTexCoord).rgb, 1.0);
        }
    """.trimIndent()

    fun createProgram(isEs3: Boolean): Int {
        val vsSrc = if (isEs3) VERTEX_SHADER_ES3 else VERTEX_SHADER_ES2
        val fsSrc = if (isEs3) FRAGMENT_SHADER_ES3 else FRAGMENT_SHADER_ES2
        return linkProgram(vsSrc, fsSrc, isEs3)
    }

    fun createPassthroughProgram(isEs3: Boolean): Int {
        val vsSrc = if (isEs3) VERTEX_SHADER_ES3 else VERTEX_SHADER_ES2
        val fsSrc = if (isEs3) PASSTHROUGH_FRAGMENT_ES3 else PASSTHROUGH_FRAGMENT_ES2
        return linkProgram(vsSrc, fsSrc, isEs3)
    }

    fun createCopy2dProgram(isEs3: Boolean): Int {
        val vsSrc = if (isEs3) COPY_VERTEX_ES3 else COPY_VERTEX_ES2
        val fsSrc = if (isEs3) COPY_FRAGMENT_ES3 else COPY_FRAGMENT_ES2
        return linkProgram(vsSrc, fsSrc, isEs3)
    }

    private fun linkProgram(vsSrc: String, fsSrc: String, isEs3: Boolean): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        if (vs == 0) return 0
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        if (fs == 0) {
            GLES30.glDeleteShader(vs)
            return 0
        }
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        if (!isEs3) {
            GLES30.glBindAttribLocation(program, 0, "aPosition")
            GLES30.glBindAttribLocation(program, 1, "aTexCoord")
        }
        GLES30.glLinkProgram(program)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (linked[0] != GLES30.GL_TRUE) {
            GLES30.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] != GLES30.GL_TRUE) {
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private val WB_3200 = floatArrayOf(0.84f, 0.96f, 1.24f) // Tungsten cool compensation
    private val WB_5500 = floatArrayOf(1.02f, 1.00f, 0.98f) // Neutral Daylight
    private val WB_6500 = floatArrayOf(1.10f, 1.01f, 0.90f) // Slightly warm Cloudy
    private val WB_7500 = floatArrayOf(1.19f, 1.02f, 0.82f) // Warm Shade compensation
    private val WB_AUTO = floatArrayOf(1.0f, 1.0f, 1.0f)    // Auto

    /**
     * Converts a Kelvin white balance preset (or Auto = 0) into fast zero-allocation RGB gains.
     */
    fun kelvinToWbGain(kelvin: Int): FloatArray {
        return when (kelvin) {
            3200 -> WB_3200
            5500 -> WB_5500
            6500 -> WB_6500
            7500 -> WB_7500
            else -> WB_AUTO
        }
    }
}
