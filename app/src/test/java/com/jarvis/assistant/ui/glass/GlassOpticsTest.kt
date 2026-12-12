package com.jarvis.assistant.ui.glass

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The new glass shader must accept every uniform the classic shader takes (the existing code feeds both), and must declare
 * the extra uniforms that [GlassOptics.applyOptics] sets. A missing name would throw when a pane is built.
 */
class GlassOpticsTest {
    private fun uniforms(src: String): Set<String> =
        Regex("""uniform\s+\w+\s+(\w+)\s*;""").findAll(src).map { it.groupValues[1] }.toSet()

    @Test
    fun newShaderDeclaresEveryClassicUniform() {
        val missing = uniforms(GlassAgsl.SRC) - uniforms(GlassOptics.SRC)
        assertTrue("new glass shader is missing uniforms: $missing", missing.isEmpty())
    }

    @Test
    fun newShaderDeclaresTheOpticsUniforms() {
        val needed = setOf("ior", "dispersion", "lightMode", "rimGlow", "fresnelAmt", "specAmt", "lensRim", "lightDir")
        val missing = needed - uniforms(GlassOptics.SRC)
        assertTrue("optics uniforms not declared: $missing", missing.isEmpty())
    }

    @Test
    fun newShaderHasMainAndBalancedBraces() {
        val src = GlassOptics.SRC
        assertTrue(src.contains("half4 main(float2 coord)"))
        assertTrue(src.count { it == '{' } == src.count { it == '}' })
    }
}
