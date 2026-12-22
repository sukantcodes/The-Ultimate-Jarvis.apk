package com.jarvis.assistant.video.motion

import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix

/**
 * Applies Alight Motion–style 3D transforms ([Transform3DState] + optional [Camera3DRig])
 * to an Android [Canvas] using perspective [Camera] and [Matrix] around an explicit pivot.
 */
class Canvas3DTransform {
    private val camera = Camera()
    private val matrix = Matrix()
    private val cameraMatrix = Matrix()

    /**
     * Wraps [drawBlock] inside a balanced `canvas.save() / restoreToCount()` with full 3D
     * translation, 3-axis Euler rotation, perspective depth, and 2D/3D scale applied around `(anchorX, anchorY)`.
     */
    inline fun withTransform(
        canvas: Canvas,
        anchorX: Float,
        anchorY: Float,
        state: Transform3DState,
        cameraRigState: Transform3DState? = null,
        drawBlock: () -> Unit
    ) {
        if (state.opacity <= 0.001f) return
        val saved = canvas.save()
        try {
            if (cameraRigState != null) {
                applyStateToCanvas(
                    canvas = canvas,
                    pivotX = canvas.width * 0.5f,
                    pivotY = canvas.height * 0.5f,
                    state = cameraRigState
                )
            }
            applyStateToCanvas(
                canvas = canvas,
                pivotX = anchorX + state.pivotOffsetX,
                pivotY = anchorY + state.pivotOffsetY,
                state = state
            )
            drawBlock()
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    fun applyStateToCanvas(
        canvas: Canvas,
        pivotX: Float,
        pivotY: Float,
        state: Transform3DState
    ) {
        buildMatrix(pivotX, pivotY, state, matrix)
        canvas.concat(matrix)
    }

    fun buildMatrix(
        pivotX: Float,
        pivotY: Float,
        state: Transform3DState,
        outMatrix: Matrix = Matrix()
    ): Matrix {
        camera.save()
        try {
            // Android Camera uses inches (1 inch = 72 px); negative Z places camera in front of canvas.
            val distInches = -(state.cameraDistancePx.coerceAtLeast(300f) / 72f)
            camera.setLocation(0f, 0f, distInches)
            if (state.z != 0f) {
                camera.translate(0f, 0f, state.z)
            }
            if (state.rotationXDeg != 0f) camera.rotateX(state.rotationXDeg)
            if (state.rotationYDeg != 0f) camera.rotateY(state.rotationYDeg)
            if (state.rotationZDeg != 0f) camera.rotateZ(-state.rotationZDeg)
            camera.getMatrix(cameraMatrix)
        } finally {
            camera.restore()
        }

        outMatrix.set(cameraMatrix)
        // Applied order on point v: T(-pivot) -> S(scale) -> Camera3D -> T(+pivot + offset)
        outMatrix.preScale(state.scaleX, state.scaleY)
        outMatrix.preTranslate(-pivotX, -pivotY)
        outMatrix.postTranslate(pivotX + state.x, pivotY + state.y)
        return outMatrix
    }
}
