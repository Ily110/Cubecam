package com.example.lut

import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lightweight metadata for a saved LUT pill (kept in memory for zero-overhead UI rendering).
 */
data class LutPreset(
    val id: String,
    val name: String,
    val size: Int,
    val accentArgb: Long,
    val fileName: String,
    val isBuiltIn: Boolean = false
)

/**
 * Fully parsed 3D .cube LUT ready to upload as a tiled 2D RGBA8 texture atlas to OpenGL ES.
 */
class CubeLut(
    val id: String,
    val name: String,
    val size: Int,
    val rgbData: FloatArray,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val accentArgb: Long = 0xFFFFFFFFL
) {
    /** Number of blue-slice columns in the 2D tiled atlas. */
    val atlasCols: Int = ceil(sqrt(size.toDouble())).toInt()

    /** Number of blue-slice rows in the 2D tiled atlas. */
    val atlasRows: Int = ceil(size.toDouble() / atlasCols.toDouble()).toInt()

    /** Atlas texture width in pixels (<= 585px even for 65^3 LUTs -> L2 cache friendly). */
    val atlasWidth: Int = atlasCols * size

    /** Atlas texture height in pixels. */
    val atlasHeight: Int = atlasRows * size

    /**
     * Packs the N*N*N RGB floats (R fastest, then G, then B) into a tightly packed 2D RGBA8
     * tiled atlas ByteBuffer suitable for GL_TEXTURE_2D with GL_LINEAR filtering.
     */
    fun toRgbaAtlasBuffer(): ByteBuffer {
        val bytes = ByteArray(atlasWidth * atlasHeight * 4)
        val n = size
        val cols = atlasCols
        val w = atlasWidth
        val src = rgbData
        var srcIdx = 0

        for (b in 0 until n) {
            val tileX = (b % cols) * n
            val tileY = (b / cols) * n
            for (g in 0 until n) {
                val py = tileY + g
                var dstIdx = (py * w + tileX) * 4
                for (r in 0 until n) {
                    val cr = (src[srcIdx].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    val cg = (src[srcIdx + 1].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    val cb = (src[srcIdx + 2].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    bytes[dstIdx] = cr
                    bytes[dstIdx + 1] = cg
                    bytes[dstIdx + 2] = cb
                    bytes[dstIdx + 3] = 255.toByte()
                    srcIdx += 3
                    dstIdx += 4
                }
            }
        }
        return ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            position(0)
        }
    }
}
