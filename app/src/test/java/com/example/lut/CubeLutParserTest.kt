package com.example.lut

import com.example.gl.GlShaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class CubeLutParserTest {

    @Test
    fun parsesValid2x2x2IdentityCube() {
        val text = """
            # Identity 2x2x2 test LUT
            TITLE "Test Identity"
            LUT_3D_SIZE 2
            DOMAIN_MIN 0.0 0.0 0.0
            DOMAIN_MAX 1.0 1.0 1.0
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()

        val result = CubeLutParser.parse(
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)),
            id = "test_id",
            fallbackName = "Fallback"
        )
        assertTrue(result is CubeLutParser.ParseResult.Success)
        val lut = (result as CubeLutParser.ParseResult.Success).lut
        assertEquals("Test Identity", lut.name)
        assertEquals(2, lut.size)
        assertEquals(24, lut.rgbData.size)

        // Atlas dimensions: 2x1 tiles of 2x2 -> 4x2 = 32 RGBA bytes
        assertEquals(4, lut.atlasWidth)
        assertEquals(2, lut.atlasHeight)
        val buf = lut.toRgbaAtlasBuffer()
        assertEquals(32, buf.remaining())
    }

    @Test
    fun rejects1DCubeWithClearError() {
        val text = """
            LUT_1D_SIZE 3
            0.0 0.0 0.0
            0.5 0.5 0.5
            1.0 1.0 1.0
        """.trimIndent()
        val result = CubeLutParser.parse(
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)),
            id = "id1",
            fallbackName = "OneD"
        )
        assertTrue(result is CubeLutParser.ParseResult.Error)
    }

    @Test
    fun allBuiltInPresetsParseCleanly() {
        for (spec in BuiltInLuts.specs) {
            val content = BuiltInLuts.generateCubeFileText(spec)
            val result = CubeLutParser.parse(
                ByteArrayInputStream(content.toByteArray(Charsets.UTF_8)),
                id = spec.id,
                fallbackName = spec.name
            )
            assertTrue("Built-in ${spec.name} should parse", result is CubeLutParser.ParseResult.Success)
            val lut = (result as CubeLutParser.ParseResult.Success).lut
            assertEquals(17, lut.size)
            assertEquals(17 * 17 * 17 * 3, lut.rgbData.size)
            // Verify L2-cache-friendly atlas size
            assertTrue(lut.atlasWidth <= 100 && lut.atlasHeight <= 100)
        }
    }

    @Test
    fun whiteBalanceGainsMatchKelvinDirections() {
        val tungsten = GlShaders.kelvinToWbGain(3200)
        val shade = GlShaders.kelvinToWbGain(7500)
        assertTrue("3200K should boost blue relative to red", tungsten[2] > tungsten[0])
        assertTrue("7500K should boost red relative to blue", shade[0] > shade[2])
    }
}
