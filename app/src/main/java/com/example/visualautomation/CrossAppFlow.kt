package com.example.visualautomation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** Fixed, same-signature test targets only. No arbitrary app or external workflow is accepted. */
internal object CrossTargets {
    const val A = "com.example.visualautomation.fixture.alpha"
    const val B = "com.example.visualautomation.fixture.beta"
    const val ACTIVITY = "com.example.visualautomation.fixture.FixtureActivity"
    fun installedAndTrusted(context: Context, target: String): Boolean =
        target in setOf(A, B) && try {
            context.packageManager.checkSignatures(context.packageName, target) == PackageManager.SIGNATURE_MATCH
        } catch (_: RuntimeException) { false }

    fun launchAlpha(): Intent = Intent().setClassName(A, ACTIVITY)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("review", false)
}

internal enum class CrossScope { OWN, ALPHA, BETA, HOME, OTHER, UNKNOWN }
internal enum class CrossAction { TAP, LONG_PRESS, SWIPE_UP, WAIT, HOME }

internal enum class CrossPage(val marker: String, val target: String, val scope: CrossScope, val action: CrossAction) {
    A_START("测试甲起点", "打开第二测试应用", CrossScope.ALPHA, CrossAction.TAP),
    B_REGISTER("测试乙登记", "长按示例文本", CrossScope.BETA, CrossAction.LONG_PRESS),
    B_GESTURE("测试乙操作", "向上滑动", CrossScope.BETA, CrossAction.SWIPE_UP),
    B_WAIT("测试乙计时中", "", CrossScope.BETA, CrossAction.WAIT),
    B_END("测试乙结束", "返回第一测试应用", CrossScope.BETA, CrossAction.TAP),
    A_REVIEW("测试甲核对", "保存本地记录", CrossScope.ALPHA, CrossAction.TAP),
    A_DONE("测试甲完成", "返回系统桌面", CrossScope.ALPHA, CrossAction.HOME)
}

internal object CrossFlow {
    const val WATERMARK = "独立跨屏测试"
    fun normalize(s: String): String = s.filter { it.isLetterOrDigit() }.lowercase()
    fun identify(lines: List<String>): CrossPage? {
        val set = lines.map(::normalize).toSet()
        if (normalize(WATERMARK) !in set) return null
        return CrossPage.entries.filter { normalize(it.marker) in set }.singleOrNull()
    }
    fun next(p: CrossPage): CrossPage? = when (p) {
        CrossPage.A_START -> CrossPage.B_REGISTER
        CrossPage.B_REGISTER -> CrossPage.B_GESTURE
        CrossPage.B_GESTURE -> CrossPage.B_WAIT
        CrossPage.B_WAIT -> CrossPage.B_END
        CrossPage.B_END -> CrossPage.A_REVIEW
        CrossPage.A_REVIEW -> CrossPage.A_DONE
        CrossPage.A_DONE -> null
    }
    fun packageFor(scope: CrossScope): String? = when (scope) {
        CrossScope.ALPHA -> CrossTargets.A
        CrossScope.BETA -> CrossTargets.B
        else -> null
    }
}
