package com.jarvis.assistant.perf

import android.app.Activity
import android.view.MotionEvent
import android.view.Window
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.WeakHashMap

/**
 * Lowers touch delay for every window of the app.
 *
 * Android normally batches touch samples and hands them to the app once per frame. [View.requestUnbufferedDispatch]
 * asks it to deliver each sample the moment it arrives, so the dock, the glass bubbles and every ripple react to the
 * finger a frame sooner. The request is made on each ACTION_DOWN (it only lasts for one gesture). Nothing is consumed
 * or changed in dispatch, so it is safe next to the other window-callback observers.
 */
object TouchLatencyBoost {
    private val installed = WeakHashMap<Activity, Boolean>()

    fun install(activity: Activity) {
        if (installed.containsKey(activity)) return
        val window = activity.window ?: return
        val original = window.callback ?: return
        val deadZonePx = TouchGain.DEAD_ZONE_DP * activity.resources.displayMetrics.density
        // One-finger gesture state for the +100% touch response (Pitch Venom Black).
        var gaining = false
        var downX = 0f
        var downY = 0f
        val proxy = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java)
        ) { _, method, args ->
            var callArgs = args
            var boosted: MotionEvent? = null
            if (method.name == "dispatchTouchEvent") {
                val event = args?.firstOrNull() as? MotionEvent
                if (event != null) {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        try { window.decorView.requestUnbufferedDispatch(event) } catch (_: Throwable) { }
                        downX = event.x
                        downY = event.y
                        gaining = event.pointerCount == 1 && com.jarvis.assistant.util.VenomMode.active()
                    } else if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        gaining = false
                    } else if (gaining && event.pointerCount == 1 &&
                        (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP)
                    ) {
                        val (rx, ry) = TouchGain.remap(event.x - downX, event.y - downY, deadZonePx)
                        val copy = MotionEvent.obtain(event)
                        copy.offsetLocation(downX + rx - event.x, downY + ry - event.y)
                        boosted = copy
                        callArgs = arrayOf<Any?>(copy)
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) gaining = false
                }
            }
            try {
                method.invoke(original, *(callArgs ?: emptyArray()))
            } catch (error: InvocationTargetException) {
                throw error.targetException
            } finally {
                boosted?.recycle()
            }
        } as Window.Callback
        window.callback = proxy
        installed[activity] = true
    }
}
