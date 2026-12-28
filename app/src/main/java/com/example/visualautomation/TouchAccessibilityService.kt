
package com.example.visualautomation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

class TouchAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TouchAccessibilityService? = null

        @Volatile
        var executionEnabled = true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    /**
     * 模拟手指点击
     */
    fun tap(
        x: Float,
        y: Float,
        durationMs: Long = 70L,
        callback: ((Boolean) -> Unit)? = null
    ) {
        if (!executionEnabled) {
            callback?.invoke(false)
            return
        }

        val path = Path().apply {
            moveTo(x, y)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    durationMs.coerceAtLeast(1L)
                )
            )
            .build()

        dispatchGesture(
            gesture,
            object : GestureResultCallback() {

                override fun onCompleted(
                    gestureDescription: GestureDescription?
                ) {
                    callback?.invoke(true)
                }

                override fun onCancelled(
                    gestureDescription: GestureDescription?
                ) {
                    callback?.invoke(false)
                }
            },
            null
        )
    }

    /**
     * 模拟手指滑动
     */
    fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 350L
    ) {
        if (!executionEnabled) return

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    durationMs.coerceAtLeast(1L)
                )
            )
            .build()

        dispatchGesture(
            gesture,
            null,
            null
        )
    }

    /**
     * 全局暂停或恢复手势
     */
    fun setExecutionEnabled(enabled: Boolean) {
        executionEnabled = enabled
    }

    override fun onAccessibilityEvent(
        event: AccessibilityEvent?
    ) {
        // 不读取目标 APP 的控件树或节点内容。
    }

    override fun onInterrupt() {
        executionEnabled = false
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
