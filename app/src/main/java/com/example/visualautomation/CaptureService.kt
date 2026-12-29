package com.example.visualautomation

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.ImageReader
import android.media.ToneGenerator
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import java.nio.ByteBuffer

class CaptureService : Service() {
    companion object {
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val ACTION_PAUSE = "com.example.visualautomation.PAUSE"
        const val ACTION_RESUME = "com.example.visualautomation.RESUME"
        const val ACTION_VIEW_DIAGNOSTIC = "com.example.visualautomation.VIEW_DIAGNOSTIC"
        @Volatile var lastDiagnostic = ""
            private set
        const val ACTION_STOP = "com.example.visualautomation.STOP"
        @Volatile var instance: CaptureService? = null
            private set
        var lastStatus = "尚未启动截图服务"
            private set
        var latestPreview: Bitmap? = null
            private set
        var lastOcr = ""
            private set
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private var frame: Bitmap? = null
    private var frameTime = 0L
    private var projectSamplingMs = 1000L
    private val alarmEpisode = AlarmEpisode()
    private var lastImageTime = 0L
    private var width = 0
    private var height = 0
    private var density = 0
    private var generation = 0
    private var localDemoStartedAt = 0L
    private var crossRunner: CrossAppRunner? = null
    private var desktopRunner: DesktopOpenRunner? = null
    private var projectRunner: ProjectNavigationRunner? = null
    private var destroyed = false
    private var projectionRevoked = false
    private var ocrBusy = false
    private var monitoring = false
    private var expected = ""
    private var failures = 0
    private var severe = false
    var paused = false
        private set
    var frameCount = 0L
        private set
    val ready get() = display != null && !destroyed && !projectionRevoked

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                ACTION_PAUSE -> pause()
                ACTION_RESUME -> resume()
                Intent.ACTION_SCREEN_OFF -> {
                    if (ready) alarm("屏幕已熄灭，必须人工确认", true, frame)
                }
            }
        }
    }
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!destroyed) {
                projectionRevoked = true
                alarm("Android 系统已停止屏幕采集，请重新授权", true, frame)
                stopSelf()
            }
        }
        override fun onCapturedContentResize(w: Int, h: Int) {
            if (Build.VERSION.SDK_INT >= 34 && w > 0 && h > 0 && !destroyed && display != null) {
                resize(w, h)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capture", "运行状态", NotificationManager.IMPORTANCE_LOW))
        // Keep the existing low-priority capture status; never post a heads-up alarm window.
        manager.cancel(101)
        val filter = IntentFilter().apply { addAction(ACTION_PAUSE); addAction(ACTION_RESUME); addAction(Intent.ACTION_SCREEN_OFF) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (projection != null) return START_NOT_STICKY
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            else intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (data == null || intent?.getIntExtra(EXTRA_RESULT_CODE, 0) != Activity.RESULT_OK) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            val notification = runningNotification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(100, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else startForeground(100, notification)
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = manager.getMediaProjection(Activity.RESULT_OK, data) ?: error("未获得屏幕采集")
            projection = p
            p.registerCallback(projectionCallback, handler)
            val metrics = screenMetrics()
            density = metrics.densityDpi
            width = metrics.widthPixels.coerceAtLeast(1)
            height = metrics.heightPixels.coerceAtLeast(1)
            reader = newReader(width, height)
            display = p.createVirtualDisplay("VisualAutomationCapture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler)
            updateStatus("截图服务运行中；请在测试页手动开启识别")
        } catch (e: Exception) {
            alarm("屏幕采集启动失败：" + (e.message ?: e.javaClass.simpleName), true, null)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun screenMetrics(): DisplayMetrics = DisplayMetrics().also {
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(it)
    }

    private fun copyCapturedImage(im: android.media.Image, now: Long) {
        val plane = im.planes[0]
        val w0 = im.width
        val h0 = im.height
        val rowBytes = w0 * 4
        if (plane.pixelStride != 4 || plane.rowStride < rowBytes) return
        val packed = ByteBuffer.allocateDirect(rowBytes * h0)
        val pixels = plane.buffer.duplicate()
        for (y in 0 until h0) {
            pixels.limit(plane.buffer.limit())
            pixels.position(y * plane.rowStride)
            pixels.limit(y * plane.rowStride + rowBytes)
            packed.put(pixels)
        }
        packed.rewind()
        val next = Bitmap.createBitmap(w0, h0, Bitmap.Config.ARGB_8888)
        next.copyPixelsFromBuffer(packed)
        frame?.recycle()
        frame = next
        frameTime = now
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        // Keep one pending image while still draining new frames during the launcher animation.
        return ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 4).apply {
            val owner = this
            var pending: android.media.Image? = null
            var capturedAt = 0L
            var pendingEpoch = 0L
            val flush = Runnable {
                val image = pending
                pending = null
                if (image != null) try {
                    image.use {
                        val touch = TouchAccessibilityService.instance
                        if (!destroyed && reader === owner && touch?.standaloneDesktopActive == true &&
                            touch.standaloneDesktopEpoch == pendingEpoch && capturedAt > frameTime)
                            copyCapturedImage(it, capturedAt)
                    }
                } catch (_: Exception) {
                    if (!destroyed && reader === owner && !severe) alarm("桌面截图读取失败",true,null)
                }
            }
            setOnImageAvailableListener({ source ->
                try {
                    val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                    if (destroyed || source !== reader) { image.close(); return@setOnImageAvailableListener }
                    frameCount++
                    val now = SystemClock.elapsedRealtime()
                    lastImageTime = now
                    val touch = TouchAccessibilityService.instance
                    if (touch?.standaloneDesktopActive == true) {
                        val epoch = touch.standaloneDesktopEpoch
                        if (pending == null || pendingEpoch != epoch) {
                            handler.removeCallbacks(flush)
                            handler.postDelayed(flush, maxOf(300L, epoch + 650L - now))
                        }
                        pending?.close()
                        pending = image
                        pendingEpoch = epoch
                        capturedAt = now
                    } else image.use {
                        if (now - frameTime >= projectSamplingMs || frame == null) copyCapturedImage(it, now)
                    }
                } catch (_: Exception) {
                    if (!destroyed && source === reader && !severe) alarm("截图帧读取失败", true, null)
                }
            }, handler)
        }
    }
    private fun resize(w: Int, h: Int) {
        if (w == width && h == height) return
        try {
            val old = reader
            val replacement = newReader(w, h)
            display?.setSurface(null)
            display?.resize(w, h, density)
            display?.setSurface(replacement.surface)
            reader = replacement
            old?.close()
            width = w; height = h
            frame?.recycle(); frame = null
        } catch (e: Exception) { alarm("屏幕尺寸变化处理失败", true, null) }
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Build.VERSION.SDK_INT < 34 && ready) {
            val m = screenMetrics()
            resize(m.widthPixels, m.heightPixels)
        }
    }
    private fun screenUsable(): Boolean = ready &&
        getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    // Offline fixture capture. Tokens invalidate on pause, lock, stop or mode change.
    internal fun beginLocalDemo(): Int? {
        if (!screenUsable() || severe || paused) return null
        monitoring = false
        failures = 0
        alarmEpisode.recover()
        projectSamplingMs = 1000L
        TouchAccessibilityService.executionEnabled = false
        localDemoStartedAt = SystemClock.elapsedRealtime()
        val ticket = ++generation
        updateStatus("离线手势演练进行中")
        return ticket
    }

    internal fun isLocalDemoActive(ticket: Int): Boolean =
        !destroyed && !severe && ticket == generation && screenUsable()

    internal fun copyLocalDemoFrame(ticket: Int): Bitmap? {
        if (!isLocalDemoActive(ticket) || frameTime < localDemoStartedAt) return null
        return try { frame?.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
    }

    internal fun localDemoRetry(ticket: Int, detail: String) {
        if (!isLocalDemoActive(ticket)) return
        // Stay paused while re-recognizing; no gestures until successful recovery.
        alarm("离线演练：" + detail + "；暂停手势并复核", false, null, true)
    }

    internal fun recoverLocalDemo(ticket: Int): Boolean {
        if (!isLocalDemoActive(ticket)) return false
        if (paused) {
            paused = false
            alarmEpisode.recover()
            getSystemService(NotificationManager::class.java).cancel(101)
            updateStatus("离线手势演练恢复")
        }
        return true
    }

    internal fun endLocalDemo(ticket: Int, result: String, failed: Boolean) {
        if (ticket != generation || destroyed) return
        TouchAccessibilityService.executionEnabled = false
        if (failed) {
            alarm("离线演练：" + result, true, null)
        } else {
            ++generation
            paused = false
            alarmEpisode.recover()
            monitoring = false
            getSystemService(NotificationManager::class.java).cancel(101)
            updateStatus(result)
        }
    }

    internal fun startCrossAppTest(): Boolean {
        if (projectRunner?.running == true || desktopRunner?.running == true || crossRunner?.running == true || TouchAccessibilityService.instance == null ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.A) ||
            !CrossTargets.installedAndTrusted(this, CrossTargets.B)) return false
        val ticket = beginLocalDemo() ?: return false
        crossRunner?.dispose()
        val runner = CrossAppRunner(this, ticket)
        crossRunner = runner
        runner.start()
        return true
    }

    internal fun crossStatus(ticket: Int, message: String) {
        if (isLocalDemoActive(ticket)) updateStatus(message)
    }

    internal fun crossLaunchFailed() {
        crossRunner?.stop("无法启动独立测试应用", true)
    }

    internal fun startDesktopOpen(name: String, useIcon: Boolean = false): Boolean {
        if (!DesktopNameRules.valid(name) || projectRunner?.running == true || crossRunner?.running == true ||
            desktopRunner?.running == true || TouchAccessibilityService.instance?.scope != CrossScope.OWN) return false
        val ticket = beginLocalDemo() ?: return false
        desktopRunner?.dispose()
        latestPreview = null
        lastOcr = ""
        projectSamplingMs = 350L
        val runner = DesktopOpenRunner(this, ticket, name, useIcon)
        desktopRunner = runner
        runner.start()
        return true
    }

    internal fun copyDesktopFrame(ticket: Int, homeEpoch: Long): Bitmap? {
        if (!isLocalDemoActive(ticket) || frameTime < homeEpoch || frameTime < localDemoStartedAt ||
            TouchAccessibilityService.instance?.standaloneDesktopCurrent(homeEpoch) != true) return null
        return try { frame?.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
    }

    internal fun recordDesktopObservation(ticket: Int, screen: Bitmap, text: String, epoch: Long) {
        if (!isLocalDemoActive(ticket) || TouchAccessibilityService.instance?.standaloneDesktopCurrent(epoch) != true) return
        latestPreview = try { screen.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
        lastOcr = text
    }

    internal fun desktopFrameEvidence(epoch: Long): String {
        val now = SystemClock.elapsedRealtime()
        fun age(stamp: Long) = if (stamp <= 0L) "尚未收到" else "${(now-stamp).coerceAtLeast(0L)}毫秒前"
        return "累计接收帧：$frameCount；最近原始帧：${age(lastImageTime)}；最近可用截图：${age(frameTime)}" +
            "；截图尺寸：${frame?.width ?: 0}×${frame?.height ?: 0}；" +
            "截图是否晚于桌面确认：${if (epoch > 0L && frameTime >= epoch) "是" else "否或尚未确认"}"
    }

    internal fun endDesktopOpen(ticket: Int, message: String, failed: Boolean, context: FailureContext) {
        if (ticket != generation || destroyed) return
        TouchAccessibilityService.executionEnabled = false
        projectSamplingMs = 1000L
        if (failed) alarm("桌面启动：" + message, true, latestPreview, false, context)
        else {
            ++generation
            paused = false
            alarmEpisode.recover()
            monitoring = false
            getSystemService(NotificationManager::class.java).cancel(101)
            updateStatus(message)
        }
    }

    internal fun desktopLaunchFailed() {
        desktopRunner?.stop("无法返回系统桌面", true)
    }

    internal fun startProjectNavigation(nameA: String, nameB: String, loginNumber: String): Boolean {
        val touch = TouchAccessibilityService.instance ?: return false
        if (!touch.hasNavigationTarget() || touch.scope != CrossScope.OWN ||
            !DesktopNameRules.valid(nameA) || !DesktopNameRules.valid(nameB) ||
            projectRunner?.running == true || desktopRunner?.running == true || crossRunner?.running == true) return false
        val ticket = beginLocalDemo() ?: return false
        projectRunner?.dispose()
        latestPreview = null; lastOcr = ""
        val runner = ProjectNavigationRunner(this, ticket, nameA, nameB, loginNumber)
        projectRunner = runner
        runner.start()
        return true
    }

    internal fun projectFrameStamp() = frameTime

    internal fun setProjectSampling(ticket: Int, millis: Long) {
        if (ticket == generation && !destroyed) projectSamplingMs = millis.coerceIn(350L, 3000L)
    }

    internal fun copyProjectFrame(ticket: Int, desktop: Boolean, epoch: Long, notBefore: Long): Bitmap? {
        val touch = TouchAccessibilityService.instance ?: return null
        val good = if (desktop) touch.standaloneDesktopCurrent(epoch) && frameTime > epoch
            else touch.navigationForeground && touch.navigationEpoch == epoch
        if (!good || !isLocalDemoActive(ticket) || frameTime < epoch || frameTime < localDemoStartedAt || frameTime < notBefore) return null
        return try { frame?.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
    }

    internal fun recordProjectObservation(ticket: Int, screen: Bitmap, text: String) {
        if (!isLocalDemoActive(ticket)) return
        latestPreview = try { screen.copy(Bitmap.Config.ARGB_8888, false) } catch (_: Exception) { null }
        lastOcr = text
    }

    internal fun endProjectNavigation(ticket: Int, message: String, failed: Boolean, context: FailureContext, privateScreen: Boolean) {
        if (ticket != generation || destroyed) return
        TouchAccessibilityService.executionEnabled = false
        projectSamplingMs = 1000L
        if (failed) alarm("项目导航：" + message, true, if (privateScreen) null else latestPreview, false, context, privateScreen)
        else {
            ++generation
            paused = false
            alarmEpisode.recover()
            monitoring = false
            getSystemService(NotificationManager::class.java).cancel(101)
            updateStatus(message)
        }
    }

    internal fun projectLaunchFailed() {
        projectRunner?.stop("系统无法打开桌面", true)
    }

    fun captureOnce(delayMs: Long = 5000) {
        if (!ready || severe || paused) return
        monitoring = false
        val ticket = ++generation
        updateStatus("5 秒后截图并识别；现在可以切换到测试应用")
        handler.postDelayed({ if (ticket == generation && !destroyed) analyze(ticket, false) }, delayMs)
    }

    fun startMonitor(word: String) {
        if (!ready || severe || paused || word.isBlank()) return
        expected = word
        failures = 0; monitoring = true
        val ticket = ++generation
        updateStatus("5 秒后开始识别监控，请切换到已授权的测试页面")
        handler.postDelayed({ if (ticket == generation && monitoring) analyze(ticket, true) }, 5000)
    }

    private fun normalize(s: String) = s.replace(Regex("\\s+"), "").lowercase()
    private fun analyze(ticket: Int, monitor: Boolean) {
        if (ticket != generation || destroyed) return
        if (!screenUsable()) { alarm("屏幕不可用或已锁定", true, frame); return }
        if (ocrBusy) { handler.postDelayed({ analyze(ticket, monitor) }, 500); return }
        val current = frame
        if (current == null || SystemClock.elapsedRealtime() - lastImageTime > 12000) {
            alarm("没有新的有效截图，请检查权限和屏幕状态", true, current); return
        }
        val copy = current.copy(Bitmap.Config.ARGB_8888, false) ?: run {
            alarm("无法复制截图", true, null); return
        }
        latestPreview = copy
        ocrBusy = true
        recognizer.process(InputImage.fromBitmap(copy, 0))
            .addOnSuccessListener { result ->
                ocrBusy = false
                if (destroyed || ticket != generation) return@addOnSuccessListener
                lastOcr = result.text
                if (!monitor) {
                    if (result.text.isBlank()) alarm("截图没有识别到文字", false, copy, true)
                    else updateStatus("截图与 OCR 已完成")
                    return@addOnSuccessListener
                }
                val normalized = normalize(result.text)
                val prohibited = listOf("验证码", "安全验证", "账号异常", "登录失效", "风险提示", "身份验证")
                    .firstOrNull { normalized.contains(normalize(it)) }
                if (prohibited != null) {
                    alarm("发现需要人工处理的提示：" + prohibited, true, copy)
                } else if (normalized.isBlank() || !normalized.contains(normalize(expected))) {
                    retry(ticket, "未找到预期文字：" + expected, copy)
                } else {
                    failures = 0; paused = false
                    alarmEpisode.recover()
                    getSystemService(NotificationManager::class.java).cancel(101)
                    updateStatus("OCR 监控正常：找到预期文字；不会自动点击其他应用")
                    handler.postDelayed({ if (monitoring && ticket == generation) analyze(ticket, true) }, 2500)
                }
            }
            .addOnFailureListener { e ->
                ocrBusy = false
                if (destroyed || ticket != generation) return@addOnFailureListener
                if (monitor) retry(ticket, "OCR 失败：" + (e.message ?: "未知错误"), copy)
                else alarm("OCR 失败：" + (e.message ?: "未知错误"), false, copy, true)
            }
    }
    private fun retry(ticket: Int, reason: String, bitmap: Bitmap) {
        failures++
        if (failures >= 3) { alarm("连续识别失败，等待人工确认：" + reason, true, bitmap); return }
        alarm(reason + "；暂停操作，3 秒后重新识别", false, bitmap, true)
        handler.postDelayed({ if (monitoring && ticket == generation) analyze(ticket, true) }, 3000)
    }

    fun pause() {
        ++generation; monitoring = false; paused = true
        projectSamplingMs = 1000L
        TouchAccessibilityService.executionEnabled = false
        updateStatus("已暂停；无后续手势")
    }
    fun resume() {
        if (!ready) { updateStatus("系统截图服务已不可用，需要重新授权"); return }
        if (!screenUsable()) { updateStatus("请先解锁并点亮屏幕，无需重新授权截图"); return }
        // Ordinary alarm only invalidates the old run; the system permission remains intact.
        projectRunner?.dispose(); projectRunner = null
        desktopRunner?.dispose(); desktopRunner = null
        crossRunner?.dispose(); crossRunner = null
        ++generation; monitoring = false; failures = 0; paused = false; severe = false
        alarmEpisode.recover()
        projectSamplingMs = 1000L
        getSystemService(NotificationManager::class.java).cancel(101)
        updateStatus(if (TouchAccessibilityService.instance != null)
            "已恢复待机；截图和无障碍连接已保留，直接重新开始即可"
            else "已恢复待机；截图连接已保留，无障碍服务暂未连接，请先查看系统状态")
    }
    fun demoAlarm() = alarm("测试异常：已立即暂停，等待人工确认", true, frame)
    private fun accessibilitySettingState(): String {
        return try {
            val own = android.content.ComponentName(this, TouchAccessibilityService::class.java)
            val manager = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val enabled = manager.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo.serviceInfo
                android.content.ComponentName(info.packageName, info.name) == own
            }
            if (enabled) "系统设置已开启" else "系统设置未显示已开启"
        } catch (_: Exception) { "系统设置状态读取失败" }
    }
    private fun alarm(reason: String, isSevere: Boolean, bitmap: Bitmap?, keepMonitor: Boolean = false,
                      diagnosis: FailureContext? = null, privateScreen: Boolean = false) {
        paused = true
        TouchAccessibilityService.executionEnabled = false
        val redact = privateScreen || projectRunner?.let { it.running && it.secondaryStage() } == true
        if (!keepMonitor || isSevere) { ++generation; monitoring = false; projectSamplingMs = 1000L }
        if (isSevere) severe = true
        val audible = alarmEpisode.register()
        val context = diagnosis ?: FailureContext(
            "截图采集、识别或系统权限", "当前操作所需的有效屏幕和权限",
            if (redact) "系统报告失败（隐私页面）" else if (lastOcr.isBlank()) "无可用文字" else "已记录最近一次 OCR",
            if (redact) "隐私页面内容不记录" else lastOcr.take(2500),
            if (isSevere) "已暂停，等待人工确认" else "正在复核"
        )
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val permissionSnapshot = "报警时服务状态：屏幕采集 " + (if (ready) "仍连接" else "不可用") +
            "；无障碍手势服务 " + (if (TouchAccessibilityService.instance != null) "仍连接" else "未连接") +
            "（" + accessibilitySettingState() + "）；本次程序仅暂停手势，不主动撤销授权。"
        val report = DiagnosticReport.format(time, isSevere, reason, context.copy(evidence = permissionSnapshot + "\n" + context.evidence))
        lastDiagnostic = report
        try { File(filesDir, "last_anomaly.txt").writeText(report) } catch (_: Exception) {}
        try {
            val image = File(filesDir, "last_anomaly.png")
            if (!redact && bitmap != null && !bitmap.isRecycled) {
                image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } else image.delete()
        } catch (_: Exception) {}
        updateStatus("报警：" + context.stage + "；" + reason)
        if (audible) {
            try {
                val tone = ToneGenerator(AudioManager.STREAM_ALARM, 80)
                tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700)
                Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 900)
            } catch (_: Exception) {}
        }
        // Sound only; report remains in private storage and the existing foreground status
        // notification. Never stop the capture service or disable accessibility on an ordinary alarm.
    }
    private fun diagnosticIntent() = PendingIntent.getActivity(this, 4,
        Intent(this, MainActivity::class.java).setAction(ACTION_VIEW_DIAGNOSTIC)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun openIntent() = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun runningNotification(): Notification = Notification.Builder(this, "capture")
        .setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("视觉自动化")
        .setContentText(lastStatus).setContentIntent(if (lastStatus.startsWith("报警")) diagnosticIntent() else openIntent()).setOngoing(true).setOnlyAlertOnce(true)
        .addAction(Notification.Action.Builder(null, "暂停手势", PendingIntent.getBroadcast(this, 3,
            Intent(ACTION_PAUSE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        .addAction(Notification.Action.Builder(null, "停止采集", PendingIntent.getService(this, 2,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()).build()
    private fun updateStatus(s: String) {
        lastStatus = s
        if (projection != null) try { getSystemService(NotificationManager::class.java).notify(100, runningNotification()) } catch (_: Exception) {}
    }
    override fun onDestroy() {
        projectRunner?.dispose(); projectRunner = null
        desktopRunner?.dispose(); desktopRunner = null
        crossRunner?.dispose(); crossRunner = null
        destroyed = true; ++generation; monitoring = false; paused = true
        projectSamplingMs = 1000L
        TouchAccessibilityService.executionEnabled = false
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.unregisterCallback(projectionCallback)
        projection?.stop(); projection = null
        frame?.recycle(); frame = null
        recognizer.close()
        handler.removeCallbacksAndMessages(null)
        if (!lastStatus.startsWith("报警")) lastStatus = "截图服务已停止"
        instance = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}

