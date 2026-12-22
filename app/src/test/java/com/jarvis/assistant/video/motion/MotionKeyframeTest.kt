package com.jarvis.assistant.video.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MotionKeyframeTest {

    @Test
    fun easingCurves_hitExactEndpointsAndExpectedShapes() {
        val curves = listOf(
            EasingCurve.Linear,
            EasingCurve.EaseOut,
            EasingCurve.EaseOutQuint,
            EasingCurve.EaseIn,
            EasingCurve.EaseInOut,
            EasingCurve.CubicBezier.AlightMotionSnappy,
            EasingCurve.CubicBezier.AlightMotionOvershoot,
            EasingCurve.Bounce(),
            EasingCurve.Spring.PillOvershoot
        )
        for (curve in curves) {
            assertEquals("Start must be 0 for $curve", 0f, curve.sample(0f), 0.001f)
            assertEquals("End must be 1 for $curve", 1f, curve.sample(1f), 0.001f)
            assertEquals("Clamp < 0 for $curve", 0f, curve.sample(-0.5f), 0.001f)
            assertEquals("Clamp > 1 for $curve", 1f, curve.sample(1.5f), 0.001f)
        }

        // Spring & AlightMotionOvershoot visibly overshoot 1.0 before settling
        val springPeak = (1..99).maxOf { EasingCurve.Spring.PillOvershoot.sample(it / 100f) }
        assertTrue("Expected spring overshoot > 1.0, got $springPeak", springPeak > 1.01f)

        val bezierPeak = (1..99).maxOf { EasingCurve.CubicBezier.AlightMotionOvershoot.sample(it / 100f) }
        assertTrue("Expected cubic bezier overshoot > 1.0, got $bezierPeak", bezierPeak > 1.01f)

        // Bounce stays bounded in [0, 1] and rebounds around x=0.5..0.9
        val bounceMid = EasingCurve.Bounce().sample(0.55f)
        assertTrue("Bounce sample should be non-trivial", bounceMid in 0.5f..1.0f)
    }

    @Test
    fun colorAnimation_preservesVibrantHslAndAppliesBrightnessFlash() {
        val gold = 0xFFFFD21F.toInt()
        val cyan = 0xFF4CC3E8.toInt()
        val mid = MotionColorMath.lerpHsl(gold, cyan, 0.5f)
        val midHsl = MotionColorMath.rgbToHsl(mid)
        assertTrue("Perceptual HSL midpoint must stay vibrant (sat=${midHsl[1]})", midHsl[1] >= 0.70f)

        val flashed = MotionColorMath.transformColor(gold, brightnessBoost = 0.6f)
        assertTrue(MotionColorMath.red(flashed) >= MotionColorMath.red(gold))
        assertTrue(MotionColorMath.blue(flashed) > MotionColorMath.blue(gold))
    }

    @Test
    fun headline60FpsAnimation_isSmoothWithZeroJudder() {
        val headline = Motion3DLayer(
            id = "headline",
            y = KeyframeTrack.floatTrack(0f, Keyframe(0L, 24f, EasingCurve.EaseOut), Keyframe(400L, 0f)),
            z = KeyframeTrack.floatTrack(0f, Keyframe(0L, 120f, EasingCurve.EaseOut), Keyframe(400L, 0f)),
            rotationXDeg = KeyframeTrack.floatTrack(0f, Keyframe(0L, 18f, EasingCurve.EaseOut), Keyframe(400L, 0f)),
            scaleX = KeyframeTrack.floatTrack(1f, Keyframe(0L, 0.85f, EasingCurve.EaseOut), Keyframe(400L, 1.0f)),
            scaleY = KeyframeTrack.floatTrack(1f, Keyframe(0L, 0.85f, EasingCurve.EaseOut), Keyframe(400L, 1.0f)),
            width = KeyframeTrack.floatTrack(0f, Keyframe(0L, 0f, EasingCurve.EaseOut), Keyframe(400L, 936f)),
            opacity = KeyframeTrack.floatTrack(1f, Keyframe(0L, 0f, EasingCurve.EaseOut), Keyframe(350L, 1f))
        )

        val dtMs = 1000.0 / 60.0 // 60 FPS exact fractional ms
        var prevState = headline.evaluateWorld(0.0)
        var maxStepY = 0f
        var maxStepScale = 0f

        for (frame in 1..24) {
            val t = frame * dtMs
            val cur = headline.evaluateWorld(t)

            // EaseOut must move monotonically without reversals or spikes
            assertTrue("Y must decrease monotonically at frame $frame", cur.y <= prevState.y + 1e-4f)
            assertTrue("ScaleX must increase monotonically at frame $frame", cur.scaleX >= prevState.scaleX - 1e-4f)
            assertTrue("Opacity must increase monotonically at frame $frame", cur.opacity >= prevState.opacity - 1e-4f)
            assertTrue("RotationX must decrease monotonically at frame $frame", cur.rotationXDeg <= prevState.rotationXDeg + 1e-4f)

            maxStepY = maxOf(maxStepY, abs(cur.y - prevState.y))
            maxStepScale = maxOf(maxStepScale, abs(cur.scaleX - prevState.scaleX))
            prevState = cur
        }

        // At 60 FPS (24 frames = 400ms), final frame settles cleanly at rest
        val settled = headline.evaluateWorld(400.0)
        assertEquals(0f, settled.y, 0.01f)
        assertEquals(1f, settled.scaleX, 0.001f)
        assertEquals(0f, settled.rotationXDeg, 0.01f)
        assertEquals(936f, settled.width, 0.01f)
        assertEquals(1f, settled.opacity, 0.001f)
        // Smooth motion without giant frame jumps
        assertTrue("Max frame Y delta should be smooth, got $maxStepY", maxStepY < 4.0f)
        assertTrue("Max frame scale delta should be smooth, got $maxStepScale", maxStepScale < 0.03f)
    }

    @Test
    fun parentChild3DHierarchy_inheritsPositionScaleRotationAndOpacity() {
        val parent = Motion3DLayer(
            id = "parent_group",
            x = KeyframeTrack.constant(100f),
            y = KeyframeTrack.constant(-40f),
            rotationZDeg = KeyframeTrack.constant(10f),
            scaleX = KeyframeTrack.constant(1.5f),
            scaleY = KeyframeTrack.constant(1.5f),
            opacity = KeyframeTrack.constant(0.8f)
        )
        val child = Motion3DLayer(
            id = "child_label",
            parent = parent,
            x = KeyframeTrack.constant(20f),
            y = KeyframeTrack.constant(10f),
            rotationYDeg = KeyframeTrack.constant(15f),
            scaleX = KeyframeTrack.constant(0.5f),
            opacity = KeyframeTrack.constant(0.5f)
        )

        val world = child.evaluateWorld(0.0)
        assertEquals(130f, world.x, 0.01f)
        assertEquals(-25f, world.y, 0.01f)
        assertEquals(10f, world.rotationZDeg, 0.01f)
        assertEquals(15f, world.rotationYDeg, 0.01f)
        assertEquals(0.75f, world.scaleX, 0.01f)
        assertEquals(0.40f, world.opacity, 0.01f)
    }

    @Test
    fun perspective3DProjectionAndLighting_reactToZAndTilt() {
        val near = Motion3DMath.projectPoint(100f, 0f, 0f, 540f, 960f, Transform3DState(z = -300f))
        val far = Motion3DMath.projectPoint(100f, 0f, 0f, 540f, 960f, Transform3DState(z = 400f))
        assertTrue("Closer Z should yield larger perspective scale", near.perspectiveScale > far.perspectiveScale)

        val lit = Motion3DMath.surfaceLightingGain(rotationXDeg = 20f, rotationYDeg = -20f)
        val shadowed = Motion3DMath.surfaceLightingGain(rotationXDeg = -35f, rotationYDeg = 40f)
        assertTrue("Tilting toward studio light should yield higher gain ($lit vs $shadowed)", lit > shadowed)
    }
}
