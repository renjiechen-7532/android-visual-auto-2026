package com.example.visualautomation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

/** A single user-requested navigation pass; it ends when the scanner shortcut is opened. */
internal class ProjectNavigationRunner(
    private val service: CaptureService,
    private val ticket: Int,
    private val nameA: String,
    private val nameB: String
) {
    private enum class Stage { HOME_A, LIST, OPENING, DETAIL, SAVE_DIALOG, SAVED, HOME_B, B_LAUNCHED }
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var stage = Stage.HOME_A
    private var previous: ProjectPage? = null
    private var deadline = 0L
    private var changedAt = 0L
    private var failures = 0
    var running = false
        private set

    fun start() {
        running = true
        move(Stage.HOME_A)
        service.crossStatus(ticket, "等待桌面，识别软件 A")
        schedule(1200L)
    }

    private fun move(next: Stage, prior: ProjectPage? = null) {
        stage = next; previous = prior; failures = 0
        changedAt = SystemClock.elapsedRealtime()
        deadline = changedAt + 18000L
    }
    private fun alive() = running && service.isLocalDemoActive(ticket) && TouchAccessibilityService.instance != null
    private fun schedule(ms: Long = 850L) { if (running) handler.postDelayed({ inspect() }, ms) }

    private fun inspect() {
        if (!alive()) { stop("截图或手势服务不可用", true); return }
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        val now = SystemClock.elapsedRealtime()
        if (stage == Stage.B_LAUNCHED) {
            if (touch.scope != CrossScope.HOME && touch.scope != CrossScope.UNKNOWN) {
                stop("二维码保存后已发送软件 B 的桌面启动点击；请确认已进入扫一扫。")
            } else if (now >= deadline) stop("未确认软件 B 已离开桌面，请检查屏幕", true)
            else schedule()
            return
        }
        if (now >= deadline) { stop("页面没有在限定时间内转换，请人工检查", true); return }
        val desktop = stage == Stage.HOME_A || stage == Stage.HOME_B
        if (desktop && touch.scope != CrossScope.HOME) {
            if (now - changedAt > 3500L && !touch.navigationForeground && touch.scope != CrossScope.OWN)
                stop("未处于系统桌面，拒绝手势", true)
            else schedule()
            return
        }
        if (!desktop && !touch.navigationForeground) {
            if (now - changedAt > 3500L && touch.scope != CrossScope.HOME)
                stop("未进入已选软件 A 或已离开该应用，拒绝手势", true)
            else schedule()
            return
        }
        val epoch = if (desktop) touch.scopeChangedAt else touch.navigationEpoch
        val bmp = service.copyProjectFrame(ticket, desktop, epoch)
        if (bmp == null) { schedule(); return }
        val w = bmp.width; val h = bmp.height
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                try {
                    if (!alive() || !sameScope(desktop, epoch)) {
                        if (running) stop("识别期间切换了窗口，取消操作", true)
                        return@addOnSuccessListener
                    }
                    service.recordProjectObservation(ticket, bmp, result.text)
                    val lines = result.textBlocks.flatMap { it.lines }
                    if (desktop) {
                        val name = if (stage == Stage.HOME_A) nameA else nameB
                        val box = exactBox(name, lines)
                        if (box == null) { retry("桌面应用名称未能唯一识别"); return@addOnSuccessListener }
                        val next = if (stage == Stage.HOME_A) Stage.LIST else Stage.B_LAUNCHED
                        gesture(box, w, h, true, epoch, false, next, null)
                    } else {
                        val visibleText = lines.flatMap { line -> listOf(line.text) + line.elements.map { it.text } }
                        val page = ProjectNavigationRules.identify(visibleText)
                        processProjectPage(page, lines, bmp, w, h, epoch)
                    }
                } finally { bmp.recycle() }
            }
            .addOnFailureListener {
                bmp.recycle()
                if (alive() && sameScope(desktop, epoch)) retry("OCR 识别失败")
                else if (running) stop("截图或窗口不可用", true)
            }
    }

    private fun processProjectPage(page: ProjectPage, lines: List<Text.Line>, bitmap: Bitmap, w: Int, h: Int, epoch: Long) {
        if (page == ProjectPage.BLOCKED) { stop("出现非导航操作或安全提示，请人工处理", true); return }
        if (page == previous && !(stage == Stage.SAVED && page == ProjectPage.SAVED)) {
            schedule(); return
        }
        when (stage) {
            Stage.LIST -> {
                if (page != ProjectPage.LIST) { unknownOrUnexpected(page, "预期推荐项目列表"); return }
                val project = exactBox("进行中", lines)
                val header = exactBox("推荐项目", lines)
                if (project == null || header == null || project.top <= header.bottom) {
                    retry("当前项目状态未能唯一定位"); return
                }
                gesture(project, w, h, false, epoch, false, Stage.OPENING, ProjectPage.LIST)
            }
            Stage.OPENING -> when (page) {
                ProjectPage.NOTICE -> {
                    val box = exactBox("我已知晓", lines)
                    if (box == null) retry("已知晓按钮不唯一")
                    else gesture(box, w, h, false, epoch, false, Stage.DETAIL, page)
                }
                ProjectPage.DETAIL -> codeAction(lines, bitmap, w, h, epoch)
                else -> unknownOrUnexpected(page, "预期已阅读的提示或任务详情")
            }
            Stage.DETAIL -> {
                if (page != ProjectPage.DETAIL) { unknownOrUnexpected(page, "预期二维码详情"); return }
                codeAction(lines, bitmap, w, h, epoch)
            }
            Stage.SAVE_DIALOG -> when (page) {
                ProjectPage.SAVE_DIALOG -> {
                    val box = exactBox("确认", lines)
                    if (box == null) retry("保存图片的确认按钮不唯一")
                    else gesture(box, w, h, false, epoch, false, Stage.SAVED, page)
                }
                ProjectPage.SAVED -> returnHome(epoch)
                else -> unknownOrUnexpected(page, "预期保存图片提示")
            }
            Stage.SAVED -> {
                if (page == ProjectPage.SAVED) returnHome(epoch)
                // No repeat of the save confirmation if its transient success toast is missed.
                else if (page == ProjectPage.SAVE_DIALOG || page == ProjectPage.DETAIL) schedule()
                else unknownOrUnexpected(page, "等待明确的保存成功提示")
            }
            else -> stop("内部导航状态不一致", true)
        }
    }

    private fun unknownOrUnexpected(page: ProjectPage, message: String) {
        if (page == ProjectPage.UNKNOWN) retry(message + "，没有获得必要的动作目标")
        else stop(message + "，当前页面不符", true)
    }

    private fun exactBox(text: String, lines: List<Text.Line>): Rect? {
        val key = DesktopNameRules.normalized(text)
        val candidates = lines.flatMap { line ->
            if (DesktopNameRules.normalized(line.text) == key) listOfNotNull(line.boundingBox)
            else line.elements.filter { DesktopNameRules.normalized(it.text) == key }.mapNotNull { it.boundingBox }
        }
        return candidates.singleOrNull()
    }

    private fun codeAction(lines: List<Text.Line>, bmp: Bitmap, w: Int, h: Int, epoch: Long) {
        val label = exactBox("二维码", lines)
        val hint = lines.filter { ProjectNavigationRules.isCodeHint(it.text) }.singleOrNull()?.boundingBox
        val code = if (label != null && hint != null) codeBounds(bmp, label, hint) else null
        if (code == null) { retry("未能在两个文字锚点之间确认独立的图像区域"); return }
        gesture(code, w, h, false, epoch, true, Stage.SAVE_DIALOG, ProjectPage.DETAIL)
    }

    // Locate the visible code-like image only within the OCR-bracketed area; never decode or store its contents.
    private fun codeBounds(bitmap: Bitmap, label: Rect, hint: Rect): Rect? {
        val w = bitmap.width; val h = bitmap.height
        val top = (label.bottom + h * 0.008f).toInt().coerceAtLeast(0)
        val bottom = (hint.top - h * 0.008f).toInt().coerceAtMost(h)
        val left = (w * 0.17f).toInt()
        val right = (w * 0.83f).toInt()
        if (bottom - top < w * 0.24f || bottom - top > h * 0.43f) return null
        val step = (w / 180).coerceAtLeast(3)
        var x0 = right; var x1 = left; var y0 = bottom; var y1 = top
        var dark = 0; var total = 0
        for (y in top until bottom step step) for (x in left until right step step) {
            val pixel = bitmap.getPixel(x, y)
            total++
            if (Color.red(pixel) < 120 && Color.green(pixel) < 120 && Color.blue(pixel) < 120) {
                dark++; x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
            }
        }
        if (total == 0 || dark.toFloat() / total !in 0.025f..0.55f) return null
        val bw = x1 - x0; val bh = y1 - y0
        if (bw < w * 0.25f || bw > w * 0.64f || bh <= 0 ||
            bw.toFloat() / bh !in 0.72f..1.35f ||
            kotlin.math.abs((x0 + x1) / 2f - w / 2f) > w * 0.10f) return null
        return Rect(x0, y0, x1 + step, y1 + step)
    }

    private fun sameScope(desktop: Boolean, epoch: Long): Boolean {
        val touch = TouchAccessibilityService.instance ?: return false
        return if (desktop) touch.scope == CrossScope.HOME && touch.scopeChangedAt == epoch
        else touch.navigationForeground && touch.navigationEpoch == epoch
    }

    @Suppress("DEPRECATION")
    private fun validBox(box: Rect, w: Int, h: Int): Boolean {
        val m = DisplayMetrics()
        (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        return w == m.widthPixels && h == m.heightPixels && box.width() > 0 && box.height() > 0 &&
            box.left >= 0 && box.right <= w && box.top >= 0 && box.bottom <= h
    }

    private fun gesture(box: Rect, w: Int, h: Int, desktop: Boolean, epoch: Long, longPress: Boolean,
                        next: Stage, prior: ProjectPage?) {
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (!alive() || !sameScope(desktop, epoch) || !validBox(box, w, h) || !service.recoverLocalDemo(ticket)) {
            stop("动作前安全校验未通过", true); return
        }
        move(next, prior)
        service.crossStatus(ticket, when (next) {
            Stage.LIST -> "正在打开软件 A，等待推荐项目"
            Stage.OPENING -> "已定位当前项目，等待详情"
            Stage.DETAIL -> "等待二维码详情"
            Stage.SAVE_DIALOG -> "已定位图像区域，等待保存提示"
            Stage.SAVED -> "等待明确保存结果"
            Stage.B_LAUNCHED -> "正在打开软件 B，随后停止自动手势"
            else -> "导航执行中"
        })
        TouchAccessibilityService.executionEnabled = true
        val done: (Boolean) -> Unit = { ok ->
            TouchAccessibilityService.executionEnabled = false
            if (running) {
                if (!ok) stop("系统手势失败或取消", true)
                else schedule(850)
            }
        }
        if (desktop) touch.desktopLabelTap(box.exactCenterX(), box.exactCenterY(), epoch, done)
        else touch.projectGesture(box.exactCenterX(), box.exactCenterY(), epoch, longPress, done)
    }

    private fun returnHome(epoch: Long) {
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (!alive() || !sameScope(false, epoch) || !service.recoverLocalDemo(ticket)) {
            stop("保存后窗口校验未通过", true); return
        }
        move(Stage.HOME_B)
        service.crossStatus(ticket, "识别到保存成功，返回桌面并准备打开软件 B")
        TouchAccessibilityService.executionEnabled = true
        val accepted = touch.projectReturnHome(epoch)
        TouchAccessibilityService.executionEnabled = false
        if (accepted) schedule(1300) else stop("系统返回桌面未成功", true)
    }

    private fun retry(message: String) {
        TouchAccessibilityService.executionEnabled = false
        if (++failures >= 3) { stop(message + "；连续三次失败", true); return }
        service.projectRetry(ticket, message)
        schedule(1300L)
    }

    fun stop(message: String, failed: Boolean = false) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        TouchAccessibilityService.instance?.clearNavigationTarget()
        service.endProjectNavigation(ticket, message, failed)
    }

    fun dispose() {
        if (running) stop("项目导航已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}
