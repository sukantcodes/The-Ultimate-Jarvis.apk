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
        val proxy = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java)
        ) { _, method, args ->
            if (method.name == "dispatchTouchEvent") {
                val event = args?.firstOrNull() as? MotionEvent
                if (event != null && event.actionMasked == MotionEvent.ACTION_DOWN) {
                    try { window.decorView.requestUnbufferedDispatch(event) } catch (_: Throwable) { }
                }
            }
            try {
                method.invoke(original, *(args ?: emptyArray()))
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        } as Window.Callback
        window.callback = proxy
        installed[activity] = true
    }
}
