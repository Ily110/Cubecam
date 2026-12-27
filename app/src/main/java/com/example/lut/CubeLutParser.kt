package com.example.lut

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.roundToInt

/**
 * Fast, low-allocation parser for standard Adobe/Iridas 3D .cube LUT files.
 */
object CubeLutParser {

    const val MIN_LUT_SIZE = 2
    const val MAX_LUT_SIZE = 65

    sealed class ParseResult {
        data class Success(val lut: CubeLut) : ParseResult()
        data class Error(val message: String) : ParseResult()
    }

    fun parse(
        inputStream: InputStream,
        id: String,
        fallbackName: String
    ): ParseResult {
        var title: String? = null
        var lutSize = -1
        val domainMin = floatArrayOf(0f, 0f, 0f)
        val domainMax = floatArrayOf(1f, 1f, 1f)
        var rgbData: FloatArray? = null
        var cursor = 0
        var expectedValues = 0

        try {
            BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 16 * 1024).use { reader ->
                var rawLine: String? = reader.readLine()
                while (rawLine != null) {
                    val line = stripComment(rawLine).trim()
                    if (line.isNotEmpty()) {
                        val firstChar = line[0]
                        if (firstChar.isLetter()) {
                            when {
                                line.startsWith("TITLE", ignoreCase = true) -> {
                                    title = parseTitle(line)
                                }
                                line.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                                    val sizeVal = parseSingleInt(line)
                                        ?: return ParseResult.Error("Malformed LUT_3D_SIZE header")
                                    if (sizeVal < MIN_LUT_SIZE || sizeVal > MAX_LUT_SIZE) {
                                        return ParseResult.Error("LUT size $sizeVal out of range ($MIN_LUT_SIZE..$MAX_LUT_SIZE)")
                                    }
                                    lutSize = sizeVal
                                    expectedValues = sizeVal * sizeVal * sizeVal * 3
                                    rgbData = FloatArray(expectedValues)
                                }
                                line.startsWith("LUT_1D_SIZE", ignoreCase = true) -> {
                                    return ParseResult.Error("1D .cube LUTs are not supported; please import a 3D LUT")
                                }
                                line.startsWith("DOMAIN_MIN", ignoreCase = true) -> {
                                    parseTriplet(line.substring(10), domainMin)
                                }
                                line.startsWith("DOMAIN_MAX", ignoreCase = true) -> {
                                    parseTriplet(line.substring(10), domainMax)
                                }
                            }
                        } else {
                            val data = rgbData
                                ?: return ParseResult.Error("Missing LUT_3D_SIZE header before data")
                            if (cursor + 3 <= expectedValues) {
                                val parsed = parseDataTriplet(line, data, cursor)
                                if (!parsed) {
                                    return ParseResult.Error("Malformed RGB row at entry ${cursor / 3}")
                                }
                                cursor += 3
                            } else {
                                return ParseResult.Error("Extra RGB entries beyond ${lutSize}³")
                            }
                        }
                    }
                    rawLine = reader.readLine()
                }
            }
        } catch (t: Throwable) {
            return ParseResult.Error(t.message ?: "Unreadable .cube file")
        }

        val finalData = rgbData ?: return ParseResult.Error("Missing LUT_3D_SIZE header")
        if (cursor != expectedValues) {
            return ParseResult.Error("Expected ${expectedValues / 3} entries for ${lutSize}³ LUT, found ${cursor / 3}")
        }

        // Normalize values into [0..1] when custom DOMAIN_MIN / DOMAIN_MAX are specified
        val hasCustomDomain =
            domainMin[0] != 0f || domainMin[1] != 0f || domainMin[2] != 0f ||
                domainMax[0] != 1f || domainMax[1] != 1f || domainMax[2] != 1f
        if (hasCustomDomain) {
            val rSpan = (domainMax[0] - domainMin[0]).takeIf { it > 1e-5f } ?: 1f
            val gSpan = (domainMax[1] - domainMin[1]).takeIf { it > 1e-5f } ?: 1f
            val bSpan = (domainMax[2] - domainMin[2]).takeIf { it > 1e-5f } ?: 1f
            var i = 0
            while (i < expectedValues) {
                finalData[i] = ((finalData[i] - domainMin[0]) / rSpan).coerceIn(0f, 1f)
                finalData[i + 1] = ((finalData[i + 1] - domainMin[1]) / gSpan).coerceIn(0f, 1f)
                finalData[i + 2] = ((finalData[i + 2] - domainMin[2]) / bSpan).coerceIn(0f, 1f)
                i += 3
            }
        }

        val cleanName = title?.takeIf { it.isNotBlank() }?.take(22) ?: fallbackName.take(22)
        val accent = computeAccentColor(finalData, lutSize)

        return ParseResult.Success(
            CubeLut(
                id = id,
                name = cleanName,
                size = lutSize,
                rgbData = finalData,
                domainMin = domainMin,
                domainMax = domainMax,
                accentArgb = accent
            )
        )
    }

    /**
     * Derives a vibrant pill accent dot color by sampling the LUT's shadow/midtone/highlight shifts.
     */
    fun computeAccentColor(data: FloatArray, size: Int): Long {
        fun sample(r: Int, g: Int, b: Int): Triple<Float, Float, Float> {
            val idx = ((b * size + g) * size + r) * 3
            return Triple(data[idx], data[idx + 1], data[idx + 2])
        }
        val hi = (size - 1) * 3 / 4
        val lo = (size - 1) / 4
        val mid = (size - 1) / 2
        val (r1, g1, b1) = sample(hi, mid, lo) // warm sample
        val (r2, g2, b2) = sample(lo, mid, hi) // cool sample
        val (r3, g3, b3) = sample(mid, mid, mid) // neutral midtone

        // Blend skewed toward whichever region is more saturated so B&W shows silver-gray
        val satMid = maxOf(r3, g3, b3) - minOf(r3, g3, b3)
        val rr = (r1 * 0.45f + r2 * 0.30f + r3 * 0.25f).coerceIn(0f, 1f)
        val gg = (g1 * 0.45f + g2 * 0.30f + g3 * 0.25f).coerceIn(0f, 1f)
        val bb = (b1 * 0.45f + b2 * 0.30f + b3 * 0.25f).coerceIn(0f, 1f)

        val isMono = satMid < 0.04f &&
            kotlin.math.abs(r1 - g1) < 0.08f &&
            kotlin.math.abs(g1 - b1) < 0.08f
        if (isMono) {
            val lum = ((r3 * 0.299f + g3 * 0.587f + b3 * 0.114f).coerceIn(0.45f, 0.90f) * 255f).roundToInt()
            return (0xFFL shl 24) or (lum.toLong() shl 16) or (lum.toLong() shl 8) or lum.toLong()
        }

        // Lift brightness so dark LUT dots stay readable on dark glass chips
        val peak = maxOf(rr, gg, bb).coerceAtLeast(0.01f)
        val lift = if (peak < 0.72f) 0.85f / peak else 1.0f
        val ri = (rr * lift * 255f).roundToInt().coerceIn(0, 255)
        val gi = (gg * lift * 255f).roundToInt().coerceIn(0, 255)
        val bi = (bb * lift * 255f).roundToInt().coerceIn(0, 255)
        return (0xFFL shl 24) or (ri.toLong() shl 16) or (gi.toLong() shl 8) or bi.toLong()
    }

    private fun stripComment(line: String): String {
        val hash = line.indexOf('#')
        return if (hash >= 0) line.substring(0, hash) else line
    }

    private fun parseTitle(line: String): String {
        val rest = line.substring(5).trim()
        return rest.removeSurrounding("\"").trim()
    }

    private fun parseSingleInt(line: String): Int? {
        val parts = line.split(' ', '\t').filter { it.isNotEmpty() }
        return if (parts.size >= 2) parts[1].toIntOrNull() else null
    }

    private fun parseTriplet(rest: String, target: FloatArray) {
        val tokens = rest.trim().split(' ', '\t').filter { it.isNotEmpty() }
        if (tokens.size >= 3) {
            val r = tokens[0].toFloatOrNull()
            val g = tokens[1].toFloatOrNull()
            val b = tokens[2].toFloatOrNull()
            if (r != null && g != null && b != null) {
                target[0] = r
                target[1] = g
                target[2] = b
            }
        }
    }

    /** Fast manual tokenizer to avoid regex / split allocation on 35,937+ lines of a 33^3 LUT. */
    private fun parseDataTriplet(line: String, dest: FloatArray, offset: Int): Boolean {
        val len = line.length
        var i = 0
        var count = 0
        while (i < len && count < 3) {
            while (i < len && (line[i] == ' ' || line[i] == '\t')) i++
            if (i >= len) break
            val start = i
            while (i < len && line[i] != ' ' && line[i] != '\t') i++
            val token = line.substring(start, i)
            val v = token.toFloatOrNull() ?: return false
            dest[offset + count] = v
            count++
        }
        return count == 3
    }
}
