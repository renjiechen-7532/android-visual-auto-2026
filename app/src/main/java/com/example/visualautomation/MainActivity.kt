package com.example.visualautomation

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var edit: EditText
    private lateinit var result: TextView
    private lateinit var preview: ImageView
    private lateinit var target: TextView
    private lateinit var gestureStatus: TextView
    private var hits = 0
    private var swipes = 0
    private var startX = 0f
    private var startY = 0f
    private var shown: android.graphics.Bitmap? = null
    private var showingPreview = false
    private val refresh = object : Runnable {
        override fun run() {
            val s = CaptureService.instance
            val touch = TouchAccessibilityService.instance != null
            status.text = CaptureService.lastStatus
            info.text = "无障碍：" + (if (touch) "已连接（仅手势）" else "未连接") +
                "  |  已接收帧：" + (s?.frameCount ?: 0) +
                "\n运行状态：" + (if (s == null) "未运行" else if (s.paused) "暂停" else if (s.ready) "运行中" else "启动中")
            if (showingPreview) {
                val current = CaptureService.latestPreview
                if (shown !== current) {
                    shown = current
                    preview.setImageBitmap(current)
                }
                result.text = CaptureService.lastOcr.ifBlank { "尚无文字识别结果" }.take(3000)
            }
            handler.postDelayed(this, 700)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(42), dp(18), dp(40))
            setBackgroundColor(Color.rgb(245, 247, 251))
        }
        scroll.addView(root)
        fun title(text: String) { root.addView(TextView(this).apply {
            this.text = text; textSize = 18f; setTextColor(Color.rgb(19, 32, 51))
            setPadding(0, dp(20), 0, dp(6))
        }) }
        fun body(text: String): TextView = TextView(this).apply {
            this.text = text; textSize = 14f; setTextColor(Color.rgb(54, 65, 83))
            setPadding(0, dp(6), 0, dp(6)); root.addView(this)
        }
        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { action() }
            root.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(TextView(this).apply {
            text = "视觉自动化"; textSize = 27f; setTextColor(Color.rgb(13, 36, 66))
        })
        body("0.2.0 · 第一阶段手机测试版")
        status = body(CaptureService.lastStatus).apply { textSize = 17f }
        info = body("")
        title("权限与采集")
        button("开启通知权限") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7002)
            else toast("通知权限已允许或无需申请")
        }
        button("授权全屏截图并启动") {
            if (CaptureService.instance != null) { toast("截图服务已存在，请先停止"); return@button }
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val request = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                else manager.createScreenCaptureIntent()
            startActivityForResult(request, 7001)
        }
        button("打开无障碍设置") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("屏幕常亮设置") {
            toast("跨应用测试时请接通充电器，在开发者选项中开启充电时保持唤醒")
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
        }
        body("本界面自动保持常亮。切换其他应用时请启用系统充电时保持唤醒；如果熄屏或锁定则会暂停报警。")
        title("截图与文字识别")
        button("5 秒后截图并 OCR") {
            val s = service() ?: return@button
            if (s.paused) { toast("请先人工确认恢复"); return@button }
            s.captureOnce()
            toast("请切换到要测试的页面，5 秒后识别")
        }
        button("查看 / 隐藏最近截图和 OCR") {
            showingPreview = !showingPreview
            preview.visibility = if (showingPreview) View.VISIBLE else View.GONE
            result.visibility = if (showingPreview) View.VISIBLE else View.GONE
            if (!showingPreview) { preview.setImageDrawable(null); shown = null }
        }
        preview = ImageView(this).apply {
            adjustViewBounds = true
            maxHeight = dp(360)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, -2))
        result = body("").apply { visibility = View.GONE; setTextIsSelectable(true) }
        title("OCR 预期文字监控")
        body("输入测试页面中应持续出现的文字或数字，再在 5 秒内切换到获准测试的页面。缺失或识别失败立即暂停报警，最多自动复核两次。")
        edit = EditText(this).apply {
            hint = "例如：测试页面 / 12345"
            setSingleLine(true)
            setTextColor(Color.rgb(13, 36, 66))
        }
        root.addView(edit, LinearLayout.LayoutParams(-1, -2))
        button("开始监控（5 秒倒计时）") {
            val s = service() ?: return@button
            val key = edit.text.toString().trim()
            if (key.isBlank()) { toast("请先输入预期文字"); return@button }
            if (s.paused) { toast("请先人工确认恢复"); return@button }
            s.startMonitor(key)
            toast("请立即切换到测试页面")
        }
        button("暂停") { CaptureService.instance?.pause(); TouchAccessibilityService.executionEnabled = false }
        button("我已确认异常，恢复待机") { service()?.resume() }
        button("触发一次测试报警") { service()?.demoAlarm() }
        button("停止截图服务") {
            TouchAccessibilityService.executionEnabled = false
            stopService(Intent(this, CaptureService::class.java))
        }
        title("触控自检（仅本应用）")
        body("以下测试区域验证真实系统手势派发，不读取任何其他应用控件，也不会自动点击其他应用。")
        target = TextView(this).apply {
            text = "测试区域 · 点击 0 次 · 滑动 0 次"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(34, 99, 186))
            isClickable = true
            setOnClickListener { hits++; updateTarget() }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startX = event.x; startY = event.y; true }
                    MotionEvent.ACTION_UP -> {
                        if (kotlin.math.abs(event.x - startX) > dp(20) ||
                            kotlin.math.abs(event.y - startY) > dp(20)) { swipes++; updateTarget() }
                        else performClick()
                        true
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
            }
        }
        root.addView(target, LinearLayout.LayoutParams(-1, dp(112)))
        gestureStatus = body("等待手势测试")
        button("执行一次模拟点击") { testGesture(false) }
        button("执行一次模拟滑动") { testGesture(true) }
        body("当前版本没有多应用自动任务、图标模板匹配或账号操作功能。截图与识别结果保存在本机应用内；请只在获准的测试界面使用。")
        setContentView(scroll)
    }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    private fun service(): CaptureService? {
        val s = CaptureService.instance
        if (s == null || !s.ready) { toast("请先开启屏幕截图授权"); return null }
        return s
    }
    private fun updateTarget() { target.text = "测试区域 · 点击 " + hits + " 次 · 滑动 " + swipes + " 次" }
    private fun testGesture(swipe: Boolean) {
        val service = TouchAccessibilityService.instance
        if (service == null) { toast("请先开启无障碍手势服务"); return }
        if (CaptureService.instance?.paused == true) { toast("截图服务处于暂停，请先恢复"); return }
        val rect = Rect()
        if (!hasWindowFocus() || !target.getLocalVisibleRect(rect) ||
            rect.height() < dp(60) || rect.width() < dp(80)) {
            toast("请先让测试区域完整显示在屏幕上"); return
        }
        val origin = IntArray(2)
        target.getLocationOnScreen(origin)
        val x = origin[0] + target.width / 2f
        val y = origin[1] + target.height / 2f
        val bounds = Rect(0, 0, target.width, target.height)
        if (!rect.contains(bounds)) { toast("请完整显示蓝色测试区域"); return }
        TouchAccessibilityService.executionEnabled = true
        val callback: (Boolean) -> Unit = { ok ->
            TouchAccessibilityService.executionEnabled = false
            gestureStatus.text = if (ok) "系统手势已完成，请检查蓝色区域计数" else "手势失败或取消"
        }
        if (swipe) service.swipe(x - target.width / 4f, y, x + target.width / 4f, y, callback)
        else service.tap(x, y, callback)
    }
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7001) return
        if (resultCode == RESULT_OK && data != null) {
            val request = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            try { startForegroundService(request) } catch (e: Exception) { toast("采集服务启动失败：" + e.message) }
        } else toast("未获得截图授权")
    }
    override fun onResume() { super.onResume(); handler.removeCallbacks(refresh); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); super.onDestroy() }
}
