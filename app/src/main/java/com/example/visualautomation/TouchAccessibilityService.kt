package com.example.visualautomation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/** Gesture-only: never reads accessibility nodes, event contents, or window trees. */
class TouchAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: TouchAccessibilityService? = null
        @Volatile var executionEnabled = false
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        executionEnabled = false
    }
    private fun dispatch(path: Path, duration: Long, callback: (Boolean) -> Unit) {
        if (!executionEnabled) { callback(false); return }
        try {
            val gesture = GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(path, 0, duration)
            ).build()
            val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) { callback(true) }
                override fun onCancelled(gestureDescription: GestureDescription?) { callback(false) }
            }, null)
            if (!accepted) callback(false)
        } catch (e: RuntimeException) { callback(false) }
    }
    fun tap(x: Float, y: Float, callback: (Boolean) -> Unit) =
        dispatch(Path().apply { moveTo(x, y) }, 80L, callback)
    internal fun longPress(x: Float, y: Float, callback: (Boolean) -> Unit) =
        dispatch(Path().apply { moveTo(x, y) }, 700L, callback)
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, callback: (Boolean) -> Unit) =
        dispatch(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 380L, callback)
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }
    override fun onInterrupt() { executionEnabled = false }
    override fun onDestroy() {
        executionEnabled = false
        if (instance === this) instance = null
        super.onDestroy()
    }
}
