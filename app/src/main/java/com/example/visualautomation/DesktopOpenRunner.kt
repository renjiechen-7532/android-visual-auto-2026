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

/**
 * One user-requested launch from the actual system launcher.
 * Never executes another gesture after the first desktop tap, and never automates the opened app.
 */
internal class DesktopOpenRunner(
    private val service: CaptureService,
    private val ticket: Int,
    private val appName: String
) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var deadline = 0L
    private var failures = 0
    private var tapped = false
    private var homeEpoch = 0L
    var running = false
        private set

    fun start() {
        running = true
        deadline = SystemClock.elapsedRealtime() + 18000L
        service.crossStatus(ticket, "正在返回真实桌面，等待 OCR 识别所选名称")
        schedule(1300L)
    }

    private fun alive() = running && service.isLocalDemoActive(ticket) && TouchAccessibilityService.instance != null
    private fun schedule(delay: Long = 850L) {
        if (running) handler.postDelayed({ inspect() }, delay)
    }

    private fun inspect() {
        if (!alive()) { stop("截图或手势服务不可用", true); return }
        val scope = TouchAccessibilityService.instance?.scope ?: CrossScope.UNKNOWN
        val now = SystemClock.elapsedRealtime()
        if (tapped) {
            if (scope != CrossScope.HOME && scope != CrossScope.UNKNOWN) {
                stop("已发送一次桌面启动点击，检测到离开桌面；请核对打开的是所选应用。")
            } else if (now >= deadline) {
                stop("点击已发送，但未确认离开桌面；请手动核对。", true)
            } else schedule()
            return
        }
        if (now >= deadline) { stop("未能确认系统桌面或定位应用名称", true); return }
        if (scope != CrossScope.HOME) {
            if (homeEpoch != 0L) stop("识别期间离开系统桌面，已取消点击", true)
            else schedule()
            return
        }
        val touch = TouchAccessibilityService.instance ?: run { stop("手势服务断开", true); return }
        if (homeEpoch == 0L) homeEpoch = touch.scopeChangedAt
        if (touch.scopeChangedAt != homeEpoch) {
            stop("桌面窗口状态发生变化，已取消点击", true); return
        }
        val bitmap = service.copyDesktopFrame(ticket, homeEpoch)
        if (bitmap == null) { schedule(); return }
        val w = bitmap.width
        val h = bitmap.height
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                if (!alive() || !sameDesktop()) {
                    bitmap.recycle()
                    if (running) stop("已离开当前桌面，已取消点击", true)
                    return@addOnSuccessListener
                }
                service.recordDesktopObservation(ticket, bitmap, result.text)
                bitmap.recycle()
                val lines = result.textBlocks.flatMap { it.lines }
                val index = DesktopNameRules.uniqueIndex(appName, lines.map { it.text })
                val box = index?.let { lines[it].boundingBox }
                if (box == null || !validBox(box, w, h)) {
                    retry("未找到唯一、完整的应用名称"); return@addOnSuccessListener
                }
                if (!service.recoverLocalDemo(ticket) || !alive() || !sameDesktop()) {
                    stop("执行前桌面状态发生变化，已取消", true); return@addOnSuccessListener
                }
                val serviceTouch = TouchAccessibilityService.instance ?: run {
                    stop("手势服务不可用", true); return@addOnSuccessListener
                }
                // Set before dispatch: no repeated tap even on failure or a stale screenshot.
                tapped = true
                deadline = SystemClock.elapsedRealtime() + 6500L
                service.crossStatus(ticket, "已确认唯一名称，正在执行一次桌面点击")
                TouchAccessibilityService.executionEnabled = true
                serviceTouch.desktopLabelTap(box.exactCenterX(), box.exactCenterY(), homeEpoch) { ok ->
                    TouchAccessibilityService.executionEnabled = false
                    if (running) {
                        if (ok) schedule(1000L) else stop("桌面点击取消或失败", true)
                    }
                }
            }
            .addOnFailureListener {
                bitmap.recycle()
                if (alive() && sameDesktop()) retry("桌面 OCR 识别失败")
                else if (running) stop("桌面或截图权限已变化", true)
            }
    }

    private fun sameDesktop(): Boolean {
        val touch = TouchAccessibilityService.instance ?: return false
        return touch.scope == CrossScope.HOME && touch.scopeChangedAt == homeEpoch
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
        if (++failures >= 3) { stop(message + "，连续三次失败", true); return }
        service.desktopRetry(ticket, message)
        schedule(1500L)
    }

    fun stop(message: String, failed: Boolean = false) {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        TouchAccessibilityService.executionEnabled = false
        service.endDesktopOpen(ticket, message, failed)
    }

    fun dispose() {
        if (running) stop("桌面启动任务已停止")
        handler.removeCallbacksAndMessages(null)
        recognizer.close()
    }
}
