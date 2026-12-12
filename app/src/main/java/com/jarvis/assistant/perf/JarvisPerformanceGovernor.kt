package com.jarvis.assistant.perf

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.FrameMetrics
import android.view.Window
import com.jarvis.assistant.ui.glass.AuroraClock
import java.util.WeakHashMap
import kotlin.math.roundToInt

enum class PerformanceTier(
    val label: String,
    val backdropFrameIntervalMs: Long,
    val glassDownsampleFactor: Float,
    val orbTargetFps: Int,
    val webGlDprCap: Float
) {
    // Ultra Fluid now repaints the glass backdrop on every display refresh (up to 120 Hz) and lets the orb run at 90, so a 90/120 Hz panel is
    // fed new motion on nearly every refresh. The governor steps down by itself the moment frames start to slip.
    ULTRA_FLUID("Ultra Fluid", 8L, 1.0f, 90, 2.0f),
    BALANCED("Balanced", 33L, 1.25f, 60, 1.5f),
    THERMAL_SAVER("Thermal / Battery Saver", 110L, 1.75f, 30, 1.0f)
}

enum class PerformanceModeOverride(val label: String) {
    AUTO("Auto Adaptive"),
    MAX_FLUID("Force Fluid (60-120Hz)"),
    BATTERY_ECO("Battery / Thermal Eco")
}

data class FramePacingSnapshot(
    val sampleCount: Int,
    val avgFrameMs: Double,
    val p90FrameMs: Double,
    val estimatedFps: Int,
    val jankPercent: Int,
    val activeTier: PerformanceTier,
    val powerSaveActive: Boolean,
    val thermalSeverity: Int,
    val userOverride: PerformanceModeOverride
)

/**
 * Adaptive GPU & frame-pacing governor powered by real Android [FrameMetrics],
 * [PowerManager] battery-saver & thermal severity, and user override.
 * Dynamically tunes glass backdrop cadence, blur downsampling, and WebGL budgets.
 */
object JarvisPerformanceGovernor {

    private val lock = Any()
    private val frameWindowMs = ArrayDeque<Double>(64)
    private val attachedListeners = WeakHashMap<Activity, Window.OnFrameMetricsAvailableListener>()
    private val metricsHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile var currentTier: PerformanceTier = PerformanceTier.ULTRA_FLUID
        private set

    @Volatile var userOverride: PerformanceModeOverride = PerformanceModeOverride.AUTO
        private set

    fun setOverride(override: PerformanceModeOverride, context: Context? = null) {
        userOverride = override
        evaluate(context)
    }

    fun attachWindow(activity: Activity) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val window = activity.window ?: return
        if (attachedListeners.containsKey(activity)) return

        val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
            val totalNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (totalNs > 0L && totalNs < 1_000_000_000L) {
                recordFrameTimeMs(totalNs / 1_000_000.0, activity)
            }
        }
        runCatching {
            window.addOnFrameMetricsAvailableListener(listener, metricsHandler)
            attachedListeners[activity] = listener
        }
    }

    fun detachWindow(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val listener = attachedListeners.remove(activity) ?: return
        runCatching { activity.window?.removeOnFrameMetricsAvailableListener(listener) }
    }

    internal fun recordFrameTimeMs(durationMs: Double, context: Context? = null) {
        synchronized(lock) {
            if (frameWindowMs.size >= 60) frameWindowMs.removeFirst()
            frameWindowMs.addLast(durationMs)
        }
        evaluate(context)
    }

    fun evaluate(context: Context? = null): FramePacingSnapshot {
        val powerSave = runCatching {
            val pm = context?.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        }.getOrDefault(false)

        val thermal = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && context != null) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.currentThermalStatus ?: 0
            } else 0
        }.getOrDefault(0)

        val samples: List<Double> = synchronized(lock) { frameWindowMs.toList() }
        val avg = if (samples.isEmpty()) 11.0 else samples.average()
        val sorted = samples.sorted()
        val p90 = if (sorted.isEmpty()) 14.0 else sorted[((sorted.size - 1) * 9 / 10).coerceIn(0, sorted.lastIndex)]
        val jankCount = samples.count { it > 16.8 }
        val jankPct = if (samples.isEmpty()) 0 else ((jankCount * 100.0) / samples.size).roundToInt().coerceIn(0, 100)
        val estFps = (1000.0 / avg.coerceAtLeast(8.0)).roundToInt().coerceIn(15, 120)

        val recommended = if (com.jarvis.assistant.util.VenomMode.active() && thermal < 4) {
            // Pitch Venom Black is flat and light, so it never steps down for jank; only a genuinely overheating phone does.
            PerformanceTier.ULTRA_FLUID
        } else computeRecommendedTier(
            jankPercent = jankPct,
            p90FrameMs = p90,
            isPowerSave = powerSave,
            thermalSeverity = thermal,
            override = userOverride
        )
        currentTier = recommended
        AuroraClock.frameIntervalMs = recommended.backdropFrameIntervalMs

        return FramePacingSnapshot(
            sampleCount = samples.size,
            avgFrameMs = avg,
            p90FrameMs = p90,
            estimatedFps = estFps,
            jankPercent = jankPct,
            activeTier = recommended,
            powerSaveActive = powerSave,
            thermalSeverity = thermal,
            userOverride = userOverride
        )
    }

    /**
     * Pure deterministic tier selector tested under JVM unit tests:
     * Steps quality down cleanly when thermal throttling, battery saver, or real frame-time jank rises.
     */
    fun computeRecommendedTier(
        jankPercent: Int,
        p90FrameMs: Double,
        isPowerSave: Boolean,
        thermalSeverity: Int,
        override: PerformanceModeOverride = PerformanceModeOverride.AUTO
    ): PerformanceTier = when (override) {
        PerformanceModeOverride.MAX_FLUID -> PerformanceTier.ULTRA_FLUID
        PerformanceModeOverride.BATTERY_ECO -> PerformanceTier.THERMAL_SAVER
        PerformanceModeOverride.AUTO -> when {
            isPowerSave || thermalSeverity >= 3 || jankPercent >= 35 || p90FrameMs >= 26.0 -> PerformanceTier.THERMAL_SAVER
            thermalSeverity >= 2 || jankPercent >= 15 || p90FrameMs >= 18.0 -> PerformanceTier.BALANCED
            else -> PerformanceTier.ULTRA_FLUID
        }
    }

    internal fun resetSamplesForTest() {
        synchronized(lock) { frameWindowMs.clear() }
        userOverride = PerformanceModeOverride.AUTO
        currentTier = PerformanceTier.ULTRA_FLUID
    }
}
