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

/** Runs in the screen-capture foreground service, across two separate signed test APKs. */
internal class CrossAppRunner(private val service: CaptureService, private val token: Int) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var expected = CrossPage.A_START
    private var previous: CrossPage? = null
    private var deadline = 0L
    private var changedAt = 0L
    private var retries = 0
    private var gestures = 0
    private var homeRequested = false
    var running = false
        private set

    fun start() {
        running = true
        nextDeadline()
        service.crossStatus(token, "跨应用测试已启动，等待第一测试应用")
        schedule(1600)
    }

    private fun alive() = running && service.isLocalDemoActive(token) && TouchAccessibilityService.instance != null
    private fun nextDeadline() {
        changedAt = SystemClock.elapsedRealtime()
        deadline = changedAt + 18000L
    }
    private fun schedule(ms: Long = 850L) { if (running) handler.postDelayed({ step() }, ms) }

    private fun step() {
        if (!alive()) { stop("权限或截图会话已失效", true); return }
        val now = SystemClock.elapsedRealtime()
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (homeRequested && touch.scope == CrossScope.HOME) {
            stop("真实跨应用测试完成：已确认返回系统桌面，手势 " + gestures + " 次")
            return
        }
        if (now >= deadline) {
            stop(if (homeRequested) "系统桌面未能确认，请检查手机当前界面" else "页面转换超时，停止手势", true)
            return
        }
        if (homeRequested) { schedule(); return }
        if (touch.scope != expected.scope) {
            // During a known app transition do nothing; never send a gesture to the old app or another app.
            val oldScope = previous?.scope ?: CrossScope.OWN
            if (touch.scope == oldScope || now - changedAt < 2800L) schedule()
            else stop("离开指定离线测试应用，已停止", true)
            return
        }
        val pkg = CrossFlow.packageFor(expected.scope) ?: run { stop("测试目标不合法", true); return }
        if (!CrossTargets.installedAndTrusted(service, pkg)) {
            stop("目标应用未安装或签名不一致，已停止", true); return
        }
        val bmp = service.copyLocalDemoFrame(token)
        if (bmp == null) { ordinary("等待有效的屏幕截图"); return }
        val width = bmp.width
        val height = bmp.height
        recognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                bmp.recycle()
                if (!alive()) { if (running) stop("采集或权限已失效", true); return@addOnSuccessListener }
                if (TouchAccessibilityService.instance?.scope != expected.scope) {
                    schedule(); return@addOnSuccessListener
                }
                val lines = result.textBlocks.flatMap { it.lines }
                val page = CrossFlow.identify(lines.map { it.text })
                if (page == null) { ordinary("未能唯一识别测试页面"); return@addOnSuccessListener }
                if (page == previous && page != expected) { schedule(); return@addOnSuccessListener }
                if (page != expected) { stop("遇到不符合预期的测试页面，已停止", true); return@addOnSuccessListener }
                if (page.action == CrossAction.WAIT) {
                    if (!service.recoverLocalDemo(token)) { stop("测试状态已失效", true); return@addOnSuccessListener }
                    retries = 0
                    advance(page)
                    service.crossStatus(token, "等待第二测试应用自行结束本地计时")
                    schedule()
                    return@addOnSuccessListener
                }
                val box = lines.filter { CrossFlow.normalize(it.text) == CrossFlow.normalize(page.target) }
                    .singleOrNull()?.boundingBox
                if (box == null || !validBox(box, width, height)) {
                    ordinary("未能唯一定位测试按钮或屏幕尺寸不符"); return@addOnSuccessListener
                }
                if (!service.recoverLocalDemo(token)) { stop("测试状态已失效", true); return@addOnSuccessListener }
                retries = 0
                dispatch(page, box, width, height)
            }
            .addOnFailureListener {
                bmp.recycle()
                if (alive()) ordinary("文字识别失败")
                else if (running) stop("截图会话已失效", true)
            }
    }

    @Suppress("DEPRECATION")
    private fun validBox(box: Rect, w: Int, h: Int): Boolean {
        val metrics = DisplayMetrics()
        (service.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels == w && metrics.heightPixels == h &&
            box.width() > 0 && box.height() > 0 && box.left >= 0 && box.top >= 0 &&
            box.right <= w && box.bottom <= h
    }

    private fun advance(page: CrossPage) {
        previous = page
        val next = CrossFlow.next(page)
        if (next != null) expected = next else homeRequested = true
        nextDeadline()
    }

    private fun dispatch(page: CrossPage, box: Rect, w: Int, h: Int) {
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        val pkg = CrossFlow.packageFor(page.scope)
        if (!alive() || pkg == null || touch.scope != page.scope ||
            !CrossTargets.installedAndTrusted(service, pkg) || !validBox(box, w, h)) {
            stop("手势安全检查未通过", true); return
        }
        val x = box.exactCenterX()
        val y = box.exactCenterY()
        val up = 54f * service.resources.displayMetrics.density
        if (page.action == CrossAction.SWIPE_UP && y - up <= 0f) {
            stop("滑动区域超出屏幕", true); return
        }
        advance(page)
        service.crossStatus(token, "跨应用测试运行中 · 已执行 " + gestures + " 次手势")
        TouchAccessibilityService.executionEnabled = true
        if (page.action == CrossAction.HOME) {
            val accepted = touch.testReturnHome()
            TouchAccessibilityService.executionEnabled = false
            if (!accepted) stop("系统返回桌面动作失败", true)
            else { gestures++; schedule() }
            return
        }
        val callback: (Boolean) -> Unit = { ok ->
            TouchAccessibilityService.executionEnabled = false
            if (running) {
                if (!ok) stop("系统手势取消或失败", true)
                else { gestures++; schedule(1150) }
            }
        }
        when (page.action) {
            CrossAction.TAP -> touch.tap(x, y, callback)
            CrossAction.LONG_PRESS -> touch.longPress(x, y, callback)
            CrossAction.SWIPE_UP -> touch.swipe(x, y, x, y - up, callback)
            else -> stop("不支持的测试动作", true)
        }
    }

    private fun ordinary(message: String) {
        TouchAccessibilityService.executionEnabled = false
        if (++retries >= 3) { stop(message + "；连续三次失败", true); return }
        service.localDemoRetry(token, message)
        schedule(1300)
    }

    fun stop(message: String, alarm: Boolean = false) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        service.endLocalDemo(token, message, alarm)
    }

    fun dispose() {
        if (running) stop("跨应用测试已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}
