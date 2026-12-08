package com.genecast.sms2wecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Build
import android.os.IBinder

class KeepAliveService : Service() {
    companion object {
        private const val CHANNEL_ID = "sms2wecom_keepalive"
        private const val NOTIFICATION_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        startSmsPoller()
    }

    /** 短信库轮询兜底：广播被 ROM 拦掉、或通知被脱敏时，仍能把新短信捞出来转发 */
    private fun startSmsPoller() {
        if (poller != null) return
        poller = Thread {
            while (!Thread.currentThread().isInterrupted) {
                try {
                    SmsStore.pollOnce(applicationContext)
                } catch (e: Exception) {
                    android.util.Log.e("Sms2WeCom", "poll failed", e)
                }
                try {
                    Thread.sleep(8000)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
        }.apply {
            isDaemon = true
            name = "sms-poller"
            start()
        }
    }

    private var poller: Thread? = null

    private val main = Handler(Looper.getMainLooper())
    private var monitoring = false
    private var threshold = 0
    private var webhook = ""
    private var generation = 0L
    private var sending = false
    private var retryAfter = 0L
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkBattery(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val configured = Prefs.batteryThreshold(this)
        val destination = Prefs.getWebhook(this)
        if (threshold != configured || webhook != destination) {
            stopMonitoring()
            threshold = configured
            webhook = destination
            if (threshold > 0 && webhook.isNotEmpty()) {
                registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                monitoring = true
            }
        }
        return START_STICKY
    }

    private fun checkBattery(intent: Intent) {
        if (!monitoring || intent.action != Intent.ACTION_BATTERY_CHANGED) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        if (scale <= 0 || level !in 0..scale) return
        val percent = (level.toLong() * 100 / scale).toInt()
        if (percent > threshold) {
            resetAttempt()
            Prefs.setBatterySent(this, false)
            return
        }
        if (sending || Prefs.batterySent(this) || SystemClock.elapsedRealtime() < retryAfter) return
        sending = true
        val attempt = generation
        val destination = webhook
        val message = "【低电量提醒】手机剩余电量 ${percent}%，提醒阈值 ${threshold}%。"
        Thread {
            val success = WebhookSender.post(destination, message)
            main.post {
                if (attempt != generation) return@post
                sending = false
                if (Prefs.batteryThreshold(this) != threshold || Prefs.getWebhook(this) != destination) return@post
                if (success) Prefs.setBatterySent(this, true)
                else retryAfter = SystemClock.elapsedRealtime() + 60_000
            }
        }.start()
    }

    private fun resetAttempt() {
        generation++
        sending = false
        retryAfter = 0L
    }

    private fun stopMonitoring() {
        resetAttempt()
        if (monitoring) unregisterReceiver(batteryReceiver)
        monitoring = false
    }

    override fun onDestroy() {
        stopMonitoring()
        poller?.interrupt()
        poller = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "短信转发服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "保持短信监听后台运行" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("短信验证码转发")
            .setContentText("正在后台监听验证码短信")
            .setOngoing(true)
            .build()
    }
}
