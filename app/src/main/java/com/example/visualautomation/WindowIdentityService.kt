package com.example.visualautomation

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/** Optional separate capability: focus and geometry only, never controls, text or gestures. */
class WindowIdentityService : AccessibilityService() {
    companion object {
        @Volatile internal var instance: WindowIdentityService? = null
    }
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* Never examine event contents. */ }
    override fun onInterrupt() { if (instance === this) instance = null }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    @Suppress("DEPRECATION")
    internal fun inspect(expected: String): WindowCheck {
        if (instance !== this) return WindowCheck(null, "可选窗口服务未连接")
        return try {
            val list = windows ?: emptyList()
            val metadata = try {
                list.map { win ->
                    val app = win.type == AccessibilityWindowInfo.TYPE_APPLICATION && !win.isInPictureInPictureMode
                    val focused = win.isFocused
                    val pkg = if (app && focused) {
                        val root = win.root
                        try { root?.packageName?.toString() } finally { root?.recycle() }
                    } else null
                    val regions = mutableListOf<WindowRect>()
                    val r = Rect()
                    if (Build.VERSION.SDK_INT >= 30) {
                        val region = Region()
                        win.getRegionInScreen(region)
                        val iter = RegionIterator(region)
                        while (iter.next(r)) regions.add(WindowRect(r.left, r.top, r.right, r.bottom))
                    } else {
                        win.getBoundsInScreen(r)
                        regions.add(WindowRect(r.left, r.top, r.right, r.bottom))
                    }
                    WindowMetadata(win.id, win.layer, app, focused, win.isActive, pkg, regions)
                }
            } finally { list.forEach { it.recycle() } }
            WindowIdentityRules.verify(expected, metadata)
        } catch (_: Exception) { WindowCheck(null, "窗口查询失败，拒绝手势") }
    }
}
