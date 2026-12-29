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

/** A single user-requested navigation pass; it operates only on recognized navigation and optional account-number enrollment screens. */
internal class ProjectNavigationRunner(
    private val service: CaptureService,
    private val ticket: Int,
    private val nameA: String,
    private val nameB: String,
    private var loginNumber: String
) {
    private enum class Stage { HOME_A, LIST, OPENING, DETAIL, SAVE_DIALOG, SAVED, HOME_B, B_LAUNCHED, SCANNER, ALBUM, MINI_HOME, MINI_LEVELS, MINI_PROFILE, LOGIN, LOGIN_MENU, LOGIN_VERIFY, LOGIN_DONE }
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var waitingForA = false
    private var stage = Stage.HOME_A
    private var previous: ProjectPage? = null
    private var deadline = 0L
    private var changedAt = 0L
    private var failures = 0
    private var observed = "尚未取得当前页面的有效截图"
    private var evidence = ""
    private var lastTransient: TransientScreen? = null
    private var lastAction = "尚未执行手势"
    private var lastFrameState = ""
    private var lastFailure = ""
    private var lastInspectedStamp = -1L
    private val foregroundRecovery = ForegroundRecovery()
    private val scanWechat = DesktopNameRules.normalized(nameB) == "扫一扫"
    private var reference: DoubleArray? = null
    private var gridTop: Int? = null
    private var scrolls = 0
    private var pendingThumbnail: VisualBox? = null
    private var expectedFormButton: String? = null
    private var lastThumbStamp = -1L
    var running = false
        private set

    fun start() {
        running = true
        TouchAccessibilityService.instance?.beginStandaloneDesktop()
        move(Stage.HOME_A)
        service.crossStatus(ticket, "等待桌面，识别软件 A")
        schedule(1200L)
    }

    private fun move(next: Stage, prior: ProjectPage? = null) {
        stage = next; previous = prior; failures = 0
        foregroundRecovery.reset()
        changedAt = SystemClock.elapsedRealtime()
        deadline = changedAt + (if (allowsStartupWait(next)) 35000L else 18000L)
        observed = "正在等待动作后的新截图"
        evidence = ""; lastTransient = null; lastFrameState = ""; lastFailure = ""; lastInspectedStamp = -1L
        service.setProjectSampling(ticket, if (next == Stage.SAVED || next == Stage.SAVE_DIALOG) NavigationTiming.SAVE_SAMPLE_MS else NavigationTiming.NORMAL_SAMPLE_MS)
    }
    private fun allowsStartupWait(s: Stage) = s in setOf(Stage.LIST, Stage.OPENING, Stage.SCANNER, Stage.MINI_HOME, Stage.MINI_LEVELS, Stage.MINI_PROFILE)
    private fun stageLabel(): String = when (stage) {
        Stage.HOME_A -> "打开软件 A"
        Stage.LIST -> if (waitingForA) "等待软件 A 打开" else "进入软件 A，寻找当前项目"
        Stage.OPENING -> "点击进行中的项目，处理免责声明"
        Stage.DETAIL -> "等待二维码任务详情"
        Stage.SAVE_DIALOG -> "等待保存二维码确认弹窗"
        Stage.SAVED -> "核实二维码保存结果"
        Stage.HOME_B -> "返回桌面并打开软件 B"
        Stage.B_LAUNCHED -> "核实软件 B 启动"
        Stage.SCANNER -> "等待扫一扫相机页"
        Stage.ALBUM -> "在相册查找本次二维码"
        Stage.MINI_HOME -> "等待小程序并判断界面类型"
        Stage.MINI_LEVELS -> "成语型：定位登录按钮"
        Stage.MINI_PROFILE -> "答题型：定位登录按钮"
        Stage.LOGIN -> "判断编号输入框"
        Stage.LOGIN_MENU -> "寻找粘贴菜单"
        Stage.LOGIN_VERIFY -> "核对已粘贴编号"
        Stage.LOGIN_DONE -> "核对编号确认后的页面"
    }
    private fun expectedTarget(): String = when(stage) {
        Stage.HOME_A -> "桌面唯一软件名称：$nameA"
        Stage.LIST -> if (waitingForA) "已选软件 A 成为前台应用" else "推荐项目标题及当前屏幕最后一个进行中标签"
        Stage.OPENING -> "已知温馨提示中的「我已知晓」，或已打开的二维码详情"
        Stage.DETAIL -> "二维码标签、保存说明和可定位图像"
        Stage.SAVE_DIALOG -> "「是否保存图片」及唯一确认按钮"
        Stage.SAVED -> "明确的「保存成功」提示"
        Stage.HOME_B -> "桌面唯一软件名称：$nameB"
        Stage.B_LAUNCHED -> "离开系统桌面"
        Stage.SCANNER -> "我的二维码、扫一扫及右下图片按钮"
        Stage.ALBUM -> "所有图片、有效网格及唯一匹配本次二维码"
        Stage.MINI_HOME -> "成语型开始界面或答题型导航界面"
        Stage.MINI_LEVELS -> "关卡选择页面及登录按钮"
        Stage.MINI_PROFILE -> "答题型个人页及登录按钮"
        Stage.LOGIN -> "编号标签及相应确定/保存按钮"
        Stage.LOGIN_MENU -> "编号输入区的唯一粘贴菜单"
        Stage.LOGIN_VERIFY -> "编号内容与本次输入完全一致"
        Stage.LOGIN_DONE -> "编号表单退出后的已知页面"
    }
    private fun failureContext(): FailureContext = FailureContext(
        stageLabel(), expectedTarget(), observed + (if (lastFrameState.isBlank()) "" else "；$lastFrameState"),
        "最近动作：$lastAction\n" +
            (TouchAccessibilityService.instance?.foregroundDiagnostic(stage == Stage.HOME_A || stage == Stage.HOME_B) ?: "无障碍手势服务未连接") +
            "\n最近识别失败：${lastFailure.ifBlank { "无" }}\n\n上一次有效 OCR（可能不是当前页面）：\n" + evidence,
        if (failures == 0) "等待页面稳定或直接暂停；未发送未经确认的手势" else "第 ${failures.coerceAtMost(3)} 次识别失败；最多复核 2 次"
    )
    internal fun secondaryStage(): Boolean = stage in setOf(Stage.SCANNER, Stage.ALBUM, Stage.MINI_HOME,
        Stage.MINI_LEVELS, Stage.MINI_PROFILE, Stage.LOGIN, Stage.LOGIN_MENU, Stage.LOGIN_VERIFY, Stage.LOGIN_DONE)

    private fun alive() = running && service.isLocalDemoActive(ticket) && TouchAccessibilityService.instance != null
    private fun schedule(ms: Long = if(stage==Stage.SAVED || stage==Stage.SAVE_DIALOG) NavigationTiming.SAVE_OBSERVE_MS else NavigationTiming.NORMAL_OCR_MS) { if (running) handler.postDelayed({ inspect() }, ms) }

    private fun inspect() {
        if (!alive()) { stop("截图或手势服务不可用", true); return }
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        val now = SystemClock.elapsedRealtime()
        if (stage == Stage.B_LAUNCHED) {
            observed = "当前前台范围：" + touch.scope.name
            if (touch.scope != CrossScope.HOME && touch.scope != CrossScope.UNKNOWN) {
                stop("二维码保存后已发送软件 B 的桌面启动点击；请确认已进入扫一扫。")
            } else if (now >= deadline) stop("未确认软件 B 已离开桌面，请检查屏幕", true)
            else schedule()
            return
        }
        if (now >= deadline) {
            val reason = when {
                lastFrameState.startsWith("前台校验") -> "等待前台校验恢复超时：$lastFrameState"
                lastTransient != null -> "${lastTransient!!.label}未在 35 秒等待上限内自行退出，请人工处理"
                lastFailure.isNotBlank() -> "等待当前目标超时：$lastFailure"
                lastFrameState.isNotBlank() -> "等待新截图超时：$lastFrameState"
                else -> "没有确认预期页面，等待已超时"
            }
            stop(reason, true); return
        }
        val desktop = stage == Stage.HOME_A || stage == Stage.HOME_B
        val scopeConfirmed = if (desktop) touch.refreshStandaloneDesktop() else touch.refreshNavigationForeground()
        if (waitingForA && scopeConfirmed && stage == Stage.LIST) waitingForA = false
        when (foregroundRecovery.evaluate(scopeConfirmed, now)) {
            ForegroundDecision.READY -> Unit
            ForegroundDecision.WAIT_WITHOUT_GESTURE -> {
                TouchAccessibilityService.executionEnabled = false
                observed = if (desktop) "系统桌面尚未确认" else "当前前台暂未确认属于已选应用（${touch.scope.name}）"
                lastFrameState = "前台校验等待中；" + touch.foregroundDiagnostic(desktop)
                service.crossStatus(ticket, "等待目标窗口恢复；不点击、不报警")
                schedule()
                return
            }
            ForegroundDecision.TIMED_OUT -> {
                observed = if (desktop) "系统桌面仍无法确认" else "当前前台仍无法确认属于已选应用（${touch.scope.name}）"
                lastFrameState = "前台校验未恢复；" + touch.foregroundDiagnostic(desktop)
                if (waitingForA) {
                    stop("已点击软件 A 图标，但未确认应用打开。未重复点击。" + touch.foregroundDiagnostic(false), true)
                    return
                }
                stop("目标窗口持续未确认，已停止手势；请检查前台包名和上一次 OCR", true)
                return
            }
        }
        val epoch = if (desktop) touch.standaloneDesktopEpoch else touch.navigationEpoch
        val frameStamp = service.projectFrameStamp()
        if (frameStamp == lastInspectedStamp) { lastFrameState = "尚未收到更新的屏幕帧"; schedule(); return }
        val bmp = service.copyProjectFrame(ticket, desktop, epoch, changedAt)
        if (bmp == null) { lastFrameState = "没有动作后且属于预期窗口的有效截图"; schedule(); return }
        lastInspectedStamp = frameStamp
        lastFrameState = ""
        val w = bmp.width; val h = bmp.height
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                try {
                    if (!alive()) {
                        if (running) stop("截图或手势服务不可用", true)
                        return@addOnSuccessListener
                    }
                    if (!sameScope(desktop, epoch)) {
                        // Discard the old OCR result. Wait for a fresh, package-confirmed frame.
                        TouchAccessibilityService.executionEnabled = false
                        lastFrameState = "前台校验变化，旧截图识别结果已丢弃"
                        service.crossStatus(ticket, "等待窗口稳定，重新采集")
                        schedule()
                        return@addOnSuccessListener
                    }
                    // Album images and account numbers are not persisted as debug screenshots.
                    if (!secondaryStage()) service.recordProjectObservation(ticket, bmp, result.text)
                    val lines = result.textBlocks.flatMap { it.lines }
                    val lineText = lines.map { it.text }
                    val elementText = lines.flatMap { it.elements.map { e->e.text } }
                    // Never record private album/clipboard/account-number text in diagnostics.
                    val safeLabels = listOf("扫一扫","我的二维码","所有图片","拍摄照片","开始游戏","关卡选择","答题卡","登录",
                        "答题","您的编号","你的编号","保存","确定","粘贴","取消","加载中","广告","跳过","保存成功","登录成功")
                    evidence = if (secondaryStage())
                        "OCR 文字行：${lines.size}；识别到的相关标签：" +
                            safeLabels.filter { label -> (lineText+elementText).any { DesktopNameRules.normalized(it)==label } }.joinToString("、").ifBlank { "无" } +
                            "（相册与编号文本不记录）"
                        else result.text.take(2200).let { if(loginNumber.isNotBlank()) it.replace(loginNumber,"[编号已隐藏]") else it }
                    observed = if (lines.isEmpty()) "OCR 未返回文字" else "OCR 返回 ${lines.size} 行文字"
                    if (desktop) {
                        val name = if (stage == Stage.HOME_A) nameA else nameB
                        val boxes = exactBoxes(name, lines)
                        observed += "；目标「$name」匹配 ${boxes.size} 处"
                        val box = boxes.singleOrNull()
                        if (box == null) { retry(if(boxes.isEmpty()) "桌面没有识别到指定应用名称" else "桌面应用名称匹配重复，无法唯一定位"); return@addOnSuccessListener }
                        val next = if (stage == Stage.HOME_A) Stage.LIST else if (scanWechat) Stage.SCANNER else Stage.B_LAUNCHED
                        if (next == Stage.SCANNER && !touch.switchNavigationTargetAtHome("com.tencent.mm", epoch)) {
                            stop("软件 B 前台范围切换失败", true); return@addOnSuccessListener
                        }
                        val target = if(stage == Stage.HOME_A) {
                            LauncherIcon.find(visual(bmp),box.visualBox())?.rect() ?: run {
                                retry("已找到软件 A 名称，但未确认文字上方的图标轮廓")
                                return@addOnSuccessListener
                            }
                        } else box
                        gesture(target, w, h, true, epoch, false, next, null)
                    } else {
                        val visibleText = lineText + elementText
                        if (secondaryStage()) {
                            val miniPage = MiniNavigationRules.identify(visibleText)
                            val known = when(stage) {
                                Stage.SCANNER -> exactBox("扫一扫",lines)!=null && exactBox("我的二维码",lines)!=null
                                Stage.ALBUM -> exactBox("所有图片",lines)!=null
                                else -> miniPage != MiniPage.UNKNOWN
                            }
                            observed += "；识别页面：" + when (stage) {
                                Stage.SCANNER -> if (known) "扫一扫" else "未确认扫一扫"
                                Stage.ALBUM -> if (known) "相册" else "未确认相册"
                                else -> miniPage.name
                            }
                            if (waitForTransient(visibleText, !known)) return@addOnSuccessListener
                            clearTransient()
                            processSecondary(visibleText, lines, bmp, epoch, frameStamp)
                        } else {
                            val page = ProjectNavigationRules.identify(lineText, elementText)
                            observed += "；页面：${page.label}"
                            if (page == ProjectPage.NOTICE || page == ProjectPage.NOTICE_INCOMPLETE || stage == Stage.OPENING) {
                                val n = ProjectNavigationRules.notice(lineText, elementText)
                                evidence = n.summary() + "\n\n" + evidence
                            }
                            if (page == ProjectPage.BLOCKED) {
                                stop("识别到需人工处理的提示：" + (ProjectNavigationRules.blockingKeyword(lineText) ?: "安全或奖励相关文字"), true)
                                return@addOnSuccessListener
                            }
                            if (page in setOf(ProjectPage.UNKNOWN, ProjectPage.LIST) && waitForTransient(visibleText, page == ProjectPage.UNKNOWN)) return@addOnSuccessListener
                            clearTransient()
                            processProjectPage(page, lines, bmp, w, h, epoch)
                        }
                    }
                } finally { bmp.recycle() }
            }
            .addOnFailureListener { error ->
                bmp.recycle()
                observed = "OCR 引擎未返回有效结果"
                evidence = "识别引擎错误：" + error.javaClass.simpleName
                if (alive() && sameScope(desktop, epoch)) retry("OCR 引擎识别失败：" + error.javaClass.simpleName)
                else if (alive()) schedule()
                else if (running) stop("截图或窗口不可用", true)
            }
    }

    private fun waitForTransient(lines: List<String>, allowLoading: Boolean): Boolean {
        if (!allowsStartupWait(stage)) return false
        val kind = NavigationTransientRules.identify(lines) ?: return false
        if (kind == TransientScreen.LOADING && !allowLoading) return false
        lastTransient = kind
        observed = kind.label + "（等待页面自行转换，不执行任何点击）"
        service.setProjectSampling(ticket, 1800L)
        if (SystemClock.elapsedRealtime() >= deadline) { stop("${kind.label}超过等待上限，请人工处理", true); return true }
        service.crossStatus(ticket, "识别到${kind.label}，等待自行转换；不点击、不报警")
        schedule(3000L)
        return true
    }

    private fun clearTransient() {
        if (lastTransient != null) {
            lastTransient = null
            service.setProjectSampling(ticket, if(stage==Stage.SAVED || stage==Stage.SAVE_DIALOG) NavigationTiming.SAVE_SAMPLE_MS else NavigationTiming.NORMAL_SAMPLE_MS)
        }
    }

    private fun processProjectPage(page: ProjectPage, lines: List<Text.Line>, bitmap: Bitmap, w: Int, h: Int, epoch: Long) {
        if (page == ProjectPage.BLOCKED) { stop("出现非导航操作或安全提示，请人工处理", true); return }
        if (page == previous && stage != Stage.DETAIL && !(stage == Stage.SAVED && page == ProjectPage.SAVED)) {
            if (stage == Stage.OPENING)
                retry("点击项目后仍只识别到下方项目列表，未确认新弹窗或详情")
            else schedule()
            return
        }
        when (stage) {
            Stage.LIST -> {
                if (page != ProjectPage.LIST && page != ProjectPage.UNKNOWN) {
                    unknownOrUnexpected(page, "预期推荐项目列表"); return
                }
                val candidates = exactBoxes("进行中", lines)
                val header = exactBox("推荐项目", lines)
                observed += "；进行中候选 ${candidates.size} 个；推荐项目标题" + if (header != null) "已识别" else "未唯一定位"
                if (header == null) { retry("推荐项目标题未唯一定位"); return }
                if (candidates.isEmpty()) { retry("未定位到进行中标签（兼容进行亞）"); return }
                if (page != ProjectPage.LIST) { retry("项目列表未确认"); return }
                val index = ProjectNavigationRules.lastBadge(header.bottom, candidates.map {
                    ProjectNavigationRules.Badge(it.centerX(), it.top, it.bottom)
                })
                if (index == null) { retry("推荐项目标题下方没有有效的进行中标签"); return }
                val project = candidates[index]
                observed += "；按屏幕顺序选最后一个，标签范围 $project"
                gesture(project, w, h, false, epoch, false, Stage.OPENING, ProjectPage.LIST)
            }
            Stage.OPENING -> when (page) {
                ProjectPage.NOTICE -> {
                    val boxes = exactBoxes("我已知晓", lines)
                    observed += "；确认按钮匹配 ${boxes.size} 处"
                    val box = boxes.singleOrNull()
                    if (box == null) retry(if (boxes.isEmpty()) "已识别免责声明，但无法精确定位我已知晓按钮"
                        else "我已知晓按钮出现多个匹配")
                    else if (!noticeGeometry(box, lines, w, h)) retry("已找到我已知晓，但未确认它与已知免责声明处于同一弹窗")
                    else gesture(box, w, h, false, epoch, false, Stage.DETAIL, page)
                }
                ProjectPage.NOTICE_INCOMPLETE -> retry("识别到疑似温馨提示，但按钮文字或必要正文线索不足；详细缺失项见报告")
                ProjectPage.DETAIL -> codeAction(lines, bitmap, w, h, epoch)
                else -> unknownOrUnexpected(page, "预期已阅读的提示或任务详情")
            }
            Stage.DETAIL -> {
                if(page == ProjectPage.NOTICE || page == ProjectPage.NOTICE_INCOMPLETE) {
                    // Confirmation has already been dispatched: never press the same acknowledgement twice.
                    retry("已经发送我已知晓点击，但提示仍在屏幕上，未进入二维码详情"); return
                }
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
        retry(message + if (page == ProjectPage.UNKNOWN || page == ProjectPage.NOTICE_INCOMPLETE) "，没有获得必要的动作目标" else "；当前页面：" + page.label)
    }

    private fun exactBox(text: String, lines: List<Text.Line>): Rect? = exactBoxes(text, lines).singleOrNull()

    private fun exactBoxes(text: String, lines: List<Text.Line>): List<Rect> {
        val candidates = lines.flatMap { line ->
            if (ProjectNavigationRules.actionLabelMatches(text, line.text)) listOfNotNull(line.boundingBox)
            else line.elements.filter { ProjectNavigationRules.actionLabelMatches(text, it.text) }.mapNotNull { it.boundingBox }
        }
        return candidates.distinct()
    }

    private fun noticeGeometry(button: Rect, lines: List<Text.Line>, w: Int, h: Int): Boolean {
        val titles = exactBoxes("温馨提示", lines)
        if (titles.size > 1 || !validBox(button, w, h)) return false
        if (button.centerX() !in (w*0.24).toInt()..(w*0.76).toInt() ||
            button.centerY() !in (h*0.33).toInt()..(h*0.92).toInt()) return false
        val top = titles.singleOrNull()?.let {
            if (it.centerX() !in (w*0.2).toInt()..(w*0.8).toInt() || it.bottom >= button.top) return false
            it.bottom
        } ?: (button.top-h*0.5).toInt().coerceAtLeast(0)
        return lines.any { line ->
            val b = line.boundingBox
            b != null && b.centerY() > top && b.centerY() < button.top &&
                b.right > w*0.12 && b.left < w*0.88 && ProjectNavigationRules.noticeBodyLine(line.text)
        }
    }

    private fun codeAction(lines: List<Text.Line>, bmp: Bitmap, w: Int, h: Int, epoch: Long) {
        val label = exactBox("二维码", lines)
        val hint = lines.filter { ProjectNavigationRules.isCodeHint(it.text) }.singleOrNull()?.boundingBox
        val code = if (label != null && hint != null) codeBounds(bmp, label, hint) else null
        if (code == null) {
            retry(when {
                label==null -> "未唯一识别到二维码标签"
                hint==null -> "未唯一识别到二维码保存说明"
                else -> "已识别两个文字锚点，但之间没有通过图像区域校验"
            }); return
        }
        if(scanWechat) {
            reference = AlbumVision.signature(visual(bmp), VisualBox(code.left,code.top,code.right,code.bottom))
            if(reference==null){retry("二维码图像特征不清晰，不能可靠匹配相册");return}
        }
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

    private fun visual(bitmap:Bitmap):VisualFrame {
        val p=IntArray(bitmap.width*bitmap.height)
        bitmap.getPixels(p,0,bitmap.width,0,0,bitmap.width,bitmap.height)
        return VisualFrame(bitmap.width,bitmap.height,p)
    }
    private fun Rect.visualBox()=VisualBox(left,top,right,bottom)
    private fun VisualBox.rect()=Rect(left,top,right,bottom)
    private fun processSecondary(text:List<String>, lines:List<Text.Line>, bmp:Bitmap, epoch:Long, frameStamp:Long) {
        val w=bmp.width; val h=bmp.height
        val page=MiniNavigationRules.identify(text)
        if(stage!=Stage.SCANNER && stage!=Stage.ALBUM && page==MiniPage.BLOCKED){stop("出现奖励或安全相关提示，请人工处理",true);return}
        fun box(t:String)=exactBox(t,lines)
        fun tap(b:Rect,next:Stage){
            gesture(b,w,h,false,epoch,false,next,null)
        }
        fun labelIn(t:String, filter:(Rect)->Boolean):Rect?{
            val key=DesktopNameRules.normalized(t)
            return lines.flatMap{line->
                if(DesktopNameRules.normalized(line.text)==key)listOfNotNull(line.boundingBox)
                else line.elements.filter{DesktopNameRules.normalized(it.text)==key}.mapNotNull{it.boundingBox}
            }.filter(filter).singleOrNull()
        }
        when(stage){
            Stage.SCANNER -> {
                val anchor=labelIn("我的二维码"){it.centerX()<w*0.60&&it.centerY()>h*0.65}
                val scanner=labelIn("扫一扫"){it.centerY()>h*0.85}
                if(anchor==null||scanner==null||anchor.centerX()>w*0.60||anchor.centerY()<h*0.65||
                    scanner.centerY()<h*0.85){retry("没有确认扫一扫相机界面");return}
                val icon=AlbumVision.scannerIcon(visual(bmp),anchor.visualBox())
                if(icon==null){retry("右下角图片按钮无法唯一定位");return}
                tap(icon.rect(),Stage.ALBUM)
            }
            Stage.ALBUM -> {
                val header=labelIn("所有图片"){it.centerY()<h*0.20&&it.centerX()>w*0.25&&it.centerX()<w*0.75}
                val camera=labelIn("拍摄照片"){it.centerX()<w*0.23&&it.centerY()<h*0.45}
                if(header==null){retry("没有确认相册选择界面");return}
                val f=visual(bmp)
                var reason="标题或拍摄格位置异常"
                observed += "；相册尺寸 ${w}×${h}；拍摄格文字" + if(camera==null)"未定位" else "已定位"
                val g=AlbumVision.grid(f,header.visualBox(),camera?.visualBox(),gridTop){reason=it}
                if(g==null){retry("相册网格定位失败，$reason");return}
                val key=reference
                if(key==null){stop("本次二维码视觉特征不存在",true);return}
                val candidates=g.cells.mapNotNull{cell -> AlbumVision.signature(f,cell)?.let{cell to it}}
                val match=AlbumVision.choose(key,candidates)
                if(match!=null){
                    if(pendingThumbnail==match){
                        if(frameStamp==lastThumbStamp){schedule(700);return}
                        tap(match.rect(),Stage.MINI_HOME)
                    }else{
                        pendingThumbnail=match
                        lastThumbStamp=frameStamp
                        service.crossStatus(ticket,"已找到候选二维码，正在用新截图复核")
                        schedule(900)
                    }
                    return
                }
                // An ambiguous visible match must not be replaced by a guess or a scroll.
                if(candidates.any { AlbumVision.correlation(key,it.second)>=0.76 }){
                    retry("存在相似或多个二维码，拒绝自动选图");return
                }
                pendingThumbnail=null
                if(scrolls>=4){stop("在限定相册范围内没有找到本次保存的二维码",true);return}
                gridTop=g.top
                val x=w*0.48f
                val y1=(h*0.84f).coerceAtMost(h-5f)
                val y2=(y1-g.pitch.toFloat()*2.5f).coerceAtLeast(g.top+g.pitch.toFloat()*0.25f)
                val touch=TouchAccessibilityService.instance
                if(touch==null||y1-y2<g.pitch||!alive()||!sameScope(false,epoch)||
                    !validBox(Rect(0,0,w,h),w,h)||!service.recoverLocalDemo(ticket)){
                    stop("相册滑动校验失败",true);return
                }
                if(!touch.verifyProjectArea(epoch,x,y1,x,y2)){
                    retry("相册滑动区域未通过窗口校验；"+touch.foregroundDiagnostic(false));return
                }
                scrolls++;move(Stage.ALBUM)
                service.crossStatus(ticket,"相册未见匹配图片，滑动查找第 ${scrolls} 次")
                TouchAccessibilityService.executionEnabled=true
                touch.projectSwipe(x,y1,x,y2,epoch){ok->
                    TouchAccessibilityService.executionEnabled=false
                    if(running){if(ok)schedule(1000)else stop("相册滑动失败；"+touch.foregroundDiagnostic(false),true)}
                }
            }
            Stage.MINI_HOME, Stage.MINI_LEVELS, Stage.MINI_PROFILE -> {
                when(page){
                    MiniPage.IDIOM_START -> {
                        if(stage!=Stage.MINI_HOME){schedule();return}
                        val b=box("开始游戏")
                        if(b==null||b.centerY() !in (h*0.37).toInt()..(h*0.82).toInt()||
                            b.centerX() !in (w*0.25).toInt()..(w*0.75).toInt())retry("开始游戏按钮不唯一或不在主操作区")
                        else tap(b,Stage.MINI_LEVELS)
                    }
                    MiniPage.IDIOM_LEVELS -> {
                        if(stage==Stage.MINI_PROFILE){stop("小程序类型发生变化",true);return}
                        val b=labelIn("登录"){it.centerX()<w*0.47&&it.centerY()>h*0.55&&it.centerY()<h*0.85}
                        if(b==null)retry("成语型登录按钮无法唯一定位")
                        else {expectedFormButton="确定";tap(b,Stage.LOGIN)}
                    }
                    MiniPage.QUIZ_HOME -> {
                        if(stage==Stage.MINI_PROFILE){schedule();return}
                        if(stage!=Stage.MINI_HOME){stop("小程序类型发生变化",true);return}
                        val b=labelIn("答题"){it.centerY()>h*0.88&&it.centerX()>w*0.65}
                        if(b==null)retry("答题型底部导航按钮无法定位")
                        else tap(b,Stage.MINI_PROFILE)
                    }
                    MiniPage.QUIZ_PROFILE -> {
                        if(stage==Stage.MINI_LEVELS){stop("小程序类型发生变化",true);return}
                        val b=labelIn("登录"){it.centerX()>w*0.62&&it.centerY()>h*0.40&&it.centerY()<h*0.88}
                        if(b==null)retry("答题型登录按钮无法唯一定位")
                        else {expectedFormButton="保存";tap(b,Stage.LOGIN)}
                    }
                    MiniPage.LOGIN -> {
                        val confirm=if(box("保存")!=null&&box("确定")==null)"保存"
                            else if(box("确定")!=null&&box("保存")==null)"确定" else null
                        if(confirm==null){retry("登录表单按钮不唯一");return}
                        expectedFormButton=confirm;move(Stage.LOGIN);schedule(850)
                    }
                    else -> {
                        // Known startup/loading pages may transition automatically; never click advertisements.
                        retry("无法识别已知的小程序导航页面")
                    }
                }
            }
            Stage.LOGIN -> {
                if(page!=MiniPage.LOGIN){if(page==MiniPage.IDIOM_LEVELS||page==MiniPage.QUIZ_PROFILE)schedule()
                    else retry("等待明确的编号登录表单");return}
                if(loginNumber.isEmpty()){stop("已打开小程序编号登录界面；未设置编号，请人工输入");return}
                val label=box("您的编号")?:box("你的编号")
                val confirm=expectedFormButton?.let{box(it)}
                if(label==null||confirm==null||label.bottom>=confirm.top){retry("编号输入区域无法唯一定位");return}
                val field=Rect((w*0.40).toInt(),label.bottom,(w*0.60).toInt(),confirm.top)
                if(field.height() !in (h*0.018).toInt()..(h*0.16).toInt()||
                    label.centerX() !in (w*0.35).toInt()..(w*0.65).toInt()){
                    retry("编号输入框位置异常");return
                }
                val seen=lines.flatMap { line -> line.elements }.filter {
                    val b=it.boundingBox
                    b!=null&&b.centerY()>field.top&&b.centerY()<field.bottom&&it.text.any(Char::isDigit)
                }
                if(seen.isNotEmpty()){
                    if(seen.size==1&&seen.first().text==loginNumber){tap(confirm,Stage.LOGIN_DONE)}
                    else stop("编号输入区已有不同内容，需要人工确认",true)
                    return
                }
                gesture(field,w,h,false,epoch,true,Stage.LOGIN_MENU,null)
            }
            Stage.LOGIN_MENU -> {
                val paste=box("粘贴")
                val confirm=expectedFormButton?.let{box(it)}
                if(paste==null||confirm==null||paste.centerX() !in (w*0.12).toInt()..(w*0.88).toInt()||
                    paste.centerY()>=confirm.bottom){retry("预期粘贴菜单无法唯一定位");return}
                tap(paste,Stage.LOGIN_VERIFY)
            }
            Stage.LOGIN_VERIFY -> {
                if(page!=MiniPage.LOGIN){retry("粘贴后没有确认登录表单");return}
                val label=box("您的编号")?:box("你的编号")
                val btn=expectedFormButton?.let{box(it)}
                val number=if(label!=null&&btn!=null)labelIn(loginNumber){
                    it.centerX() in (w*0.25).toInt()..(w*0.75).toInt()&&it.centerY()>label.bottom&&it.centerY()<btn.top
                }else null
                if(number==null||btn==null){retry("粘贴的编号尚未通过 OCR 精确核对");return}
                tap(btn,Stage.LOGIN_DONE)
            }
            Stage.LOGIN_DONE -> {
                if(page==MiniPage.LOGIN){schedule();return}
                // Closing the form is observable; do not infer reward or login server success.
                if(page==MiniPage.IDIOM_LEVELS||page==MiniPage.QUIZ_PROFILE||
                    (page==MiniPage.UNKNOWN && text.any{it.contains("登录成功")||it.contains("保存成功")})){
                    stop("编号确认已发送，表单已退出；请核验登录结果。本次导航结束。")
                }else retry("登录确认后界面未能核验")
            }
            else -> stop("扫码导航状态不一致",true)
        }
    }

    private fun sameScope(desktop: Boolean, epoch: Long): Boolean {
        val touch = TouchAccessibilityService.instance ?: return false
        return if (desktop) touch.standaloneDesktopCurrent(epoch)
        else touch.refreshNavigationForeground() && touch.navigationEpoch == epoch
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
        val point = TapPoint.inside(box.left,box.top,box.right,box.bottom) ?: run {
            retry("目标范围太小，无法安全选择非中心落点"); return
        }
        if (desktop && !touch.standaloneDesktopArea(epoch, point.x, point.y)) {
            retry("桌面目标被遮挡或窗口已变化，等待新截图。" + touch.standaloneDesktopDiagnostic())
            return
        }
        if (!desktop && !touch.verifyProjectArea(epoch, point.x, point.y)) {
            retry("点击区域未通过窗口校验；" + touch.foregroundDiagnostic(false))
            return
        }
        lastAction = stageLabel() + " → " + (if(longPress) "长按" else "单击") +
            "（落点 ${point.x.toInt()}, ${point.y.toInt()}）"
        if (desktop && next == Stage.LIST) waitingForA = true
        move(next, prior)
        service.crossStatus(ticket, when (next) {
            Stage.LIST -> "正在打开软件 A，等待推荐项目"
            Stage.OPENING -> "已定位当前项目，等待详情"
            Stage.DETAIL -> "等待二维码详情"
            Stage.SAVE_DIALOG -> "已定位图像区域，等待保存提示"
            Stage.SAVED -> "等待明确保存结果"
            Stage.B_LAUNCHED -> "正在打开软件 B，随后停止自动手势"
            Stage.SCANNER -> "正在打开扫一扫"
            Stage.ALBUM -> "打开相册，动态定位本次二维码"
            Stage.MINI_HOME -> "二维码已选中，等待小程序导航界面"
            Stage.MINI_LEVELS -> "成语型：等待关卡选择页"
            Stage.MINI_PROFILE -> "答题型：等待底部导航页"
            Stage.LOGIN -> "等待编号登录表单"
            Stage.LOGIN_MENU -> "等待粘贴菜单"
            Stage.LOGIN_VERIFY -> "核对编号"
            Stage.LOGIN_DONE -> "核验登录表单状态"
            else -> "导航执行中"
        })
        TouchAccessibilityService.executionEnabled = true
        val done: (Boolean) -> Unit = { ok ->
            TouchAccessibilityService.executionEnabled = false
            if (running) {
                if (!ok) stop("系统手势失败或取消；" + touch.foregroundDiagnostic(desktop), true)
                else schedule(if(stage==Stage.SAVED || stage==Stage.SAVE_DIALOG) NavigationTiming.SAVE_OBSERVE_MS else NavigationTiming.AFTER_ACTION_MS)
            }
        }
        if (desktop) {
            touch.standaloneDesktopTap(point.x, point.y, epoch, done)
            touch.endStandaloneDesktop()
        }
        else touch.projectGesture(point.x, point.y, epoch, longPress, done)
    }

    private fun returnHome(epoch: Long) {
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (!alive() || !sameScope(false, epoch) || !service.recoverLocalDemo(ticket)) {
            stop("保存后窗口校验未通过", true); return
        }
        lastAction = "确认保存成功后返回系统桌面"
        touch.beginStandaloneDesktop()
        move(Stage.HOME_B)
        service.crossStatus(ticket, "识别到保存成功，返回桌面并准备打开软件 B")
        TouchAccessibilityService.executionEnabled = true
        val accepted = touch.projectReturnHome(epoch)
        TouchAccessibilityService.executionEnabled = false
        if (accepted) schedule(1300) else stop("系统返回桌面未成功", true)
    }

    private fun retry(message: String) {
        TouchAccessibilityService.executionEnabled = false
        lastFailure = message
        // OCR may observe the old page, a partially painted sheet, or a slow transition.
        // A missing target during this window does not count as a recognition failure.
        if (NavigationTiming.settling(stage.name, SystemClock.elapsedRealtime() - changedAt)) {
            service.crossStatus(ticket, "等待页面稳定（静默复核）：${stageLabel()}")
            schedule()
            return
        }
        if (++failures >= 3) { stop(message + "；连续三次失败", true); return }
        service.crossStatus(ticket, "静默复核 ${failures}/2：$message（未点击）")
        schedule(2300L)
    }

    fun stop(message: String, failed: Boolean = false) {
        if (!running) return
        val context = failureContext()
        val privateScreen = secondaryStage()
        running = false
        service.setProjectSampling(ticket, 1000L)
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        reference=null
        loginNumber=""
        pendingThumbnail=null
        TouchAccessibilityService.instance?.endStandaloneDesktop()
        TouchAccessibilityService.instance?.clearNavigationTarget()
        service.endProjectNavigation(ticket, message, failed, context, privateScreen)
    }

    fun dispose() {
        if (running) stop("项目导航已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}

