package com.example.visualautomation

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Original, offline fixture only. The renderer knows the mock state; the
 * separate runner is never given that state or any button reference.
 */
class LocalDemoActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var heading: TextView
    private lateinit var description: TextView
    private lateinit var actionView: TextView
    private lateinit var progress: TextView
    private lateinit var status: TextView
    private var page = DemoPage.DESK
    private var completed = 0
    private var total = 2
    private var secondTimer = false
    private var active = true
    private var started = false
    private var touchDown = 0f
    private var runner: LocalDemoRunner? = null

    private val branchB get() = completed % 2 == 1
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        total = if (intent.getIntExtra("demo_count", 2) == 6) 6 else 2
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(240, 245, 250))
            setPadding(dp(20), dp(30), dp(20), dp(30))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(dp(20), insets.systemWindowInsetTop + dp(20),
                    dp(20), insets.systemWindowInsetBottom + dp(16))
                insets
            }
        }
        fun text(label: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(this).apply {
                text = label; textSize = size; setTextColor(color)
                if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                root.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        val ink = Color.rgb(19, 43, 65)
        text(DemoFlow.WATERMARK, 21f, Color.rgb(25, 110, 103), true)
        progress = text("", 16f, ink)
        heading = text("", 29f, ink, true)
        description = text("", 18f, Color.rgb(67, 85, 107)).apply {
            minHeight = dp(84)
        }
        actionView = TextView(this).apply {
            textSize = 23f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.rgb(32, 97, 145)); cornerRadius = dp(18).toFloat()
            }
            val lp = LinearLayout.LayoutParams(-1, dp(140)).apply {
                topMargin = dp(12); bottomMargin = dp(12)
            }
            root.addView(this, lp)
        }
        root.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        status = text("等待开始", 15f, ink)
        Button(this).apply {
            text = "停止演练并返回"; isAllCaps = false
            setOnClickListener {
                active = false
                runner?.stop("用户停止离线演练")
                finish()
            }
            root.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)
        render(DemoPage.DESK)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !started && active) {
            started = true
            handler.postDelayed({
                if (!active || !hasWindowFocus()) return@postDelayed
                val service = CaptureService.instance
                val token = service?.beginLocalDemo()
                if (service == null || token == null || TouchAccessibilityService.instance == null) {
                    status.text = "请先开启截图和无障碍权限，再重新演练"
                    if (service != null && token != null) service.endLocalDemo(token, "权限不足，演练未启动", false)
                    return@postDelayed
                }
                val newRunner = LocalDemoRunner(this, service, token,
                    canRun = { active && hasWindowFocus() && !isFinishing },
                    showStatus = { status.text = it })
                runner = newRunner
                newRunner.start()
            }, 350L)
        } else if (!hasFocus && started && runner?.running == true) {
            active = false
            runner?.stop("演练窗口失去焦点，停止手势", true)
        }
    }

    private fun render(next: DemoPage) {
        if (!active) return
        page = next
        heading.text = next.marker
        progress.text = "模拟项目 " + (completed + 1).coerceAtMost(total) + " / " + total + " · 已保存 " + completed
        description.text = when (next) {
            DemoPage.DESK, DemoPage.DESK_SCAN, DemoPage.DESK_RESULT -> "这是演练内部的虚拟桌面，不打开真实应用。"
            DemoPage.LIST -> "仅当前演练可进入。每完成一次，推进一项模拟记录。"
            DemoPage.NOTICE -> "所有页面与计时都是自主生成的本地测试，无广告、无积分、无网络请求。"
            DemoPage.DETAIL, DemoPage.SAVE, DemoPage.SAVED -> "使用虚构测试卡片验证长按、弹窗及手势。"
            DemoPage.SCAN, DemoPage.GALLERY -> "这里是虚构图像选择器，不访问真实相册或摄像头。"
            DemoPage.LOGIN, DemoPage.PASTE, DemoPage.FILLED -> "演练字段使用虚构标记，不读取真实剪贴板或账号。"
            DemoPage.A_START, DemoPage.A_MENU -> "分支一：页面识别与登记。"
            DemoPage.B_START, DemoPage.B_MENU -> "分支二：示例选项与登记。"
            DemoPage.QUALIFY_WAIT, DemoPage.TIMER_WAIT -> "本地时钟正在运行，等待页面自行切换。"
            DemoPage.REVIEW -> "保存本地演练记录，不提交到任何平台。"
            DemoPage.DONE -> "两类界面分支已按模拟项目顺序运行。已保存 " + completed + " 项本地记录。"
            else -> "演练流程验证：仅进行本地状态转换。"
        }
        actionView.setOnTouchListener(null)
        actionView.setOnClickListener(null)
        actionView.setOnLongClickListener(null)
        actionView.isClickable = false
        actionView.isLongClickable = false
        actionView.visibility = if (next.gesture == DemoGesture.END || next.gesture == DemoGesture.WAIT) View.INVISIBLE else View.VISIBLE
        actionView.text = next.action
        when (next.gesture) {
            DemoGesture.TAP -> actionView.setOnClickListener { advance() }
            DemoGesture.LONG_PRESS -> actionView.setOnLongClickListener { advance(); true }
            DemoGesture.SWIPE -> actionView.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { touchDown = e.y; true }
                    MotionEvent.ACTION_MOVE -> true
                    MotionEvent.ACTION_UP -> { if (touchDown - e.y >= dp(35)) advance(); true }
                    MotionEvent.ACTION_CANCEL -> true
                    else -> true
                }
            }
            DemoGesture.WAIT -> startLocalClock(next)
            DemoGesture.END -> Unit
        }
    }

    private fun startLocalClock(waiting: DemoPage) {
        val target = SystemClock.elapsedRealtime() + if (waiting == DemoPage.QUALIFY_WAIT) 5000L else 6000L
        fun tick() {
            if (!active || page != waiting || runner?.running != true) return
            val left = target - SystemClock.elapsedRealtime()
            if (left <= 0L) {
                render(if (waiting == DemoPage.QUALIFY_WAIT) DemoPage.QUALIFY_READY else DemoPage.TIMER_END)
                return
            }
            description.text = "本地计时演练，剩余 " + ((left + 999L) / 1000L) + " 秒"
            handler.postDelayed({ tick() }, 250L)
        }
        tick()
    }

    private fun advance() {
        if (!active || runner?.running != true) return
        val next = when (page) {
            DemoPage.DESK -> DemoPage.LIST
            DemoPage.LIST -> { secondTimer = false; DemoPage.NOTICE }
            DemoPage.NOTICE -> DemoPage.DETAIL
            DemoPage.DETAIL -> DemoPage.SAVE
            DemoPage.SAVE -> DemoPage.SAVED
            DemoPage.SAVED -> DemoPage.DESK_SCAN
            DemoPage.DESK_SCAN -> DemoPage.SCAN
            DemoPage.SCAN -> DemoPage.GALLERY
            DemoPage.GALLERY -> if (branchB) DemoPage.B_START else DemoPage.A_START
            DemoPage.A_START -> DemoPage.A_MENU
            DemoPage.B_START -> DemoPage.B_MENU
            DemoPage.A_MENU, DemoPage.B_MENU -> DemoPage.LOGIN
            DemoPage.LOGIN -> DemoPage.PASTE
            DemoPage.PASTE -> DemoPage.FILLED
            DemoPage.FILLED -> if (branchB) DemoPage.B_CHECK else DemoPage.A_CHECK
            DemoPage.A_CHECK, DemoPage.QUALIFY_READY, DemoPage.B_SECOND -> DemoPage.TIMER_CONFIRM
            DemoPage.B_CHECK -> DemoPage.QUALIFY_WAIT
            DemoPage.TIMER_CONFIRM -> DemoPage.TIMER_WAIT
            DemoPage.TIMER_END -> if (branchB && !secondTimer) {
                secondTimer = true; DemoPage.B_SECOND
            } else DemoPage.FINISH
            DemoPage.FINISH -> DemoPage.DESK_RESULT
            DemoPage.DESK_RESULT -> DemoPage.REVIEW
            DemoPage.REVIEW -> {
                completed++
                if (completed >= total) DemoPage.DONE else DemoPage.LIST
            }
            else -> return
        }
        render(next)
    }

    override fun onPause() {
        active = false
        if (runner?.running == true) runner?.stop("演练已离开前台，停止手势", true)
        super.onPause()
    }

    override fun onDestroy() {
        active = false
        runner?.dispose()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
