package com.example.visualautomation

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.view.accessibility.AccessibilityManager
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
    private var permissionDialog: AlertDialog? = null
    private var returnFromSettings = -1
    private var pendingNotification = false
    private var firstGuide = false
    private var projectionFromGuide = false
    private var activityResumed = false
    private val refresh = object : Runnable {
        override fun run() {
            val s = CaptureService.instance
            val touch = TouchAccessibilityService.instance != null
            status.text = CaptureService.lastStatus
            info.text = "无障碍：" + (if (touch) "已连接（仅手势）" else if (touchEnabledInSettings()) "已开启，连接中" else "未开启") +
                "  |  已接收帧：" + (s?.frameCount ?: 0) +
                "\n通知：" + (if (notificationsEnabled()) "已允许" else "未允许") +
                "  |  截图：" + (if (s?.ready == true) "已授权（连接中）" else "采集未连接") +
                "\n窗口校验：" + (if (WindowIdentityService.instance != null) "已连接（可选）" else "未开启（仅事件校验）") +
                "\n运行状态：" + (if (s == null) "未运行" else if (s.paused) "暂停手势" else if (s.ready) "运行中" else "启动中")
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
        body("0.8.11 · 项目导航与桌面窗口校验")
        status = body(CaptureService.lastStatus).apply { textSize = 17f }
        info = body("")
        button("查看最近一次报警（原因与识别证据）") { showDiagnosticReport() }
        button("我已确认异常，恢复待机") { service()?.resume() }
        body("普通报警只响一次、暂停手势，保留截图和无障碍服务。返回这里恢复待机；系统实际关闭服务时才需重新授权。")
        title("权限与采集")
        button("一键检查并申请权限") { showPermissionGuide(0) }
        button("开启通知权限") { openNotificationPermission(false) }
        button("授权全屏截图并启动") { requestProjection(false) }
        button("打开无障碍设置") { openAccessibilityGuide(false) }
        button("启用可选窗口校验（系统浮层误判）") {
            AlertDialog.Builder(this)
                .setTitle("可选窗口校验")
                .setMessage("用于识别真正获得焦点的应用并检查上层窗口遮挡。Android 会授予读取窗口内容的能力；此服务实际仅在导航期间读取焦点应用包名与窗口区域，不读取控件文字、不执行手势。原有手势服务权限不变。若同意，请在设置中手动开启「视觉自动化窗口校验（可选）」。")
                .setPositiveButton("打开设置") { _, _ -> openAccessibilitySettings(false) }
                .setNegativeButton("暂不开启", null).show()
        }
        button("打开本应用系统详情") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + packageName)))
        }
        button("屏幕常亮设置") { openAwakeSettings(false) }
        body("保持亮屏不等于截图授权或窗口校验。切换其他应用时请启用系统充电时保持唤醒；如果熄屏或锁定则会暂停报警。")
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
        title("桌面应用启动")
        body("填写桌面图标下显示的完整名称，确保两个图标在当前桌面页。选择一次启动后，程序返回系统桌面、截图 OCR 并在唯一匹配时点击一次。打开应用后不会继续操作应用内页面。")
        val names = getPreferences(MODE_PRIVATE)
        fun appNameField(label: String, key: String): EditText {
            body(label)
            return EditText(this).apply {
                hint = "输入桌面显示的完整名称"
                setSingleLine(true)
                filters = arrayOf(android.text.InputFilter.LengthFilter(40))
                setText(names.getString(key, ""))
                setTextColor(Color.rgb(13, 36, 66))
                root.addView(this, LinearLayout.LayoutParams(-1, -2))
            }
        }
        val nameA = appNameField("软件 A", "desktop_app_a")
        val nameB = appNameField("软件 B", "desktop_app_b")
        fun saveNames() {
            names.edit().putString("desktop_app_a", nameA.text.toString().trim())
                .putString("desktop_app_b", nameB.text.toString().trim()).apply()
        }
        button("回桌面并打开软件 A") { saveNames(); startDesktopOpen(nameA.text.toString().trim(), true) }
        button("回桌面并打开软件 B") { saveNames(); startDesktopOpen(nameB.text.toString().trim()) }
        body("启动前请收起输入法键盘。找不到目标名称、识别重复或离开桌面，程序会停止并报警。")
        title("单次项目导航")
        body("单次项目导航：保存二维码后打开软件 B。如果 B 为微信桌面扫一扫，动态识别相册中的本次二维码，再识别两种小程序导航与编号登录界面。不会操作广告、签到、答题奖励或任务提交。")
        body("小程序编号（可选，仅本次使用；不写入设置）")
        val number = EditText(this).apply {
            hint = "填写你自己的数字编号（留空则停在登录界面）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(24))
            root.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        button("开始项目导航（扫码并进入登录）") {
            saveNames()
            confirmProjectNavigation(nameA.text.toString().trim(), nameB.text.toString().trim(), number.text.toString().trim())
        }
        title("真实跨应用测试")
        body("安装本版本配套的两个独立测试应用后，可以在后台实际跨应用执行截图识别、点击、长按、滑动和返回 Android 系统桌面。仅限同次构建签名的测试应用。")
        button("启动真实跨 APP 测试") { startCrossAppTest() }
        title("离线全自动演练")
        body("通过模拟桌面、测试卡片、两种登记页面及本地计时，验证截图识别、实际单击、长按、滑动、页面切换和异常报警。不访问真实应用、相册、账号或广告服务。")
        button("运行两类模拟流程（2 项）") { startLocalDemo(2) }
        button("运行全部模拟流程（6 项）") { startLocalDemo(6) }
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
        button("测试小范围随机点击（仅本应用）") { testGesture(false) }
        button("执行一次模拟滑动") { testGesture(true) }
        body("跨应用导航只在选定前台范围内进行。识别截图在本机处理，例外报警图存应用私有目录；不要用于未经授权的场景。")
        setContentView(scroll)
        firstGuide = !getPreferences(MODE_PRIVATE).getBoolean("permission_guide_021", false)
    }
    private fun notificationsEnabled(): Boolean =
        getSystemService(NotificationManager::class.java).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    // Only inspect this application's own service status, never other apps' controls or content.
    private fun touchEnabledInSettings(): Boolean {
        if (TouchAccessibilityService.instance != null) return true
        val own = ComponentName(this, TouchAccessibilityService::class.java)
        return try {
            val manager = getSystemService(AccessibilityManager::class.java)
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                val si = info.resolveInfo.serviceInfo
                ComponentName(si.packageName, si.name) == own
            }
        } catch (_: Exception) { false }
    }

    private fun showPermissionGuide(step: Int) {
        if (isFinishing || isDestroyed || !activityResumed) return
        permissionDialog?.dismiss()
        when (step) {
            0 -> {
                if (notificationsEnabled()) { showPermissionGuide(1); return }
                showStep("权限设置 1/4 · 通知",
                    "通知用于显示截图运行状态。你可在系统弹窗中允许或拒绝。报警声音和本地诊断独立于弹出通知。",
                    "申请通知", { openNotificationPermission(true) },
                    "暂不允许", { showPermissionGuide(1) })
            }
            1 -> {
                if (touchEnabledInSettings()) { showPermissionGuide(2); return }
                showStep("权限设置 2/4 · 无障碍手势",
                    "请在系统无障碍设置中进入已安装的服务（或已下载的应用），找到「视觉自动化手势服务」（也可能显示为「视觉自动化」），开启并确认后返回本应用。此服务用于用户触发的手势与跨应用测试，不读取其他应用控件；只用前台测试应用身份作安全检查。",
                    "打开无障碍设置", { openAccessibilitySettings(true) },
                    "稍后开启", { showPermissionGuide(2) })
            }
            2 -> {
                showStep("权限设置 3/4 · 屏幕常亮",
                    "本应用可见时自动保持常亮。跨应用测试建议接通电源并在开发者选项中开启「充电时保持唤醒」；系统不一定允许程序直接修改该设置。熄屏会暂停报警。",
                    "打开常亮设置", { openAwakeSettings(true) },
                    "稍后设置", { showPermissionGuide(3) })
            }
            3 -> {
                if (CaptureService.instance?.ready == true) { finishPermissionGuide(); return }
                showStep("权限设置 4/4 · 屏幕截图",
                    "允许后，本次会话会获取屏幕画面供截图与本地 OCR 测试。请勿在显示密码或支付等敏感信息时采集。系统会询问是否共享屏幕，选择允许后开始；可随时停止。",
                    "申请截图授权", { requestProjection(true) },
                    "暂不采集", { finishPermissionGuide() })
            }
            else -> finishPermissionGuide()
        }
    }

    private fun showStep(title: String, message: String, primary: String, onPrimary: () -> Unit,
                          secondary: String, onSecondary: () -> Unit) {
        permissionDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(primary) { _, _ -> onPrimary() }
            .setNegativeButton(secondary) { _, _ -> onSecondary() }
            .setNeutralButton("关闭引导") { _, _ -> }
            .create()
        permissionDialog?.show()
    }

    private fun finishPermissionGuide() {
        val note = if (notificationsEnabled()) "通知已允许" else "通知未允许"
        val gesture = if (touchEnabledInSettings()) "无障碍已开启" else "无障碍未开启"
        val capture = if (CaptureService.instance?.ready == true) "截图已授权" else "截图尚未授权"
        toast("权限检查完成：" + note + "；" + gesture + "；" + capture)
    }

    private fun openNotificationPermission(fromGuide: Boolean) {
        if (notificationsEnabled()) {
            if (fromGuide) showPermissionGuide(1) else toast("通知权限已允许")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            (!getPreferences(MODE_PRIVATE).getBoolean("notification_requested", false) ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            pendingNotification = fromGuide
            getPreferences(MODE_PRIVATE).edit().putBoolean("notification_requested", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7002)
        } else {
            returnFromSettings = if (fromGuide) 0 else -1
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (_: Exception) {
                returnFromSettings = -1
                toast("请在系统设置的应用详情中开启通知")
                if (fromGuide) handler.post { showPermissionGuide(1) }
            }
        }
    }

    private fun openAccessibilityGuide(fromGuide: Boolean) {
        if (fromGuide) { openAccessibilitySettings(true); return }
        AlertDialog.Builder(this)
            .setTitle("开启视觉自动化手势服务")
            .setMessage("进入无障碍的已安装服务或已下载应用，找到「视觉自动化手势服务」（部分手机显示「视觉自动化」）。系统要求由你手动开启和确认。")
            .setPositiveButton("打开设置") { _, _ -> openAccessibilitySettings(false) }
            .setNegativeButton("取消", null).show()
    }

    private fun openAccessibilitySettings(fromGuide: Boolean) {
        returnFromSettings = if (fromGuide) 1 else -1
        try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        catch (_: Exception) {
            returnFromSettings = -1
            toast("请手动进入系统设置 → 无障碍 → 已安装服务")
            if (fromGuide) handler.post { showPermissionGuide(2) }
        }
    }

    private fun openAwakeSettings(fromGuide: Boolean) {
        returnFromSettings = if (fromGuide) 2 else -1
        toast("请在开发者选项中开启充电时保持唤醒")
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
        catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
            catch (_: Exception) {
                returnFromSettings = -1
                if (fromGuide) handler.post { showPermissionGuide(3) }
            }
        }
    }

    private fun requestProjection(fromGuide: Boolean) {
        if (CaptureService.instance != null) {
            toast("截图服务已存在，可在主界面停止后重新授权")
            if (fromGuide) finishPermissionGuide()
            return
        }
        projectionFromGuide = fromGuide
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            val request = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                else manager.createScreenCaptureIntent()
            startActivityForResult(request, 7001)
        } catch (e: Exception) {
            projectionFromGuide = false
            toast("无法打开屏幕授权：" + e.message)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 7002) return
        if (!notificationsEnabled()) toast("通知未开启；可以稍后在权限引导中重新设置")
        if (pendingNotification) {
            pendingNotification = false
            handler.postDelayed({ showPermissionGuide(1) }, 450)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    private fun service(): CaptureService? {
        val s = CaptureService.instance
        if (s == null || !s.ready) { toast("请先开启屏幕截图授权"); return null }
        return s
    }
    private fun confirmProjectNavigation(a: String, b: String, number: String) {
        if (!DesktopNameRules.valid(a) || !DesktopNameRules.valid(b) ||
            DesktopNameRules.normalized(a) == DesktopNameRules.normalized(b)) {
            toast("请先填写不同的两个桌面名称"); return
        }
        if(number.isNotEmpty() && !number.matches(Regex("[0-9]{1,24}"))){
            toast("请输入正确的纯数字编号或留空");return
        }
        AlertDialog.Builder(this)
            .setTitle("开始一次项目导航")
            .setMessage("程序仅打开当前项目、保存二维码并打开软件 B。若 B 是微信扫一扫，则尝试匹配相册二维码、进入已知小程序的编号登录；填写编号时，你同意本次将该编号复制到系统剪贴板并在核验后确认。你已阅读此前的第三方服务与隐私财产安全免责声明并同意点我已知晓。未知或安全提示会暂停；不会签到、答题、操作广告或提交任务。")
            .setPositiveButton("我已阅读，开始导航") { _, _ ->
                handler.postDelayed({ launchProjectNavigation(a, b, number) }, 350L)
            }
            .setNegativeButton("取消", null).show()
    }

    // Installed launcher identity is used only to restrict the navigation to the selected app.
    // The position and every action target are still found from screenshots.
    @Suppress("DEPRECATION")
    private fun uniqueLauncherPackage(label: String): String? = try {
        val pm = packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        list.filter { DesktopNameRules.normalized(it.loadLabel(pm).toString()) == DesktopNameRules.normalized(label) }
            .map { it.activityInfo.packageName }.distinct().singleOrNull()
    } catch (_: Exception) { null }

    private fun launchProjectNavigation(a: String, b: String, number: String) {
        if (!activityResumed || !hasWindowFocus()) { toast("请关闭键盘并返回本界面后重试"); return }
        val s = service() ?: return
        if (s.paused) { toast("请先人工确认恢复"); return }
        val touch = TouchAccessibilityService.instance ?: run { toast("请开启无障碍手势服务"); return }
        val pkg = uniqueLauncherPackage(a)
        if (pkg == null) {
            toast("无法唯一确认软件 A 的安装身份，请检查桌面显示名称"); return
        }
        if (!touch.armNavigationTarget(pkg)) {
            toast("无法确认软件 A 的操作范围，请重新打开主程序"); return
        }
        if (DesktopNameRules.normalized(b) == "扫一扫" && number.isNotEmpty()) {
            try {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                    android.content.ClipData.newPlainText("本次小程序编号",number))
            } catch (_: Exception) {
                touch.clearNavigationTarget()
                toast("无法准备本次编号的剪贴板，请检查后重试");return
            }
        }
        if (!s.startProjectNavigation(a, b, number)) {
            touch.clearNavigationTarget()
            toast("无法开始导航，请停止其他任务并检查权限"); return
        }
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { s.projectLaunchFailed(); toast("系统无法返回桌面") }
    }

    private fun startDesktopOpen(name: String, useIcon: Boolean = false) {
        if (!DesktopNameRules.valid(name)) { toast("请先输入完整的软件名称"); return }
        val s = service() ?: return
        if (s.paused) { toast("请先人工确认恢复"); return }
        val touch = TouchAccessibilityService.instance
        if (touch == null) { toast("请开启无障碍手势服务"); return }
        if (!hasWindowFocus() || touch.scope != CrossScope.OWN) {
            toast("请收起键盘，回到本应用主界面再试"); return
        }
        if (!s.startDesktopOpen(name, useIcon)) { toast("无法启动桌面识别，请检查服务是否正在运行其他任务"); return }
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { s.desktopLaunchFailed(); toast("系统无法返回桌面") }
    }
    private fun startCrossAppTest() {
        val s = service() ?: return
        if (s.paused) { toast("请先人工确认恢复"); return }
        if (TouchAccessibilityService.instance == null) {
            toast("请开启无障碍手势服务"); return
        }
        if (!CrossTargets.installedAndTrusted(this, CrossTargets.A) ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.B)) {
            toast("请安装本次构建配套的跨屏测试甲、跨屏测试乙两个应用（签名须一致）"); return
        }
        if (!s.startCrossAppTest()) { toast("无法启动测试，请检查截图服务和运行状态"); return }
        try { startActivity(CrossTargets.launchAlpha()) }
        catch (_: Exception) { s.crossLaunchFailed(); toast("无法打开测试甲") }
    }
    private fun startLocalDemo(count: Int) {
        val s = service() ?: return
        if (s.paused) { toast("请先人工确认恢复"); return }
        if (TouchAccessibilityService.instance == null) {
            toast("请先授权并开启无障碍手势服务"); return
        }
        startActivity(Intent(this, LocalDemoActivity::class.java).putExtra("demo_count", count))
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
        else {
            val dx = target.width * 0.08f * (kotlin.random.Random.nextFloat() * 2f - 1f)
            val dy = target.height * 0.08f * (kotlin.random.Random.nextFloat() * 2f - 1f)
            service.tap(x + dx, y + dy, callback)
        }
    }
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 7001) return
        val fromGuide = projectionFromGuide
        projectionFromGuide = false
        if (resultCode == RESULT_OK && data != null) {
            val request = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            try { startForegroundService(request) } catch (e: Exception) { toast("采集服务启动失败：" + e.message) }
        } else toast("未获得截图授权，可以稍后主动重新申请")
        if (fromGuide && resultCode == RESULT_OK) toast("已确认截图授权；请查看主界面的运行状态")
    }
    private fun showDiagnosticReport() {
        val report = CaptureService.lastDiagnostic.ifBlank {
            try {
                java.io.File(filesDir, "last_anomaly.txt").readText()
            } catch (_: Exception) { "" }
        }
        if (report.isBlank()) { toast("暂无报警记录"); return }
        val contents = TextView(this).apply {
            text = report; textSize = 14f; setTextIsSelectable(true)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val scroll = ScrollView(this).apply { addView(contents) }
        AlertDialog.Builder(this).setTitle("最近一次报警诊断").setView(scroll)
            .setNeutralButton("复制诊断报告") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("报警诊断", report))
                toast("诊断报告已复制")
            }
            .setPositiveButton("关闭", null).show()
    }

    private fun openDiagnosticFromIntent() {
        if (intent?.action == CaptureService.ACTION_VIEW_DIAGNOSTIC) {
            intent.action = null
            handler.post { if (!isFinishing) showDiagnosticReport() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (activityResumed) openDiagnosticFromIntent()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        openDiagnosticFromIntent()
        handler.removeCallbacks(refresh); handler.post(refresh)
        if (firstGuide) {
            firstGuide = false
            getPreferences(MODE_PRIVATE).edit().putBoolean("permission_guide_021", true).apply()
            handler.postDelayed({ showPermissionGuide(0) }, 600)
        } else if (returnFromSettings >= 0) {
            val completedStep = returnFromSettings
            returnFromSettings = -1
            handler.postDelayed({
                when (completedStep) {
                    0 -> { if (!notificationsEnabled()) toast("通知尚未允许"); showPermissionGuide(1) }
                    1 -> { if (!touchEnabledInSettings()) toast("无障碍服务尚未启用，可稍后重新开启"); showPermissionGuide(2) }
                    2 -> showPermissionGuide(3)
                }
            }, 600)
        }
    }
    override fun onPause() { activityResumed = false; TouchAccessibilityService.executionEnabled = false; handler.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { permissionDialog?.dismiss(); handler.removeCallbacksAndMessages(null); super.onDestroy() }
}

