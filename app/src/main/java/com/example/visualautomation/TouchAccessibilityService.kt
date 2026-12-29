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
    private var navigationTarget: String? = null
    private var lastWindowPackage: String? = null
    private var previousWindowPackage: String? = null
    private var lastTargetEventAt: Long? = null

    /** Package metadata only; never read nodes, window contents, or event text. */
    internal fun foregroundDiagnostic(desktop: Boolean): String {
        val expected = if (desktop) homePackage else navigationTarget
        val target = lastTargetEventAt?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) / 1000L }
        return "预期包：${expected ?: "尚未确定"}；最近窗口事件包：${lastWindowPackage ?: "未知"}；" +
            "前一个窗口事件包：${previousWindowPackage ?: "未知"}；" +
            "最近目标事件：${target?.let { "${it}秒前" } ?: "尚未收到"}"
    }
    @Volatile internal var navigationForeground = false
        private set
    @Volatile internal var navigationEpoch = 0L
        private set

    internal fun armNavigationTarget(pkg: String): Boolean {
        if (scope != CrossScope.OWN || pkg == packageName || pkg == homePackage ||
            pkg == CrossTargets.A || pkg == CrossTargets.B || pkg.isBlank()) return false
        navigationTarget = pkg
        lastTargetEventAt = null
        navigationForeground = false
        navigationEpoch = SystemClock.elapsedRealtime()
        return true
    }

    internal fun switchNavigationTargetAtHome(pkg: String, epoch: Long): Boolean {
        if (scope != CrossScope.HOME || scopeChangedAt != epoch || pkg != "com.tencent.mm") return false
        navigationTarget = pkg
        lastTargetEventAt = null
        navigationForeground = false
        navigationEpoch = SystemClock.elapsedRealtime()
        return true
    }

    internal fun clearNavigationTarget() {
        navigationTarget = null
        lastTargetEventAt = null
        navigationForeground = false
        navigationEpoch = SystemClock.elapsedRealtime()
    }

    internal fun hasNavigationTarget() = navigationTarget != null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        executionEnabled = false
        scope = CrossScope.UNKNOWN
        lastWindowPackage = null; previousWindowPackage = null
        scopeChangedAt = SystemClock.elapsedRealtime()
        clearNavigationTarget()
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
        if (lastWindowPackage != pkg) {
            previousWindowPackage = lastWindowPackage
            lastWindowPackage = pkg
        }
        val isTarget = navigationTarget != null && pkg == navigationTarget
        if (isTarget) lastTargetEventAt = SystemClock.elapsedRealtime()
        if (isTarget != navigationForeground) {
            navigationForeground = isTarget
            navigationEpoch = SystemClock.elapsedRealtime()
        }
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

    internal fun projectGesture(x: Float, y: Float, epoch: Long, hold: Boolean, callback: (Boolean) -> Unit) {
        if (!navigationForeground || navigationEpoch != epoch) { callback(false); return }
        if (hold) longPress(x, y, callback) else tap(x, y, callback)
    }

    internal fun projectSwipe(x1: Float, y1: Float, x2: Float, y2: Float, epoch: Long, callback: (Boolean) -> Unit) {
        if (!navigationForeground || navigationEpoch != epoch) { callback(false); return }
        swipe(x1, y1, x2, y2, callback)
    }

    internal fun projectReturnHome(epoch: Long): Boolean {
        if (!executionEnabled || !navigationForeground || navigationEpoch != epoch) return false
        return try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: RuntimeException) { false }
    }

    internal fun testReturnHome(): Boolean {
        if (!executionEnabled || scope != CrossScope.ALPHA ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.A)) return false
        return try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: RuntimeException) { false }
    }
    override fun onInterrupt() { executionEnabled = false; scope = CrossScope.UNKNOWN; lastWindowPackage = null; scopeChangedAt = SystemClock.elapsedRealtime(); clearNavigationTarget() }
    override fun onDestroy() {
        executionEnabled = false
        scope = CrossScope.UNKNOWN
        clearNavigationTarget()
        if (instance === this) instance = null
        super.onDestroy()
    }
}

