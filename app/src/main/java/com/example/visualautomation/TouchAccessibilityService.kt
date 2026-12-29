package com.example.visualautomation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityEvent
import android.os.SystemClock

/** Gesture-only: never reads controls or window trees. Package scope is used only as a safety interlock. */
class TouchAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: TouchAccessibilityService? = null
        @Volatile var executionEnabled = false
    }
    @Volatile internal var scope = CrossScope.UNKNOWN
        private set
    @Volatile internal var scopeChangedAt = 0L
        private set
    private var homePackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        executionEnabled = false
        scope = CrossScope.UNKNOWN
        scopeChangedAt = SystemClock.elapsedRealtime()
        homePackage = try {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        } catch (_: Exception) { null }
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
    // Only package identity, not event text, source, nodes, or window content.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val nextScope = when (pkg) {
            packageName -> CrossScope.OWN
            CrossTargets.A -> CrossScope.ALPHA
            CrossTargets.B -> CrossScope.BETA
            homePackage -> CrossScope.HOME
            else -> CrossScope.OTHER
        }
        if (nextScope != scope) {
            scope = nextScope
            scopeChangedAt = SystemClock.elapsedRealtime()
        }
    }

    internal fun desktopLabelTap(x: Float, y: Float, epoch: Long, callback: (Boolean) -> Unit) {
        if (scope != CrossScope.HOME || scopeChangedAt != epoch) { callback(false); return }
        tap(x, y, callback)
    }

    internal fun testReturnHome(): Boolean {
        if (!executionEnabled || scope != CrossScope.ALPHA ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.A)) return false
        return try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: RuntimeException) { false }
    }
    override fun onInterrupt() { executionEnabled = false; scope = CrossScope.UNKNOWN; scopeChangedAt = SystemClock.elapsedRealtime() }
    override fun onDestroy() {
        executionEnabled = false
        scope = CrossScope.UNKNOWN
        if (instance === this) instance = null
        super.onDestroy()
    }
}
