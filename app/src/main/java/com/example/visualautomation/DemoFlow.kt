package com.example.visualautomation

/** An offline fixture flow. No real app, advertising, network, account or rewards. */
internal enum class DemoGesture { TAP, LONG_PRESS, SWIPE, WAIT, END }

internal enum class DemoPage(val marker: String, val action: String = "", val gesture: DemoGesture = DemoGesture.TAP) {
    DESK("模拟桌面入口", "打开演练应用"),
    LIST("模拟项目列表", "进入当前演练"),
    NOTICE("演练事项提示", "阅读完毕"),
    DETAIL("测试卡片详情", "长按测试卡片", DemoGesture.LONG_PRESS),
    SAVE("保存测试卡片", "确认保存"),
    SAVED("测试卡片已保存", "向上滑动", DemoGesture.SWIPE),
    DESK_SCAN("模拟桌面扫码", "打开扫码演练"),
    SCAN("模拟扫码页面", "打开测试相册"),
    GALLERY("模拟图像相册", "选择演练卡片"),
    A_START("成语练习入口", "开始练习"),
    A_MENU("成语练习菜单", "打开登记"),
    B_START("问答练习入口", "选择示例选项"),
    B_MENU("问答练习菜单", "打开登记"),
    LOGIN("测试登记窗口", "长按示例编号", DemoGesture.LONG_PRESS),
    PASTE("测试编辑菜单", "粘贴示例编号"),
    FILLED("示例编号已填", "保存登记"),
    A_CHECK("成语登记完成", "启动演练"),
    B_CHECK("问答登记完成", "开始可用性检测"),
    QUALIFY_WAIT("可用性检测中", "", DemoGesture.WAIT),
    QUALIFY_READY("可用性检测完成", "启动演练"),
    TIMER_CONFIRM("本地计时确认", "确认演练"),
    TIMER_WAIT("本地计时进行中", "", DemoGesture.WAIT),
    TIMER_END("本地计时结束", "结束本次演练"),
    B_SECOND("问答补充演练", "开始补充计时"),
    FINISH("单项演练完成", "向上滑动", DemoGesture.SWIPE),
    DESK_RESULT("模拟桌面记录", "打开演练记录"),
    REVIEW("测试记录核对", "保存测试记录"),
    DONE("全部演练完成", "", DemoGesture.END)
}

internal object DemoFlow {
    const val WATERMARK = "纯本地演练"
    fun normalize(text: String): String = text.filter { it.isLetterOrDigit() }.lowercase()

    /** Exact normalized OCR lines, not a guess based on a partial substring. */
    fun identify(lines: List<String>): DemoPage? {
        val values = lines.map(::normalize).toSet()
        if (normalize(WATERMARK) !in values) return null
        return DemoPage.entries.filter { normalize(it.marker) in values }.singleOrNull()
    }

    fun next(page: DemoPage): Set<DemoPage> = when (page) {
        DemoPage.DESK -> setOf(DemoPage.LIST)
        DemoPage.LIST -> setOf(DemoPage.NOTICE)
        DemoPage.NOTICE -> setOf(DemoPage.DETAIL)
        DemoPage.DETAIL -> setOf(DemoPage.SAVE)
        DemoPage.SAVE -> setOf(DemoPage.SAVED)
        DemoPage.SAVED -> setOf(DemoPage.DESK_SCAN)
        DemoPage.DESK_SCAN -> setOf(DemoPage.SCAN)
        DemoPage.SCAN -> setOf(DemoPage.GALLERY)
        DemoPage.GALLERY -> setOf(DemoPage.A_START, DemoPage.B_START)
        DemoPage.A_START -> setOf(DemoPage.A_MENU)
        DemoPage.B_START -> setOf(DemoPage.B_MENU)
        DemoPage.A_MENU, DemoPage.B_MENU -> setOf(DemoPage.LOGIN)
        DemoPage.LOGIN -> setOf(DemoPage.PASTE)
        DemoPage.PASTE -> setOf(DemoPage.FILLED)
        DemoPage.FILLED -> setOf(DemoPage.A_CHECK, DemoPage.B_CHECK)
        DemoPage.A_CHECK, DemoPage.QUALIFY_READY, DemoPage.B_SECOND -> setOf(DemoPage.TIMER_CONFIRM)
        DemoPage.B_CHECK -> setOf(DemoPage.QUALIFY_WAIT)
        DemoPage.QUALIFY_WAIT -> setOf(DemoPage.QUALIFY_READY)
        DemoPage.TIMER_CONFIRM -> setOf(DemoPage.TIMER_WAIT)
        DemoPage.TIMER_WAIT -> setOf(DemoPage.TIMER_END)
        DemoPage.TIMER_END -> setOf(DemoPage.B_SECOND, DemoPage.FINISH)
        DemoPage.FINISH -> setOf(DemoPage.DESK_RESULT)
        DemoPage.DESK_RESULT -> setOf(DemoPage.REVIEW)
        DemoPage.REVIEW -> setOf(DemoPage.LIST, DemoPage.DONE)
        DemoPage.DONE -> emptySet()
    }
}
