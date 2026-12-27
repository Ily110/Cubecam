package com.example.lut

import java.util.Locale
import kotlin.math.pow

/**
 * Generates real mathematically computed 17x17x17 .cube 3D LUT files on first launch
 * so users immediately experience live OpenGL ES 3D LUT color grading before importing custom files.
 */
object BuiltInLuts {

    private const val SIZE = 17

    data class Spec(
        val id: String,
        val name: String,
        val fileName: String,
        val transform: (Float, Float, Float) -> Triple<Float, Float, Float>
    )

    val specs: List<Spec> = listOf(
        Spec(
            id = "builtin_portra_warm",
            name = "Warm Film",
            fileName = "builtin_warm_film.cube",
            transform = { r, g, b ->
                // Soft filmic S-curve + warm golden highlights + gentle shadow lift
                val rr = filmCurve(r * 1.04f + 0.018f, 1.12f)
                val gg = filmCurve(g * 1.01f + 0.008f, 1.08f)
                val bb = filmCurve(b * 0.91f + 0.012f, 1.04f)
                Triple(
                    (rr * 0.96f + gg * 0.04f).coerceIn(0f, 1f),
                    (gg * 0.98f + rr * 0.02f).coerceIn(0f, 1f),
                    (bb * 0.94f + gg * 0.04f + 0.02f).coerceIn(0f, 1f)
                )
            }
        ),
        Spec(
            id = "builtin_cine_teal",
            name = "Cine Teal",
            fileName = "builtin_cine_teal.cube",
            transform = { r, g, b ->
                // Classic orange-highlights / teal-shadows split toning
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(1.6f)
                val highW = luma.pow(1.3f)
                val rr = filmCurve(r - 0.055f * shadowW + 0.075f * highW, 1.24f)
                val gg = filmCurve(g + 0.015f * shadowW + 0.018f * highW, 1.18f)
                val bb = filmCurve(b + 0.080f * shadowW - 0.065f * highW, 1.16f)
                Triple(rr.coerceIn(0f, 1f), gg.coerceIn(0f, 1f), bb.coerceIn(0f, 1f))
            }
        ),
        Spec(
            id = "builtin_silver_mono",
            name = "Tri-X B&W",
            fileName = "builtin_trix_bw.cube",
            transform = { r, g, b ->
                // Classic high-contrast panchromatic monochrome curve
                val mono = (0.31f * r + 0.56f * g + 0.13f * b).coerceIn(0f, 1f)
                val v = filmCurve(mono, 1.42f).let { (it * 0.94f + 0.03f).coerceIn(0f, 1f) }
                Triple(v, v, (v * 0.99f).coerceIn(0f, 1f))
            }
        ),
        Spec(
            id = "builtin_emerald",
            name = "Fuji Vivid",
            fileName = "builtin_fuji_vivid.cube",
            transform = { r, g, b ->
                // Punchy greens & crisp cool shadows inspired by slide film
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 1.18f
                val sr = luma + (r - luma) * sat
                val sg = luma + (g - luma) * (sat + 0.05f)
                val sb = luma + (b - luma) * sat
                Triple(
                    filmCurve(sr * 0.99f, 1.22f).coerceIn(0f, 1f),
                    filmCurve(sg * 1.03f + 0.006f, 1.18f).coerceIn(0f, 1f),
                    filmCurve(sb * 1.02f + 0.012f, 1.18f).coerceIn(0f, 1f)
                )
            }
        )
    )

    fun generateCubeFileText(spec: Spec): String {
        val sb = StringBuilder(SIZE * SIZE * SIZE * 26 + 128)
        sb.append("TITLE \"").append(spec.name).append("\"\n")
        sb.append("LUT_3D_SIZE ").append(SIZE).append('\n')
        val maxIdx = (SIZE - 1).toFloat()
        for (b in 0 until SIZE) {
            val bf = b / maxIdx
            for (g in 0 until SIZE) {
                val gf = g / maxIdx
                for (r in 0 until SIZE) {
                    val rf = r / maxIdx
                    val (ro, go, bo) = spec.transform(rf, gf, bf)
                    sb.append(String.format(Locale.US, "%.5f %.5f %.5f\n", ro, go, bo))
                }
            }
        }
        return sb.toString()
    }

    private fun filmCurve(x: Float, contrast: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val p = c.pow(contrast)
        val q = (1f - c).pow(contrast)
        return p / (p + q)
    }
}
