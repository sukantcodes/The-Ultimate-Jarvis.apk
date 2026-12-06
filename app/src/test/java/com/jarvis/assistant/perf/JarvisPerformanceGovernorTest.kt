package com.jarvis.assistant.perf

import org.junit.Assert.*
import org.junit.Test

class JarvisPerformanceGovernorTest {

    @Test
    fun adaptiveGovernorDropsTierUnderThermalOrFrameJankAndRespectsOverrides() {
        JarvisPerformanceGovernor.resetSamplesForTest()

        // Smooth 8ms frames -> Ultra Fluid
        repeat(20) { JarvisPerformanceGovernor.recordFrameTimeMs(8.5) }
        val smooth = JarvisPerformanceGovernor.evaluate()
        assertEquals(PerformanceTier.ULTRA_FLUID, smooth.activeTier)
        assertTrue(smooth.estimatedFps >= 60)

        // Simulated frame spikes -> steps down automatically without thrashing
        repeat(25) { JarvisPerformanceGovernor.recordFrameTimeMs(29.0) }
        val janky = JarvisPerformanceGovernor.evaluate()
        assertEquals(PerformanceTier.THERMAL_SAVER, janky.activeTier)

        // Thermal severity & power save rules
        assertEquals(
            PerformanceTier.BALANCED,
            JarvisPerformanceGovernor.computeRecommendedTier(18, 19.0, isPowerSave = false, thermalSeverity = 1)
        )
        assertEquals(
            PerformanceTier.THERMAL_SAVER,
            JarvisPerformanceGovernor.computeRecommendedTier(0, 8.0, isPowerSave = true, thermalSeverity = 0)
        )

        // Manual override takes precedence cleanly
        JarvisPerformanceGovernor.setOverride(PerformanceModeOverride.MAX_FLUID)
        assertEquals(PerformanceTier.ULTRA_FLUID, JarvisPerformanceGovernor.currentTier)
        JarvisPerformanceGovernor.resetSamplesForTest()
    }
}
