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
    private var windowProofRequired = false
    private var windowProof: WindowProof? = null
    private var windowCheckReason = "仅窗口事件校验（可选窗口服务未连接）"

    internal var standaloneDesktopActive = false
        private set
    private var standaloneDesktopProofRequired = false
    private var standaloneDesktopProof: WindowProof? = null
    private var standaloneDesktopConfirmed = false
    internal var standaloneDesktopEpoch = 0L
        private set
    private var standaloneDesktopReason = "未启动独立桌面任务"
    private var standaloneHomePackage: String? = null

    @Suppress("DEPRECATION")
    internal fun beginStandaloneDesktop() {
        standaloneDesktopActive = true
        standaloneDesktopProofRequired = windowProofRequired || WindowIdentityService.instance != null
        standaloneDesktopProof = null
        standaloneDesktopConfirmed = false
        standaloneDesktopEpoch = SystemClock.elapsedRealtime()
        standaloneHomePackage = try {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        } catch (_: Exception) { null }
        standaloneDesktopReason = "等待确认系统默认桌面"
    }

    internal fun endStandaloneDesktop() {
        standaloneDesktopActive = false
        standaloneDesktopProof = null
        standaloneDesktopConfirmed = false
    }

    internal fun refreshStandaloneDesktop(): Boolean {
        if (!standaloneDesktopActive) return false
        val expected = standaloneHomePackage
        val checker = WindowIdentityService.instance
        if (checker != null) standaloneDesktopProofRequired = true
        val check = if (expected == null) WindowCheck(null, "无法解析默认桌面包名")
            else if (standaloneDesktopProofRequired)
                checker?.inspect(expected) ?: WindowCheck(null, "可选窗口校验已断开")
            else WindowCheck(null, if (lastWindowPackage == expected) "窗口事件确认系统桌面"
                else "最后窗口事件不是默认桌面；可选窗口校验未连接")
        val ok = expected != null && if (standaloneDesktopProofRequired) check.proof != null
            else lastWindowPackage == expected
        if (standaloneDesktopProof != check.proof || standaloneDesktopConfirmed != ok)
            standaloneDesktopEpoch = SystemClock.elapsedRealtime()
        standaloneDesktopProof = check.proof
        standaloneDesktopConfirmed = ok
        standaloneDesktopReason = check.reason
        return ok
    }

    internal fun standaloneDesktopCurrent(epoch: Long): Boolean =
        refreshStandaloneDesktop() && standaloneDesktopEpoch == epoch

    internal fun standaloneDesktopArea(epoch: Long, x: Float, y: Float): Boolean {
        if (!standaloneDesktopCurrent(epoch)) return false
        if (!standaloneDesktopProofRequired) return true
        val px = kotlin.math.floor(x).toInt()
        val py = kotlin.math.floor(y).toInt()
        val ok = standaloneDesktopProof?.allows(WindowRect(px, py, px + 1, py + 1)) == true
        if (!ok) standaloneDesktopReason = "桌面目标落点被遮挡或不在桌面窗口内"
        return ok
    }

    internal fun standaloneDesktopDiagnostic(): String =
        "默认桌面包：${standaloneHomePackage ?: "未知"}；最近窗口事件：${lastWindowPackage ?: "未知"}；" +
        "前一窗口事件：${previousWindowPackage ?: "未知"}；当前范围：$scope；" +
        "可选窗口服务：${if (WindowIdentityService.instance != null) "已连接" else "未连接"}；校验：$standaloneDesktopReason"

    internal fun standaloneDesktopTap(x: Float, y: Float, epoch: Long, callback: (Boolean) -> Unit) {
        if (!standaloneDesktopArea(epoch, x, y)) { callback(false); return }
        tap(x, y, callback)
    }

    // Query current focus, not the last event and never use OCR as an identity proof.
    internal fun refreshNavigationForeground(): Boolean {
        val expected = navigationTarget ?: return false
        val checker = WindowIdentityService.instance
        if (checker != null) windowProofRequired = true
        if (!windowProofRequired) return navigationForeground
        val check = checker?.inspect(expected) ?: WindowCheck(null, "可选窗口校验服务已断开")
        val confirmed = check.proof != null
        if (windowProof != check.proof || confirmed != navigationForeground) {
            navigationEpoch = SystemClock.elapsedRealtime()
        }
        windowProof = check.proof
        navigationForeground = confirmed
        windowCheckReason = check.reason
        return confirmed
    }

    internal fun verifyProjectArea(epoch: Long, x1: Float, y1: Float, x2: Float = x1, y2: Float = y1): Boolean {
        if (!refreshNavigationForeground() || navigationEpoch != epoch) return false
        if (!windowProofRequired) return true
        val area = WindowRect(kotlin.math.floor(minOf(x1,x2)).toInt(), kotlin.math.floor(minOf(y1,y2)).toInt(),
            kotlin.math.floor(maxOf(x1,x2)).toInt()+1, kotlin.math.floor(maxOf(y1,y2)).toInt()+1)
        val ok = windowProof?.allows(area) == true
        if (!ok) windowCheckReason = "目标落点或滑动区域被遮挡，或不在已确认应用内"
        return ok
    }

    /** Package metadata only; never read nodes, window contents, or event text. */
    internal fun foregroundDiagnostic(desktop: Boolean): String {
        if (desktop) return standaloneDesktopDiagnostic()
        val expected = navigationTarget
        val target = lastTargetEventAt?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) / 1000L }
        return "预期包：${expected ?: "尚未确定"}；最近窗口事件包：${lastWindowPackage ?: "未知"}；" +
            "前一个窗口事件包：${previousWindowPackage ?: "未知"}；" +
            "最近目标事件：${target?.let { "${it}秒前" } ?: "尚未收到"}" +
            (if (desktop) "" else "；窗口校验：$windowCheckReason")
    }
    @Volatile internal var navigationForeground = false
        private set
    @Volatile internal var navigationEpoch = 0L
        private set

    internal fun armNavigationTarget(pkg: String): Boolean {
        if (scope != CrossScope.OWN || pkg == packageName || pkg == homePackage ||
            pkg == CrossTargets.A || pkg == CrossTargets.B || pkg.isBlank()) return false
        navigationTarget = pkg
        windowProof = null
        windowProofRequired = WindowIdentityService.instance != null
        windowCheckReason = if (windowProofRequired) "等待焦点窗口核验" else "仅窗口事件校验（可选窗口服务未连接）"
        lastTargetEventAt = null
        navigationForeground = false
        navigationEpoch = SystemClock.elapsedRealtime()
        return true
    }

    internal fun switchNavigationTargetAtHome(pkg: String, epoch: Long): Boolean {
        if (!standaloneDesktopCurrent(epoch) || pkg != "com.tencent.mm") return false
        navigationTarget = pkg
        windowProof = null
        windowProofRequired = windowProofRequired || WindowIdentityService.instance != null
        windowCheckReason = if (windowProofRequired) "等待焦点窗口核验" else "仅窗口事件校验（可选窗口服务未连接）"
        lastTargetEventAt = null
        navigationForeground = false
        navigationEpoch = SystemClock.elapsedRealtime()
        return true
    }

    internal fun clearNavigationTarget() {
        navigationTarget = null
        windowProofRequired = false
        windowProof = null
        windowCheckReason = "尚未启动项目"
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
        endStandaloneDesktop()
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
        if (standaloneDesktopActive) {
            // Establish the epoch during the launch, before a static desktop stops producing frames.
            if (WindowIdentityService.instance != null || pkg == standaloneHomePackage) {
                refreshStandaloneDesktop()
            } else {
                standaloneDesktopProof = null
                standaloneDesktopConfirmed = false
                standaloneDesktopEpoch = SystemClock.elapsedRealtime()
            }
        }
        val isTarget = navigationTarget != null && pkg == navigationTarget
        if (isTarget) lastTargetEventAt = SystemClock.elapsedRealtime()
        if (navigationTarget != null && (windowProofRequired || WindowIdentityService.instance != null)) {
            // Invalidate old OCR proof upon a window transition, then inspect fresh state.
            windowProofRequired = true
            if (navigationForeground && pkg != navigationTarget) {
                navigationForeground = false
                windowProof = null
                navigationEpoch = SystemClock.elapsedRealtime()
            }
        } else if (isTarget != navigationForeground) {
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
        if (!verifyProjectArea(epoch,x,y)) { callback(false); return }
        if (hold) longPress(x, y, callback) else tap(x, y, callback)
    }

    internal fun projectSwipe(x1: Float, y1: Float, x2: Float, y2: Float, epoch: Long, callback: (Boolean) -> Unit) {
        if (!verifyProjectArea(epoch,x1,y1,x2,y2)) { callback(false); return }
        swipe(x1, y1, x2, y2, callback)
    }

    internal fun projectReturnHome(epoch: Long): Boolean {
        if (!executionEnabled || !refreshNavigationForeground() || navigationEpoch != epoch) return false
        return try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: RuntimeException) { false }
    }

    internal fun testReturnHome(): Boolean {
        if (!executionEnabled || scope != CrossScope.ALPHA ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.A)) return false
        return try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (_: RuntimeException) { false }
    }
    override fun onInterrupt() { executionEnabled = false; scope = CrossScope.UNKNOWN; lastWindowPackage = null; scopeChangedAt = SystemClock.elapsedRealtime(); clearNavigationTarget(); endStandaloneDesktop() }
    override fun onDestroy() {
        executionEnabled = false
        scope = CrossScope.UNKNOWN
        clearNavigationTarget()
        endStandaloneDesktop()
        if (instance === this) instance = null
        super.onDestroy()
    }
}

