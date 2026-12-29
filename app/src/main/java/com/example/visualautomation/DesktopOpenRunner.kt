package com.example.visualautomation

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

/** One user-requested launch only, separately verified against the actual system launcher. */
internal class DesktopOpenRunner(
    private val service: CaptureService,
    private val ticket: Int,
    private val appName: String, private val useIcon: Boolean = false
) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var deadline = 0L
    private var failures = 0
    private var tapped = false
    private var homeEpoch = 0L
    private var lastFrameStamp = 0L
    private var stage = "等待系统桌面"
    private var observed = "尚未核验默认桌面"
    private var ocrEvidence = "尚未对已确认桌面执行 OCR"
    private var lastStatus = ""
    var running = false
        private set

    fun start() {
        running = true
        TouchAccessibilityService.instance?.beginStandaloneDesktop()
        deadline = SystemClock.elapsedRealtime() + 25000L
        status("正在返回真实桌面，等待窗口确认")
        handler.postDelayed({ if (running && !tapped) stop("等待超时：$stage；$observed", true) }, 25000L)
        schedule(450L)
    }

    private fun alive() = running && service.isLocalDemoActive(ticket) && TouchAccessibilityService.instance != null
    private fun schedule(delay: Long = 1100L) {
        if (running) handler.postDelayed({ inspect() }, delay)
    }
    private fun status(message: String) {
        if (lastStatus != message) {
            lastStatus = message
            service.crossStatus(ticket, message)
        }
    }

    private fun inspect() {
        if (!alive()) { stop("截图、屏幕状态或手势服务不可用", true); return }
        if (tapped) return
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (SystemClock.elapsedRealtime() >= deadline) {
            stop("等待超时：$stage；$observed", true); return
        }
        if (!touch.refreshStandaloneDesktop()) {
            TouchAccessibilityService.executionEnabled = false
            stage = "等待系统桌面"
            observed = "未确认默认桌面为当前焦点，不执行截图 OCR 或手势"
            status("等待系统桌面确认，不点击")
            schedule(); return
        }
        val epoch = touch.standaloneDesktopEpoch
        if (homeEpoch != epoch) {
            homeEpoch = epoch
            lastFrameStamp = 0L
            failures = 0
        }
        stage = "等待桌面有效截图"
        observed = "桌面已确认，等待窗口确认后产生的新截图"
        val stamp = service.projectFrameStamp()
        if (!DesktopFramePolicy.ready(stamp, epoch, lastFrameStamp)) {
            if (stamp > 0 && stamp == lastFrameStamp) observed = "未收到不同于上次识别的新截图"
            schedule(); return
        }
        val bitmap = service.copyDesktopFrame(ticket, epoch)
        if (bitmap == null) { status("桌面已确认，等待新截图"); schedule(); return }
        val w = bitmap.width
        val h = bitmap.height
        lastFrameStamp = stamp
        stage = "识别桌面应用名称"
        observed = "已获取桌面截图，等待 OCR"
        status("已取得桌面截图，正在识别名称")
        ocrEvidence = "已提交桌面截图，等待 OCR 返回"
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                try {
                    if (!alive()) { if (running) stop("截图或手势服务不可用", true); return@addOnSuccessListener }
                    if (!touch.standaloneDesktopCurrent(epoch)) {
                        stage = "等待系统桌面"
                        observed = "OCR 期间窗口状态变化，旧识别结果已丢弃"
                        schedule(); return@addOnSuccessListener
                    }
                    service.recordDesktopObservation(ticket, bitmap, result.text, epoch)
                    val lines = result.textBlocks.flatMap { it.lines }
                    val index = DesktopNameRules.uniqueIndex(appName, lines.map { it.text })
                    val count = lines.count { DesktopNameRules.normalized(it.text) == DesktopNameRules.normalized(appName) }
                    ocrEvidence = "当前已确认桌面的 OCR 行数：${lines.size}；完整名称匹配数：$count\n" + "仅记录匹配统计"
                    val label = index?.let { lines[it].boundingBox }
                    if (label == null) {
                        retry(if (lines.isEmpty()) "OCR 实际返回零行文字" else if (count > 1) "同名应用标签存在多个" else "未找到唯一完整名称")
                        return@addOnSuccessListener
                    }
                    val box = if (useIcon) {
                        val pixels = IntArray(w*h)
                        bitmap.getPixels(pixels,0,w,0,0,w,h)
                        val icon = LauncherIcon.find(VisualFrame(w,h,pixels),VisualBox(label.left,label.top,label.right,label.bottom))
                        if (icon == null) { retry("已找到名称，未确认上方图标轮廓"); return@addOnSuccessListener }
                        Rect(icon.left,icon.top,icon.right,icon.bottom)
                    } else label
                    if (!validBox(box, w, h)) {
                        retry("截图尺寸与系统显示尺寸不同，或目标坐标无效；截图 ${w}×$h")
                        return@addOnSuccessListener
                    }
                    val point = TapPoint.inside(box.left,box.top,box.right,box.bottom) ?: run {
                        retry("目标范围太小，无法安全选择非中心落点"); return@addOnSuccessListener
                    }
                    if (!alive() || !touch.standaloneDesktopCurrent(epoch) ||
                        !touch.standaloneDesktopArea(epoch, point.x, point.y)) {
                        retry("目标区域未通过当前桌面窗口及遮挡校验"); return@addOnSuccessListener
                    }
                    if (!service.recoverLocalDemo(ticket)) { stop("任务状态改变，取消点击", true); return@addOnSuccessListener }
                    if (SystemClock.elapsedRealtime() >= deadline) { stop("OCR 返回时已超时，取消点击", true); return@addOnSuccessListener }
                    tapped = true
                    handler.postDelayed({ if (running) stop("未收到手势结果，不重复点击", true) }, 6500L)
                    stage = "桌面启动点击"
                    observed = "已确认唯一目标，落点 ${point.x.toInt()}, ${point.y.toInt()}"
                    status("已确认唯一名称，执行一次桌面点击")
                    TouchAccessibilityService.executionEnabled = true
                    touch.standaloneDesktopTap(point.x, point.y, epoch) { ok ->
                        TouchAccessibilityService.executionEnabled = false
                        if (running) {
                            if (ok) stop("已派发一次桌面启动点击，请核对打开的是所选应用")
                            else stop("桌面点击取消或失败；不会重复点击", true)
                        }
                    }
                } finally { bitmap.recycle() }
            }
            .addOnFailureListener { error ->
                bitmap.recycle()
                ocrEvidence = "OCR 引擎未返回文字结果"
                if (alive() && touch.standaloneDesktopCurrent(epoch)) retry("桌面 OCR 引擎失败：" + error.javaClass.simpleName)
                else if (running) { stage = "等待系统桌面"; observed = "OCR 期间窗口或权限已变化"; schedule() }
            }
    }

    @Suppress("DEPRECATION")
    private fun validBox(box: Rect, w: Int, h: Int): Boolean {
        val m = DisplayMetrics()
        (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        return w == m.widthPixels && h == m.heightPixels && box.width() > 0 && box.height() > 0 &&
            box.left >= 0 && box.top >= 0 && box.right <= w && box.bottom <= h
    }

    private fun retry(message: String) {
        TouchAccessibilityService.executionEnabled = false
        observed = message
        if (++failures >= 3) { stop(message + "；连续三次有效截图复核失败", true); return }
        status("桌面识别复核：$message")
        schedule(1500L)
    }

    fun stop(message: String, failed: Boolean = false) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        val touch = TouchAccessibilityService.instance
        val context = FailureContext(stage, "系统默认桌面上的唯一完整名称「$appName」", observed,
            (touch?.standaloneDesktopDiagnostic() ?: "手势服务未连接") + "\n" +
            service.desktopFrameEvidence(homeEpoch) + "\n" + ocrEvidence,
            "有效截图识别失败 $failures 次；同一截图不重复识别；超时或失败停止手势")
        touch?.endStandaloneDesktop()
        service.endDesktopOpen(ticket, message, failed, context)
    }

    fun dispose() {
        if (running) stop("桌面启动任务已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}
