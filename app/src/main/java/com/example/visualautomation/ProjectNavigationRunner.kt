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
    private var stage = Stage.HOME_A
    private var previous: ProjectPage? = null
    private var deadline = 0L
    private var changedAt = 0L
    private var failures = 0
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
        move(Stage.HOME_A)
        service.crossStatus(ticket, "等待桌面，识别软件 A")
        schedule(1200L)
    }

    private fun move(next: Stage, prior: ProjectPage? = null) {
        stage = next; previous = prior; failures = 0
        changedAt = SystemClock.elapsedRealtime()
        deadline = changedAt + 18000L
    }
    private fun secondaryStage(): Boolean = stage in setOf(Stage.SCANNER, Stage.ALBUM, Stage.MINI_HOME,
        Stage.MINI_LEVELS, Stage.MINI_PROFILE, Stage.LOGIN, Stage.LOGIN_MENU, Stage.LOGIN_VERIFY, Stage.LOGIN_DONE)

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
                stop("未进入已选应用或已离开该应用，拒绝手势", true)
            else schedule()
            return
        }
        val epoch = if (desktop) touch.scopeChangedAt else touch.navigationEpoch
        val frameStamp = service.projectFrameStamp()
        val bmp = service.copyProjectFrame(ticket, desktop, epoch, changedAt)
        if (bmp == null) { schedule(); return }
        val w = bmp.width; val h = bmp.height
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                try {
                    if (!alive() || !sameScope(desktop, epoch)) {
                        if (running) stop("识别期间切换了窗口，取消操作", true)
                        return@addOnSuccessListener
                    }
                    // Album images and account numbers are not persisted as debug screenshots.
                    if (!secondaryStage()) service.recordProjectObservation(ticket, bmp, result.text)
                    val lines = result.textBlocks.flatMap { it.lines }
                    if (desktop) {
                        val name = if (stage == Stage.HOME_A) nameA else nameB
                        val box = exactBox(name, lines)
                        if (box == null) { retry("桌面应用名称未能唯一识别"); return@addOnSuccessListener }
                        val next = if (stage == Stage.HOME_A) Stage.LIST else if (scanWechat) Stage.SCANNER else Stage.B_LAUNCHED
                        if (next == Stage.SCANNER && !touch.switchNavigationTargetAtHome("com.tencent.mm", epoch)) {
                            stop("软件 B 前台范围切换失败", true); return@addOnSuccessListener
                        }
                        gesture(box, w, h, true, epoch, false, next, null)
                    } else {
                        val visibleText = lines.flatMap { line -> listOf(line.text) + line.elements.map { it.text } }
                        if (secondaryStage()) {
                            processSecondary(visibleText, lines, bmp, epoch, frameStamp)
                        } else {
                            val page = ProjectNavigationRules.identify(visibleText)
                            processProjectPage(page, lines, bmp, w, h, epoch)
                        }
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
                val g=AlbumVision.grid(f,header.visualBox(),camera?.visualBox(),gridTop)
                if(g==null){retry("未能确认当前相册网格边界");return}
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
                scrolls++;move(Stage.ALBUM)
                service.crossStatus(ticket,"相册未见匹配图片，滑动查找第 ${scrolls} 次")
                TouchAccessibilityService.executionEnabled=true
                touch.projectSwipe(x,y1,x,y2,epoch){ok->
                    TouchAccessibilityService.executionEnabled=false
                    if(running){if(ok)schedule(1000)else stop("相册滑动失败",true)}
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
                        val waiting=text.any{it.contains("加载")||it.contains("正在识别")||it.contains("所有图片")} ||
                            (text.any{it.contains("广告")}&&text.any{it.contains("跳过")})
                        if(stage==Stage.MINI_HOME && waiting && SystemClock.elapsedRealtime()-changedAt<9000L)schedule()
                        else retry("无法识别已知的小程序导航页面")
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
        reference=null
        loginNumber=""
        pendingThumbnail=null
        TouchAccessibilityService.instance?.clearNavigationTarget()
        service.endProjectNavigation(ticket, message, failed)
    }

    fun dispose() {
        if (running) stop("项目导航已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}

