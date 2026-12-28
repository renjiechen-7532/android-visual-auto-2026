
package com.example.visualautomation

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private val projectionRequest = 7001
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 40)
        }

        status = TextView(this).apply {
            textSize = 18f
            text = "视觉自动化控制中心\n\n状态：待启动"
        }

        layout.addView(status)

        layout.addView(createButton("授权屏幕截图并启动") {
            requestCapture()
        })

        layout.addView(createButton("打开无障碍设置") {
            startActivity(
                Intent(
                    android.provider.Settings
                        .ACTION_ACCESSIBILITY_SETTINGS
                )
            )
        })

        layout.addView(createButton("暂停任务") {
            sendBroadcast(
                Intent(CaptureService.ACTION_PAUSE)
                    .setPackage(packageName)
            )
            status.text = "状态：已请求暂停"
        })

        layout.addView(createButton("恢复任务") {
            sendBroadcast(
                Intent(CaptureService.ACTION_RESUME)
                    .setPackage(packageName)
            )
            status.text = "状态：已请求恢复"
        })

        layout.addView(createButton("停止服务") {
            stopService(
                Intent(this, CaptureService::class.java)
            )
            status.text = "状态：已停止"
        })

        setContentView(layout)
    }

    private fun createButton(
        label: String,
        action: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            setOnClickListener { action() }
        }
    }

    private fun requestCapture() {
        val manager = getSystemService(
            MEDIA_PROJECTION_SERVICE
        ) as MediaProjectionManager

        startActivityForResult(
            manager.createScreenCaptureIntent(),
            projectionRequest
        )
    }

    @Deprecated("Use Activity Result API in production")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(
            requestCode,
            resultCode,
            data
        )

        if (
            requestCode == projectionRequest &&
            resultCode == RESULT_OK &&
            data != null
        ) {
            val serviceIntent = Intent(
                this,
                CaptureService::class.java
            ).apply {
                putExtra(
                    CaptureService.EXTRA_RESULT_CODE,
                    resultCode
                )
                putExtra(
                    CaptureService.EXTRA_RESULT_DATA,
                    data
                )
            }

            startForegroundService(serviceIntent)

            status.text = "状态：截图服务已启动"

        } else if (requestCode == projectionRequest) {
            status.text = "状态：用户取消了截图授权"
        }
    }
}
