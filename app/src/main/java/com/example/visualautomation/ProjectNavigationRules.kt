package com.example.visualautomation

/** Layout-independent evidence, with modal priority over the dimmed underlying page. */
internal enum class ProjectPage(val label: String) {
    LIST("推荐项目列表"), NOTICE("已识别免责声明"), NOTICE_INCOMPLETE("疑似免责声明弹窗（尚未通过校验）"),
    DETAIL("二维码详情"), SAVE_DIALOG("保存图片确认"), SAVED("保存成功"),
    BLOCKED("需人工处理的提示"), UNKNOWN("无法确认页面")
}
internal data class NoticeEvidence(
    val title: Boolean, val button: Boolean, val disclaimer: Boolean,
    val thirdParty: Boolean, val safety: Boolean, val distinctivePhrase: Boolean,
    val buttonReadings: List<String> = emptyList()
) {
    private val contextCount get() = listOf(disclaimer, thirdParty, safety).count { it }
    val possible get() = title || button || distinctivePhrase || contextCount >= 2
    val recognized get() = button && ((title && (distinctivePhrase || disclaimer || thirdParty)) || contextCount == 3)
    fun summary(): String {
        fun flag(v: Boolean) = if (v) "已识别" else "未识别"
        val readings = if (buttonReadings.isEmpty()) "" else "（OCR：${buttonReadings.joinToString("、")}）"
        return "温馨提示：${flag(title)}；我已知晓：${flag(button)}$readings；" +
            "免责声明：${flag(disclaimer)}；第三方服务：${flag(thirdParty)}；隐私/财产安全：${flag(safety)}；" +
            "特征句：${flag(distinctivePhrase)}"
    }
}
internal object ProjectNavigationRules {
    // Keep line text and word elements separate so duplicate OCR words cannot break cross-line phrases.
    private fun joined(lines: List<String>) = lines.joinToString("") { DesktopNameRules.normalized(it) }
    fun blockingKeyword(lines: List<String>): String? {
        val text = joined(lines)
        return listOf("确认观看广告", "确认观看激励视频", "观看激励视频完成",
            "秒后可获得奖励", "秒获得奖励", "需游玩", "验证码", "安全验证", "身份验证",
            "账号异常", "支付密码", "确认支付", "保存失败").firstOrNull { text.contains(it) }
    }
    fun notice(lines: List<String>, elements: List<String> = emptyList()): NoticeEvidence {
        val text = joined(lines)
        val labels = (lines + elements).map(DesktopNameRules::normalized)
        fun has(s: String) = text.contains(s)
        val exactButtons = labels.filter { actionLabelMatches("我已知晓", it) }.distinct()
        return NoticeEvidence(
            title = "温馨提示" in labels,
            button = exactButtons.isNotEmpty(),
            disclaimer = has("免责声明"),
            thirdParty = has("第三方") && (has("广告服务") || has("第三方服务")),
            safety = has("隐私") || has("财产安全"),
            distinctivePhrase = has("第三方提供的广告服务") || has("浏览视频前请仔细阅读以下免责") ||
                has("注意保护您的隐私与财产安全"),
            buttonReadings = exactButtons
        )
    }
    fun noticeBodyLine(s: String): Boolean {
        val t = DesktopNameRules.normalized(s)
        return listOf("免责声明", "第三方", "广告服务", "隐私", "财产安全", "请仔细阅读").any { t.contains(it) }
    }
    /** Narrow, action-specific OCR aliases; no substring matching or global character replacement. */
    data class Badge(val x: Int, val top: Int, val bottom: Int)
    fun lastBadge(headerBottom: Int, boxes: List<Badge>): Int? {
        val valid = boxes.indices.filter { boxes[it].top > headerBottom && boxes[it].bottom > boxes[it].top }
        val lowest = valid.maxByOrNull { boxes[it].top } ?: return null
        val rowY = (boxes[lowest].top + boxes[lowest].bottom) / 2
        return valid.filter { boxes[it].bottom > rowY }.maxByOrNull { boxes[it].x }
    }

    fun actionLabelMatches(expected: String, observed: String): Boolean {
        val key = DesktopNameRules.normalized(expected)
        val value = DesktopNameRules.normalized(observed)
        if (key == "进行中") return value.trim { it in "()（）[]【】〔〕「」﹙﹚" } in setOf(key, "进行亞")
        // Confirmed by device report: ML Kit confused 已 with 己 in this one label.
        // The caller still requires the known disclaimer context, unique box and geometry.
        if (key == "我已知晓") return value == key || value == "我己知晓"
        return value == key
    }
    fun identify(lines: List<String>, elements: List<String> = emptyList()): ProjectPage {
        val normalized = (lines + elements).map(DesktopNameRules::normalized)
        val text = joined(lines)
        fun exact(t: String) = DesktopNameRules.normalized(t) in normalized
        fun contains(t: String) = text.contains(DesktopNameRules.normalized(t))
        if (blockingKeyword(lines) != null) return ProjectPage.BLOCKED
        // Modal evidence must be considered before list text that remains visible behind it.
        val notice = notice(lines, elements)
        if (notice.recognized) return ProjectPage.NOTICE
        if (notice.possible) return ProjectPage.NOTICE_INCOMPLETE
        if (contains("保存成功")) return ProjectPage.SAVED
        if (contains("是否保存图片") && exact("确认")) return ProjectPage.SAVE_DIALOG
        if (exact("二维码") && lines.any(::isCodeHint)) return ProjectPage.DETAIL
        if (contains("推荐项目") && normalized.any { actionLabelMatches("进行中", it) }) return ProjectPage.LIST
        return ProjectPage.UNKNOWN
    }

    fun isCodeHint(line: String): Boolean {
        val text = DesktopNameRules.normalized(line)
        return text.contains("二维码") && text.contains("保存") &&
            (text.contains("点击") || text.contains("长按") || text.contains("截图"))
    }

    fun exactIndex(title: String, lines: List<String>): Int? =
        lines.indices.filter { actionLabelMatches(title, lines[it]) }.singleOrNull()
}
