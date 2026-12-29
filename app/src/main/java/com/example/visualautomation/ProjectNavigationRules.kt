package com.example.visualautomation

/** Navigation only, matching the current action and necessary context, not whole-screen content. */
internal enum class ProjectPage { LIST, NOTICE, DETAIL, SAVE_DIALOG, SAVED, BLOCKED, UNKNOWN }

internal object ProjectNavigationRules {
    fun identify(lines: List<String>): ProjectPage {
        val normalized = lines.map(DesktopNameRules::normalized)
        val joined = normalized.joinToString("")
        fun exact(t: String) = DesktopNameRules.normalized(t) in normalized
        fun contains(t: String) = joined.contains(DesktopNameRules.normalized(t))
        // Never act on explicit reward, account-security, payment or failed-save prompts.
        if (listOf("确认观看广告", "确认观看激励视频", "观看激励视频完成",
                "秒后可获得奖励", "需游玩", "验证码", "安全验证", "身份验证",
                "账号异常", "支付密码", "确认支付", "保存失败").any { contains(it) }) return ProjectPage.BLOCKED
        if (contains("保存成功")) return ProjectPage.SAVED
        if (contains("是否保存图片") && exact("确认")) return ProjectPage.SAVE_DIALOG
        if (exact("我已知晓") && contains("免责声明") && contains("第三方") &&
            contains("隐私") && contains("财产安全")) return ProjectPage.NOTICE
        if (exact("二维码") && lines.any(::isCodeHint)) return ProjectPage.DETAIL
        if (contains("推荐项目") && exact("进行中")) return ProjectPage.LIST
        return ProjectPage.UNKNOWN
    }

    fun isCodeHint(line: String): Boolean {
        val text = DesktopNameRules.normalized(line)
        return text.contains("二维码") && text.contains("保存") &&
            (text.contains("点击") || text.contains("长按") || text.contains("截图"))
    }

    fun exactIndex(title: String, lines: List<String>): Int? =
        DesktopNameRules.uniqueIndex(title, lines)
}
