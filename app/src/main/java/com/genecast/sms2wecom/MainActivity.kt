package com.genecast.sms2wecom

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var etWebhook: EditText
    private lateinit var etKeywords: EditText
    private lateinit var etBatteryThreshold: EditText
    private lateinit var etExtraPkgs: EditText
    private lateinit var tvStatus: TextView
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etWebhook = findViewById(R.id.etWebhook)
        etKeywords = findViewById(R.id.etKeywords)
        etBatteryThreshold = findViewById(R.id.etBatteryThreshold)
        etExtraPkgs = findViewById(R.id.etExtraPkgs)
        Prefs.batteryThreshold(this).takeIf { it > 0 }?.let {
            etBatteryThreshold.setText(it.toString())
        }
        tvStatus = findViewById(R.id.tvStatus)

        etWebhook.setText(Prefs.getWebhook(this))
        etKeywords.setText(Prefs.getKeywords(this))
        etExtraPkgs.setText(Prefs.getExtraPkgs(this))

        findViewById<Button>(R.id.btnSave).setOnClickListener { saveConfig() }
        findViewById<Button>(R.id.btnTest).setOnClickListener { testWebhook() }
        findViewById<Button>(R.id.btnPermissions).setOnClickListener { requestPermissions() }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { openBatterySettings() }
        findViewById<Button>(R.id.btnLog).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
        findViewById<Button>(R.id.btnDiag).setOnClickListener {
            startActivity(Intent(this, DiagActivity::class.java))
        }
        findViewById<Button>(R.id.btnSetDefaultSms).setOnClickListener { requestDefaultSms() }

        refreshStatus()
        requestPermissionsIfNeeded()
        startKeepAlive()
    }

    private fun saveConfig() {
        val input = etBatteryThreshold.text.toString().trim()
        val threshold = input.toIntOrNull() ?: 0
        if (input.isNotEmpty() && threshold !in 1..100) {
            etBatteryThreshold.error = "请输入 1 到 100 的整数，或留空关闭提醒"
            return
        }
        if (threshold > 0 && etWebhook.text.isBlank()) {
            etWebhook.error = "请填写接收电量提醒的 Webhook URL"
            return
        }
        Prefs.configureBattery(this, threshold, etWebhook.text.toString().trim())
        Prefs.setWebhook(this, etWebhook.text.toString())
        Prefs.setKeywords(this, etKeywords.text.toString())
        Prefs.setExtraPkgs(this, etExtraPkgs.text.toString())
        startKeepAlive()
        Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun testWebhook() {
        val webhook = etWebhook.text.toString().trim()
        if (webhook.isBlank()) {
            Toast.makeText(this, "请先填写 Webhook URL", Toast.LENGTH_SHORT).show()
            return
        }
        // 与真实转发使用同一套模板，便于核对渲染效果
        val content = WebhookSender.formatMessage("测试消息", "短信转发配置成功", System.currentTimeMillis())
        val testButton = findViewById<Button>(R.id.btnTest)
        testButton.isEnabled = false
        Thread {
            val ok = WebhookSender.post(webhook, content)
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                testButton.isEnabled = true
                Toast.makeText(this, if (ok) "发送成功，请查看企微群" else "发送失败，检查 URL 或网络", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECEIVE_SMS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_SMS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 100)
        }
    }

    private fun requestPermissions() = requestPermissionsIfNeeded()

    private fun openBatterySettings() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            intent.data = Uri.parse("package:$packageName")
            startActivity(intent)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    /**
     * 引导用户把本应用设为默认短信应用。
     * 设为默认后才能收到 SMS_DELIVER —— 短信到达 Telephony 层的第一手广播，
     * 早于通知脱敏与短信库权限过滤，可拿到未脱敏的验证码原文，且不需要解锁手机。
     */
    private fun requestDefaultSms() {
        try {
            val intent = Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
                putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开默认短信应用设置：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun startKeepAlive() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, KeepAliveService::class.java))
        } catch (e: Exception) {
            // Android 12+ 后台启动限制，用户手动打开一次 App 后即可
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val smsOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val webhook = Prefs.getWebhook(this)
        val (sent, failed) = ForwardLog.todayCounts(this)
        val bcastCount = Prefs.broadcastCount(this)
        val bcastLast = Prefs.broadcastLast(this)
        val notifyAccess = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val isDefault = SmsReceiver.isDefaultSmsApp(this)
        tvStatus.text = buildString {
            append("短信权限: ").append(if (smsOk) "已授予" else "未授予\n需要点击【申请权限】手动开启").append('\n')
            append("默认短信应用: ").append(if (isDefault) "已设为（可拿到未脱敏原文）" else "否 ← 点下方【设为默认短信应用】").append('\n')
            append("小米「读取通知类短信」: 需在 设置→应用管理→本应用→其他权限 里允许").append('\n')
            append("Webhook: ").append(if (webhook.isBlank()) "未配置" else "已配置 (${webhook.take(40)}...)").append('\n')
            append("关键词: ").append(Prefs.getKeywords(this@MainActivity)).append('\n')
            append("短信到达: ").append(if (bcastCount == 0) "从未收到" else "已收到 $bcastCount 次")
            if (bcastLast > 0) append("，最后 ").append(timeFormat.format(Date(bcastLast)))
            append('\n')
            append("通知监听: ").append(if (notifyAccess) "已开启" else "未开启").append('\n')
            append("近 24 小时: 成功 ").append(sent).append(" 条 / 失败 ").append(failed).append(" 条")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }
}
