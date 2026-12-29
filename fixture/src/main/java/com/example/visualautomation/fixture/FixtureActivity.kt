package com.example.visualautomation.fixture

import android.app.Activity
import android.content.Intent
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
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Separate original test packages, no network, advertising, points, real media, or accounts.
 * Page transitions happen only through ordinary UI gestures or a local test timer.
 */
class FixtureActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val isAlphaFixture get() = packageName.endsWith(".alpha")
    private lateinit var root: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var message: TextView
    private lateinit var target: TextView
    private var scene = ""
    private var touchY = 0f
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ink = Color.rgb(25, 45, 63)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (isAlphaFixture) Color.rgb(235, 244, 249) else Color.rgb(244, 240, 250))
            setPadding(dp(20), dp(32), dp(20), dp(32))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(dp(20), insets.systemWindowInsetTop + dp(24), dp(20), insets.systemWindowInsetBottom + dp(20))
                insets
            }
        }
        fun text(value: String, size: Float, bold: Boolean = false): TextView =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(ink)
                if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(9), dp(5), dp(9))
                root.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        text("独立跨屏测试", 22f, true)
        text(if (isAlphaFixture) "应用甲 · 独立进程" else "应用乙 · 独立进程", 16f)
        titleView = text("", 30f, true)
        message = text("", 18f).apply { minHeight = dp(92) }
        target = TextView(this).apply {
            textSize = 23f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(if (isAlphaFixture) Color.rgb(31, 100, 135) else Color.rgb(94, 67, 145))
                cornerRadius = dp(16).toFloat()
            }
            root.addView(this, LinearLayout.LayoutParams(-1, dp(144)).apply { topMargin = dp(18) })
        }
        root.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        text("本地测试，不连接第三方平台", 14f)
        setContentView(root)
        reset(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reset(intent)
    }

    private fun reset(i: Intent) {
        if (isAlphaFixture) {
            if (i.getBooleanExtra("review", false)) review() else beginAlpha()
        } else beginBeta()
    }

    private fun clear(marker: String, description: String, action: String) {
        handler.removeCallbacksAndMessages(null)
        scene = marker
        titleView.text = marker
        message.text = description
        target.text = action
        target.visibility = if (action.isEmpty()) View.INVISIBLE else View.VISIBLE
        target.setOnTouchListener(null)
        target.setOnClickListener(null)
        target.setOnLongClickListener(null)
        target.isClickable = false
        target.isLongClickable = false
    }

    private fun launch(other: String, review: Boolean = false) {
        try {
            startActivity(Intent().setClassName(other, "com.example.visualautomation.fixture.FixtureActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("review", review))
        } catch (_: Exception) {
            clear("测试应用启动失败", "请安装本次构建配套的两个测试应用。", "")
        }
    }

    private fun beginAlpha() {
        clear("测试甲起点", "按下测试按钮将实际切换到另一个独立安装的安卓应用。", "打开第二测试应用")
        target.setOnClickListener { launch("com.example.visualautomation.fixture.beta") }
    }

    private fun beginBeta() {
        clear("测试乙登记", "验证长按手势，只使用虚构文字，未读取任何剪贴板。", "长按示例文本")
        target.setOnLongClickListener { gesturePage(); true }
    }

    private fun gesturePage() {
        clear("测试乙操作", "在下方色块内向上滑动。", "向上滑动")
        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { touchY = event.y; true }
                MotionEvent.ACTION_MOVE -> true
                MotionEvent.ACTION_UP -> {
                    if (touchY - event.y >= dp(35)) clock()
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }

    private fun clock() {
        clear("测试乙计时中", "本地计时测试", "")
        val end = SystemClock.elapsedRealtime() + 6500L
        fun tick() {
            if (scene != "测试乙计时中" || isFinishing) return
            val remaining = end - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                clear("测试乙结束", "计时结束，测试第二次实际跨应用切换。", "返回第一测试应用")
                target.setOnClickListener { launch("com.example.visualautomation.fixture.alpha", true); finish() }
            } else {
                message.text = "本地计时剩余 " + ((remaining + 999L) / 1000L) + " 秒"
                handler.postDelayed({ tick() }, 250)
            }
        }
        tick()
    }

    private fun review() {
        clear("测试甲核对", "验证已从独立的第二个应用返回；仅记录本地测试结果。", "保存本地记录")
        target.setOnClickListener {
            getPreferences(MODE_PRIVATE).edit().putBoolean("test_completed", true).apply()
            clear("测试甲完成", "最后验证真实 Android 系统桌面。", "返回系统桌面")
            target.setOnClickListener {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
