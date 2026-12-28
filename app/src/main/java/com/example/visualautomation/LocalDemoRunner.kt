package com.example.visualautomation

import android.app.Activity
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

/**
 * Reads ONLY MediaProjection bitmaps and OCR lines for target selection.
 * The activity focus check is a fail-closed safety boundary, not a locator.
 * This engine has no external-app target or externally configurable flow.
 */
internal class LocalDemoRunner(
    private val activity: Activity,
    private val service: CaptureService,
    private val token: Int,
    private val canRun: () -> Boolean,
    private val showStatus: (String) -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var expected = setOf(DemoPage.DESK)
    private var previous: DemoPage? = null
    private var deadline = 0L
    private var retries = 0
    private var pageCount = 0
    private var gestureCount = 0
    var running = false
        private set

    fun start() {
        if (running) return
        running = true
        deadline = SystemClock.elapsedRealtime() + 18000L
        showStatus("演练启动，等待截图")
        schedule(1100L)
    }

    private fun alive(): Boolean = running && canRun() && service.isLocalDemoActive(token) &&
        TouchAccessibilityService.instance != null

    private fun schedule(delay: Long = 800L) {
        if (running) handler.postDelayed({ inspect() }, delay)
    }

    private fun inspect() {
        if (!alive()) { stop("演练窗口或系统权限已不可用", true); return }
        if (SystemClock.elapsedRealtime() >= deadline) {
            stop("当前页面转换超时，等待人工检查", true); return
        }
        val bitmap = service.copyLocalDemoFrame(token)
        if (bitmap == null) { ordinary("尚无有效截图"); return }
        val w = bitmap.width
        val h = bitmap.height
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                bitmap.recycle()
                if (!alive()) { if (running) stop("演练权限或前台状态变化", true); return@addOnSuccessListener }
                val lines = result.textBlocks.flatMap { it.lines }
                val page = DemoFlow.identify(lines.map { it.text })
                if (page == null) {
                    ordinary("无法唯一识别本地演练页面"); return@addOnSuccessListener
                }
                if (page == previous && page !in expected) {
                    // The last gesture may still be settling; never send it again.
                    schedule()
                    return@addOnSuccessListener
                }
                if (page !in expected) {
                    stop("出现未预期的演练页面，已停止手势", true)
                    return@addOnSuccessListener
                }
                if (page.gesture == DemoGesture.END) {
                    if (!service.recoverLocalDemo(token)) { stop("演练状态失效", true); return@addOnSuccessListener }
                    stop("演练完成 · 已识别 " + (pageCount + 1) + " 个页面，已执行 " + gestureCount + " 次手势")
                    return@addOnSuccessListener
                }
                if (page.gesture == DemoGesture.WAIT) {
                    if (!service.recoverLocalDemo(token)) { stop("演练状态失效", true); return@addOnSuccessListener }
                    retries = 0
                    advanceExpectation(page)
                    showStatus("等待本地页面自行变化")
                    schedule()
                    return@addOnSuccessListener
                }
                val hits = lines.filter { DemoFlow.normalize(it.text) == DemoFlow.normalize(page.action) }
                val box = hits.singleOrNull()?.boundingBox
                if (box == null || !safeBox(box, w, h)) {
                    ordinary("演练目标未能唯一定位"); return@addOnSuccessListener
                }
                if (!service.recoverLocalDemo(token) || !alive()) {
                    stop("演练状态失效，停止手势", true); return@addOnSuccessListener
                }
                retries = 0
                advanceExpectation(page)
                execute(page, box, w, h)
            }
            .addOnFailureListener {
                bitmap.recycle()
                if (alive()) ordinary("本地文字识别失败")
                else if (running) stop("演练权限或前台状态变化", true)
            }
    }

    @Suppress("DEPRECATION")
    private fun safeBox(box: Rect, width: Int, height: Int): Boolean {
        val metrics = DisplayMetrics()
        activity.windowManager.defaultDisplay.getRealMetrics(metrics)
        // No coordinate scaling or guesses: require matching full screen geometry.
        return width == metrics.widthPixels && height == metrics.heightPixels &&
            box.width() > 0 && box.height() > 0 &&
            box.left >= 0 && box.top >= 0 && box.right <= width && box.bottom <= height
    }

    private fun advanceExpectation(page: DemoPage) {
        pageCount++
        previous = page
        expected = DemoFlow.next(page)
        deadline = SystemClock.elapsedRealtime() + 18000L
    }

    private fun execute(page: DemoPage, box: Rect, w: Int, h: Int) {
        if (!alive() || !safeBox(box, w, h)) { stop("手势安全检查未通过", true); return }
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        val x = box.exactCenterX()
        val y = box.exactCenterY()
        val up = 54f * activity.resources.displayMetrics.density
        if (page.gesture == DemoGesture.SWIPE && y - up <= 0f) {
            stop("滑动区域无效，停止", true); return
        }
        TouchAccessibilityService.executionEnabled = true
        showStatus("已识别 " + pageCount + " 页 · 手势 " + gestureCount + " 次")
        val done: (Boolean) -> Unit = { ok ->
            TouchAccessibilityService.executionEnabled = false
            if (running) {
                if (!ok || !alive()) stop("手势失败或窗口已离开", true)
                else { gestureCount++; schedule(1050L) }
            }
        }
        when (page.gesture) {
            DemoGesture.TAP -> touch.tap(x, y, done)
            DemoGesture.LONG_PRESS -> touch.longPress(x, y, done)
            DemoGesture.SWIPE -> touch.swipe(x, y, x, y - up, done)
            else -> stop("不允许的演练动作", true)
        }
    }

    private fun ordinary(message: String) {
        TouchAccessibilityService.executionEnabled = false
        if (++retries >= 3) {
            stop(message + "，连续三次失败，等待人工确认", true); return
        }
        service.localDemoRetry(token, message)
        showStatus("识别暂停，自动复核 " + retries + " / 2")
        schedule(1200L)
    }

    fun stop(message: String, alarm: Boolean = false) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        service.endLocalDemo(token, message, alarm)
        showStatus(message)
    }

    fun dispose() {
        if (running) stop("演练已结束")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}
