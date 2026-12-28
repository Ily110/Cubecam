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
        ),
        Spec(
            id = "builtin_kodak_gold",
            name = "Kodak Gold",
            fileName = "builtin_kodak_gold.cube",
            transform = { r, g, b ->
                // Sunny nostalgic amber mids with creamy highlights
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val midW = (4f * luma * (1f - luma)).coerceIn(0f, 1f)
                val rr = filmCurve(r * 1.07f + 0.03f * midW + 0.012f, 1.14f)
                val gg = filmCurve(g * 1.02f + 0.02f * midW + 0.005f, 1.10f)
                val bb = filmCurve(b * 0.86f - 0.01f * midW + 0.02f, 1.06f)
                Triple(rr.coerceIn(0f, 1f), gg.coerceIn(0f, 1f), bb.coerceIn(0f, 1f))
            }
        ),
        Spec(
            id = "builtin_cinestill_800",
            name = "Cine 800T",
            fileName = "builtin_cine_800t.cube",
            transform = { r, g, b ->
                // Tungsten night cinema stock: cool cyan shadows + glowing warm highlights
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sh = (1f - luma).pow(1.4f)
                val hi = luma.pow(1.6f)
                val rr = filmCurve(r * 0.94f - 0.035f * sh + 0.11f * hi + 0.015f, 1.18f)
                val gg = filmCurve(g * 1.01f + 0.025f * sh + 0.01f * hi + 0.012f, 1.16f)
                val bb = filmCurve(b * 1.12f + 0.085f * sh - 0.08f * hi + 0.02f, 1.12f)
                Triple(rr.coerceIn(0f, 1f), gg.coerceIn(0f, 1f), bb.coerceIn(0f, 1f))
            }
        ),
        Spec(
            id = "builtin_classic_chrome",
            name = "Chrome",
            fileName = "builtin_classic_chrome.cube",
            transform = { r, g, b ->
                // Muted documentary palette with deep slate shadows & refined reds
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 0.78f
                val sr = luma + (r - luma) * sat
                val sg = luma + (g - luma) * sat
                val sb = luma + (b - luma) * sat
                val sh = (1f - luma).pow(1.5f)
                Triple(
                    filmCurve(sr * 1.01f - 0.02f * sh, 1.24f).coerceIn(0f, 1f),
                    filmCurve(sg * 1.00f + 0.005f * sh, 1.22f).coerceIn(0f, 1f),
                    filmCurve(sb * 0.97f + 0.03f * sh, 1.18f).coerceIn(0f, 1f)
                )
            }
        ),
        Spec(
            id = "builtin_bleach_bypass",
            name = "Bleach",
            fileName = "builtin_bleach_bypass.cube",
            transform = { r, g, b ->
                // Gritty desaturated silver-retention cinema contrast
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 0.48f
                val sr = luma + (r - luma) * sat
                val sg = luma + (g - luma) * sat
                val sb = luma + (b - luma) * sat
                Triple(
                    filmCurve(sr * 0.99f, 1.48f).coerceIn(0f, 1f),
                    filmCurve(sg * 1.00f, 1.48f).coerceIn(0f, 1f),
                    filmCurve(sb * 1.02f + 0.01f, 1.44f).coerceIn(0f, 1f)
                )
            }
        ),
        Spec(
            id = "builtin_noir_fade",
            name = "Noir Fade",
            fileName = "builtin_noir_fade.cube",
            transform = { r, g, b ->
                // Matte darkroom B&W print with lifted charcoal blacks and silky whites
                val mono = (0.28f * r + 0.59f * g + 0.13f * b).coerceIn(0f, 1f)
                val v = filmCurve(mono, 1.32f)
                val faded = (v * 0.80f + 0.09f).coerceIn(0f, 1f)
                Triple(faded, faded, (faded * 1.02f).coerceIn(0f, 1f))
            }
        ),
        Spec(
            id = "builtin_soft_pastel",
            name = "Pastel",
            fileName = "builtin_soft_pastel.cube",
            transform = { r, g, b ->
                // Airy low-contrast highlights with gentle mint-cool shadows
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 0.88f
                val sr = luma + (r - luma) * sat
                val sg = luma + (g - luma) * sat
                val sb = luma + (b - luma) * sat
                val lift = 0.055f
                Triple(
                    (filmCurve(sr, 0.94f) * 0.92f + lift + 0.015f).coerceIn(0f, 1f),
                    (filmCurve(sg, 0.92f) * 0.93f + lift + 0.018f).coerceIn(0f, 1f),
                    (filmCurve(sb, 0.90f) * 0.92f + lift + 0.032f).coerceIn(0f, 1f)
                )
            }
        ),
        Spec(
            id = "builtin_sepia_print",
            name = "Sepia",
            fileName = "builtin_sepia_print.cube",
            transform = { r, g, b ->
                // Archival warm darkroom sepia silver print
                val mono = (0.30f * r + 0.58f * g + 0.12f * b).coerceIn(0f, 1f)
                val c = filmCurve(mono, 1.24f)
                Triple(
                    (c * 1.08f + 0.035f).coerceIn(0f, 1f),
                    (c * 0.92f + 0.018f).coerceIn(0f, 1f),
                    (c * 0.72f + 0.010f).coerceIn(0f, 1f)
                )
            }
        ),
        Spec(
            id = "builtin_cyber_neon",
            name = "Neon",
            fileName = "builtin_cyber_neon.cube",
            transform = { r, g, b ->
                // Punchy magenta/cyan night-street split toning
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sh = (1f - luma).pow(1.35f)
                val hi = luma.pow(1.2f)
                val rr = filmCurve(r * 1.04f + 0.03f * sh + 0.09f * hi, 1.28f)
                val gg = filmCurve(g * 0.93f + 0.045f * sh - 0.04f * hi, 1.26f)
                val bb = filmCurve(b * 1.12f + 0.11f * sh + 0.06f * hi, 1.22f)
                Triple(rr.coerceIn(0f, 1f), gg.coerceIn(0f, 1f), bb.coerceIn(0f, 1f))
            }
        )
    )

    fun buildCubeLutDirect(spec: Spec): CubeLut {
        val data = FloatArray(SIZE * SIZE * SIZE * 3)
        val maxIdx = (SIZE - 1).toFloat()
        var idx = 0
        var accR = 0f
        var accG = 0f
        var accB = 0f
        var samples = 0
        for (b in 0 until SIZE) {
            val bf = b / maxIdx
            for (g in 0 until SIZE) {
                val gf = g / maxIdx
                for (r in 0 until SIZE) {
                    val rf = r / maxIdx
                    val (ro, go, bo) = spec.transform(rf, gf, bf)
                    val cr = ro.coerceIn(0f, 1f)
                    val cg = go.coerceIn(0f, 1f)
                    val cb = bo.coerceIn(0f, 1f)
                    data[idx++] = cr
                    data[idx++] = cg
                    data[idx++] = cb
                    if (r in 5..11 && g in 5..11 && b in 5..11) {
                        accR += cr
                        accG += cg
                        accB += cb
                        samples++
                    }
                }
            }
        }
        val denom = samples.coerceAtLeast(1).toFloat()
        val ar = ((accR / denom) * 255f).toInt().coerceIn(0, 255)
        val ag = ((accG / denom) * 255f).toInt().coerceIn(0, 255)
        val ab = ((accB / denom) * 255f).toInt().coerceIn(0, 255)
        val accent = (0xFFL shl 24) or (ar.toLong() shl 16) or (ag.toLong() shl 8) or ab.toLong()
        return CubeLut(
            id = spec.id,
            name = spec.name,
            size = SIZE,
            rgbData = data,
            accentArgb = accent
        )
    }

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
