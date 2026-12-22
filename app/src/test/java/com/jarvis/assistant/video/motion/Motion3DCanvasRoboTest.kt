package com.jarvis.assistant.video.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.jarvis.assistant.video.engine.VideoSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Motion3DCanvasRoboTest {

    @Test
    fun canvas3DTransform_renders60FpsAnimatedHeadlineCleanly() {
        val bmp = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val transform = Canvas3DTransform()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 84f
            textAlign = Paint.Align.CENTER
        }
        val layer = Motion3DPresets.componentEnter3D(
            startMs = 0L,
            durationMs = 400L,
            risePx = 30f,
            pitchStartDeg = 22f,
            easing = EasingCurve.Spring.Punchy3D
        )
        val rig = Camera3DRig(
            zoom = KeyframeTrack.floatTrack(1f, Keyframe(0L, 0.96f, EasingCurve.EaseInOut), Keyframe(500L, 1.04f))
        )

        try {
            val dtMs = 1000.0 / 60.0
            for (f in 0..30) {
                val t = f * dtMs
                canvas.drawColor(Color.BLACK)
                val state = layer.evaluateWorld(t)
                val camState = rig.evaluate(t)
                paint.color = state.effectiveFillColor()
                transform.withTransform(
                    canvas = canvas,
                    anchorX = VideoSpec.WIDTH * 0.5f,
                    anchorY = VideoSpec.HEIGHT * 0.5f,
                    state = state,
                    cameraRigState = camState
                ) {
                    canvas.drawText("3D MOTION", VideoSpec.WIDTH * 0.5f, VideoSpec.HEIGHT * 0.5f, paint)
                }
            }

            // Matrix at identity state maps anchor point without translation drift
            val m = transform.buildMatrix(540f, 960f, Transform3DState())
            val pts = floatArrayOf(540f, 960f)
            m.mapPoints(pts)
            assertEquals(540f, pts[0], 0.1f)
            assertEquals(960f, pts[1], 0.1f)
            assertFalse(bmp.isRecycled)
        } finally {
            bmp.recycle()
        }
    }
}
