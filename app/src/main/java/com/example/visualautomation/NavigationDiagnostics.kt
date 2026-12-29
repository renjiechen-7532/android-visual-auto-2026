package com.example.visualautomation

/** No gesture is ever dispatched by a transient-screen classification. */
internal enum class TransientScreen(val label: String) {
    STARTUP_AD("普通开屏广告"), LOADING("加载或识别中")
}
internal object NavigationTransientRules {
    fun identify(lines: List<String>): TransientScreen? {
        if (ProjectNavigationRules.blockingKeyword(lines) != null) return null
        val labels = lines.map(DesktopNameRules::normalized)
        val joined = labels.joinToString("")
        // Not a generic match on the word “广告”: banner advertisements can coexist with ordinary pages.
        if ((joined.contains("广告") && labels.any { it == "跳过" || (it.contains("跳过") && it.length <= 16) }) ||
            labels.any { it == "开屏广告" }) return TransientScreen.STARTUP_AD
        if (labels.any { it in listOf("加载中", "正在加载", "请稍候", "正在识别", "正在打开", "加载中…", "加载中...") })
            return TransientScreen.LOADING
        return null
    }
}
/** Render-settling window is not a failed recognition attempt. Ready targets can proceed immediately. */
internal object NavigationTiming {
    const val NORMAL_OCR_MS = 1800L
    const val NORMAL_SAMPLE_MS = 1200L
    const val AFTER_ACTION_MS = 2500L
    const val SAVE_OBSERVE_MS = 500L
    const val SAVE_SAMPLE_MS = 350L
    const val FOREGROUND_RECOVERY_MS = 12000L
    fun graceMs(stage: String): Long = when (stage) {
        "LIST", "OPENING", "SCANNER", "MINI_HOME", "MINI_LEVELS", "MINI_PROFILE" -> 10000L
        "DETAIL" -> 8000L
        "SAVE_DIALOG", "SAVED" -> 3000L
        else -> 5000L
    }
    fun settling(stage: String, elapsedMs: Long): Boolean = elapsedMs < graceMs(stage)
}
/** A window event may be temporary, but only an independently confirmed target can re-arm the gate. */
internal enum class ForegroundDecision { READY, WAIT_WITHOUT_GESTURE, TIMED_OUT }
internal class ForegroundRecovery(private val waitMs: Long = NavigationTiming.FOREGROUND_RECOVERY_MS) {
    private var lostAt: Long? = null
    fun reset() { lostAt = null }
    fun evaluate(confirmed: Boolean, now: Long): ForegroundDecision {
        if (confirmed) { reset(); return ForegroundDecision.READY }
        val start = lostAt ?: now.also { lostAt = it }
        return if (now - start >= waitMs) ForegroundDecision.TIMED_OUT else ForegroundDecision.WAIT_WITHOUT_GESTURE
    }
}
internal data class FailureContext(
    val stage: String,
    val expected: String,
    val observed: String,
    val evidence: String,
    val attempts: String
)
internal class AlarmEpisode {
    private var open = false
    /** True only on the first alarm of a continuous incident. */
    fun register(): Boolean {
        if (open) return false
        open = true
        return true
    }
    fun recover() { open = false }
}
internal object DiagnosticReport {
    fun format(time: String, severe: Boolean, reason: String, context: FailureContext): String = buildString {
        appendLine("报警时间：$time")
        appendLine("状态：" + if (severe) "已停止自动操作，需人工确认" else "已暂停手势，正在复核")
        appendLine("失败步骤：${context.stage}")
        appendLine("预期目标：${context.expected}")
        appendLine("实际结果：${context.observed}")
        appendLine("失败原因：$reason")
        appendLine("复核情况：${context.attempts}")
        appendLine("处理建议：" + if (severe) "检查对应页面及下方识别证据；确认后返回主界面点「恢复待机」。普通异常保留服务，无需重新授权。只有系统实际关闭服务时才需重新授权。若需调整识别，请复制本报告。"
            else "程序仅重新识别，不会在目标未确认时点击；同一次异常不重复响铃。")
        appendLine()
        appendLine("识别证据（当时的文字或安全摘要）：")
        append(context.evidence.ifBlank { "没有可用的当前识别证据。" }.take(2500))
    }
}
