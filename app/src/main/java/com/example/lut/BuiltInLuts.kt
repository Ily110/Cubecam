package com.example.lut

import java.util.Locale
import kotlin.math.pow

/**
 * Curated library of real camera & cinema film-science 17x17x17 3D LUTs computed directly in RAM
 * using linear-light 3x3 color-crosstalk matrices and sensitometric H&D film toe/shoulder curves.
 * Zero bundled asset overhead so the APK stays ultra-compact (~2 MB) and launches instantaneously.
 */
object BuiltInLuts {

    private const val SIZE = 17

    data class Spec(
        val id: String,
        val name: String,
        val fileName: String,
        val accentArgb: Long,
        val transform: (Float, Float, Float) -> Triple<Float, Float, Float>
    )

    val specs: List<Spec> = listOf(
        // --- Kodak Color Negative & Print Stocks ---
        Spec(
            id = "builtin_kodak_gold",
            name = "Kodak Gold",
            fileName = "builtin_kodak_gold.cube",
            accentArgb = 0xFFE8B84BL,
            transform = { r, g, b ->
                // Kodak Gold 200: golden amber midtones, warm yellow bias, gentle shoulder
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.09f * lr + 0.04f * lg - 0.05f * lb
                val mg = 0.01f * lr + 1.03f * lg - 0.01f * lb
                val mb = -0.02f * lr + 0.04f * lg + 0.87f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val midW = (4f * luma * (1f - luma)).coerceIn(0f, 1f)
                Triple(
                    hdCurve(gr + 0.022f * midW, contrast = 1.15f, toe = 0.018f, shoulder = 0.985f),
                    hdCurve(gg + 0.016f * midW, contrast = 1.12f, toe = 0.014f, shoulder = 0.982f),
                    hdCurve(gb - 0.018f * midW, contrast = 1.08f, toe = 0.022f, shoulder = 0.955f)
                )
            }
        ),
        Spec(
            id = "builtin_portra_400",
            name = "Portra 400",
            fileName = "builtin_portra_400.cube",
            accentArgb = 0xFFE6C3A5L,
            transform = { r, g, b ->
                // Kodak Portra 400: flattering natural skin tones, soft highlight latitude, lifted toe
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.03f * lr + 0.03f * lg - 0.02f * lb
                val mg = 0.02f * lr + 0.99f * lg + 0.01f * lb
                val mb = -0.01f * lr + 0.03f * lg + 0.95f * lb
                var gr = toSrgb(mr)
                var gg = toSrgb(mg)
                var gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                // Gentle Portra saturation restraint keeps skin natural
                val sat = 0.94f
                gr = luma + (gr - luma) * sat
                gg = luma + (gg - luma) * sat
                gb = luma + (gb - luma) * sat
                val hiW = luma.pow(1.6f)
                Triple(
                    hdCurve(gr + 0.012f * hiW, contrast = 1.07f, toe = 0.024f, shoulder = 0.978f),
                    hdCurve(gg + 0.008f * hiW, contrast = 1.06f, toe = 0.022f, shoulder = 0.974f),
                    hdCurve(gb - 0.008f * hiW, contrast = 1.04f, toe = 0.028f, shoulder = 0.962f)
                )
            }
        ),
        Spec(
            id = "builtin_ektar_100",
            name = "Ektar 100",
            fileName = "builtin_ektar_100.cube",
            accentArgb = 0xFFD95842L,
            transform = { r, g, b ->
                // Kodak Ektar 100: vivid daylight primaries, crisp micro-contrast, rich reds & blues
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.14f * lr - 0.07f * lg - 0.03f * lb
                val mg = -0.02f * lr + 1.06f * lg - 0.03f * lb
                val mb = -0.02f * lr - 0.06f * lg + 1.12f * lb
                Triple(
                    hdCurve(toSrgb(mr), contrast = 1.24f, toe = 0.006f, shoulder = 0.992f),
                    hdCurve(toSrgb(mg), contrast = 1.20f, toe = 0.006f, shoulder = 0.988f),
                    hdCurve(toSrgb(mb), contrast = 1.22f, toe = 0.010f, shoulder = 0.990f)
                )
            }
        ),
        // --- Cinema Motion Picture Stocks ---
        Spec(
            id = "builtin_cinestill_800",
            name = "Cine 800T",
            fileName = "builtin_cine_800t.cube",
            accentArgb = 0xFF54A8C7L,
            transform = { r, g, b ->
                // CineStill 800T tungsten cinema stock: cool blue-cyan shadows, warm glowing highlights
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 0.93f * lr + 0.02f * lg - 0.01f * lb
                val mg = 0.01f * lr + 1.00f * lg + 0.03f * lb
                val mb = -0.04f * lr + 0.06f * lg + 1.15f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val sh = (1f - luma).pow(1.45f)
                val hi = luma.pow(1.8f)
                Triple(
                    hdCurve(gr - 0.028f * sh + 0.088f * hi, contrast = 1.19f, toe = 0.014f, shoulder = 0.990f),
                    hdCurve(gg + 0.018f * sh + 0.012f * hi, contrast = 1.17f, toe = 0.016f, shoulder = 0.980f),
                    hdCurve(gb + 0.068f * sh - 0.065f * hi, contrast = 1.13f, toe = 0.026f, shoulder = 0.960f)
                )
            }
        ),
        Spec(
            id = "builtin_cine_2383",
            name = "Cine 2383",
            fileName = "builtin_cine_2383.cube",
            accentArgb = 0xFF3B8E8CL,
            transform = { r, g, b ->
                // Kodak 2383 print film: dense teal shadows, golden skin highlights, filmic print density
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.06f * lr - 0.02f * lg - 0.04f * lb
                val mg = -0.01f * lr + 1.02f * lg + 0.02f * lb
                val mb = -0.04f * lr + 0.07f * lg + 0.98f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val sh = (1f - luma).pow(1.65f)
                val hi = luma.pow(1.35f)
                Triple(
                    hdCurve(gr - 0.048f * sh + 0.056f * hi, contrast = 1.28f, toe = 0.008f, shoulder = 0.982f),
                    hdCurve(gg + 0.014f * sh + 0.016f * hi, contrast = 1.24f, toe = 0.012f, shoulder = 0.976f),
                    hdCurve(gb + 0.062f * sh - 0.052f * hi, contrast = 1.20f, toe = 0.018f, shoulder = 0.945f)
                )
            }
        ),
        // --- Hasselblad Medium-Format Color Science ---
        Spec(
            id = "builtin_hasselblad",
            name = "Hasselblad",
            fileName = "builtin_hasselblad.cube",
            accentArgb = 0xFFD4A14EL,
            transform = { r, g, b ->
                // Hasselblad HNCS: extraordinarily clean tonal separation, natural warm skin,
                // refined yellow-to-orange roll-off, neutral deep shadows & crisp open blues
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.035f * lr + 0.012f * lg - 0.042f * lb
                val mg = 0.015f * lr + 1.008f * lg - 0.020f * lb
                val mb = -0.018f * lr - 0.016f * lg + 1.036f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                // Gentle medium-format highlight shoulder preserves skin texture and sky gradients
                val skinMask = ((gr - gb).coerceIn(0f, 1f) * (1f - kotlin.math.abs(luma - 0.58f) * 1.4f).coerceIn(0f, 1f))
                Triple(
                    hdCurve(gr + 0.014f * skinMask, contrast = 1.13f, toe = 0.008f, shoulder = 0.992f),
                    hdCurve(gg + 0.006f * skinMask, contrast = 1.12f, toe = 0.008f, shoulder = 0.990f),
                    hdCurve(gb - 0.006f * skinMask, contrast = 1.11f, toe = 0.010f, shoulder = 0.992f)
                )
            }
        ),
        Spec(
            id = "builtin_xpan_bw",
            name = "XPan B&W",
            fileName = "builtin_xpan_bw.cube",
            accentArgb = 0xFFB8BCC2L,
            transform = { r, g, b ->
                // Classic medium-format documentary monochrome (balanced Ilford Delta tonal curve)
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val monoLin = (0.28f * lr + 0.62f * lg + 0.10f * lb).coerceIn(0f, 1f)
                val v = hdCurve(toSrgb(monoLin), contrast = 1.26f, toe = 0.016f, shoulder = 0.980f)
                Triple(v, v, (v * 1.012f).coerceIn(0f, 1f))
            }
        ),
        // --- Yellow & Green Real Camera Film Palettes ---
        Spec(
            id = "builtin_yellow_film",
            name = "Yellow",
            fileName = "builtin_yellow_film.cube",
            accentArgb = 0xFFF0D044L,
            transform = { r, g, b ->
                // Sunlit golden-yellow rangefinder look: rich warm yellows, crisp blacks, gold highlights
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.10f * lr + 0.06f * lg - 0.04f * lb
                val mg = 0.05f * lr + 1.03f * lg - 0.03f * lb
                val mb = -0.02f * lr + 0.01f * lg + 0.78f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val midHi = luma.pow(0.85f)
                Triple(
                    hdCurve(gr + 0.028f * midHi, contrast = 1.18f, toe = 0.010f, shoulder = 0.988f),
                    hdCurve(gg + 0.022f * midHi, contrast = 1.16f, toe = 0.010f, shoulder = 0.976f),
                    hdCurve(gb - 0.032f * midHi, contrast = 1.12f, toe = 0.012f, shoulder = 0.915f)
                )
            }
        ),
        Spec(
            id = "builtin_fuji_green",
            name = "Green",
            fileName = "builtin_fuji_green.cube",
            accentArgb = 0xFF4EAD78L,
            transform = { r, g, b ->
                // Fuji Superia / Pro 400H inspired green film science: lush emerald mids, cool green-cyan toe
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 0.94f * lr + 0.01f * lg - 0.02f * lb
                val mg = 0.02f * lr + 1.09f * lg + 0.03f * lb
                val mb = -0.02f * lr + 0.05f * lg + 0.98f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val sh = (1f - luma).pow(1.4f)
                Triple(
                    hdCurve(gr - 0.022f * sh, contrast = 1.15f, toe = 0.012f, shoulder = 0.980f),
                    hdCurve(gg + 0.032f * sh, contrast = 1.14f, toe = 0.020f, shoulder = 0.992f),
                    hdCurve(gb + 0.016f * sh, contrast = 1.12f, toe = 0.018f, shoulder = 0.978f)
                )
            }
        ),
        // --- Street Camera Classic ---
        Spec(
            id = "builtin_ricoh_gr",
            name = "Ricoh GR",
            fileName = "builtin_ricoh_gr.cube",
            accentArgb = 0xFF3F7C66L,
            transform = { r, g, b ->
                // Ricoh GR Positive Film: punchy street contrast, deep blacks, rich emerald & cobalt
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val mr = 1.06f * lr - 0.04f * lg - 0.02f * lb
                val mg = -0.02f * lr + 1.08f * lg - 0.02f * lb
                val mb = -0.03f * lr - 0.02f * lg + 1.09f * lb
                val gr = toSrgb(mr)
                val gg = toSrgb(mg)
                val gb = toSrgb(mb)
                val luma = luma709(gr, gg, gb)
                val sh = (1f - luma).pow(1.6f)
                Triple(
                    hdCurve(gr - 0.016f * sh, contrast = 1.32f, toe = 0.004f, shoulder = 0.985f),
                    hdCurve(gg + 0.008f * sh, contrast = 1.30f, toe = 0.005f, shoulder = 0.988f),
                    hdCurve(gb + 0.012f * sh, contrast = 1.28f, toe = 0.008f, shoulder = 0.982f)
                )
            }
        ),
        Spec(
            id = "builtin_silver_mono",
            name = "Tri-X 400",
            fileName = "builtin_trix_bw.cube",
            accentArgb = 0xFF8D8C8AL,
            transform = { r, g, b ->
                // Kodak Tri-X 400: punchy red-weighted panchromatic silver-halide B&W
                val lr = toLinear(r)
                val lg = toLinear(g)
                val lb = toLinear(b)
                val monoLin = (0.36f * lr + 0.56f * lg + 0.08f * lb).coerceIn(0f, 1f)
                val v = hdCurve(toSrgb(monoLin), contrast = 1.44f, toe = 0.018f, shoulder = 0.972f)
                Triple(v, (v * 0.996f).coerceIn(0f, 1f), (v * 0.982f).coerceIn(0f, 1f))
            }
        )
    )

    fun buildCubeLutDirect(spec: Spec): CubeLut {
        val data = FloatArray(SIZE * SIZE * SIZE * 3)
        val maxIdx = (SIZE - 1).toFloat()
        var idx = 0
        for (b in 0 until SIZE) {
            val bf = b / maxIdx
            for (g in 0 until SIZE) {
                val gf = g / maxIdx
                for (r in 0 until SIZE) {
                    val rf = r / maxIdx
                    val (ro, go, bo) = spec.transform(rf, gf, bf)
                    data[idx++] = ro.coerceIn(0f, 1f)
                    data[idx++] = go.coerceIn(0f, 1f)
                    data[idx++] = bo.coerceIn(0f, 1f)
                }
            }
        }
        return CubeLut(
            id = spec.id,
            name = spec.name,
            size = SIZE,
            rgbData = data,
            accentArgb = spec.accentArgb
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

    private fun toLinear(srgb: Float): Float = srgb.coerceIn(0f, 1f).pow(2.2f)

    private fun toSrgb(linear: Float): Float = linear.coerceIn(0f, 1f).pow(1f / 2.2f)

    private fun luma709(r: Float, g: Float, b: Float): Float =
        0.2126f * r + 0.7152f * g + 0.0722f * b

    /** Sensitometric H&D S-curve with controllable shadow toe lift and highlight shoulder. */
    private fun hdCurve(x: Float, contrast: Float, toe: Float, shoulder: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val p = c.pow(contrast)
        val q = (1f - c).pow(contrast)
        val s = p / (p + q)
        return (toe + s * (shoulder - toe)).coerceIn(0f, 1f)
    }
}
