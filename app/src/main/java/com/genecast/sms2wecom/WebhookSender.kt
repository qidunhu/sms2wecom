package com.genecast.sms2wecom

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

object WebhookSender {
    private const val TAG = "Sms2WeCom"
    private const val MAX_PER_MINUTE = 18
    private const val MIN_INTERVAL_MS = 3200L

    private val queue = LinkedBlockingQueue<PendingMessage>()
    private val sentTimes = ArrayDeque<Long>()
    private var nextAttemptAt = 0L
    private var workerThread: Thread? = null
    private val lock = Any()

    private data class PendingMessage(
        val webhook: String,
        val content: String,
        val logId: Long,
        val onResult: ((Boolean) -> Unit)? = null
    )

    fun enqueue(context: Context, webhook: String, content: String, logId: Long = 0L) {
        if (webhook.isBlank()) return
        val appContext = context.applicationContext
        val callback: ((Boolean) -> Unit)? = if (logId > 0L) {
            val cb: (Boolean) -> Unit = { ok ->
                ForwardLog.update(
                    appContext,
                    logId,
                    if (ok) ForwardLog.STATUS_SENT else ForwardLog.STATUS_FAILED,
                    if (ok) "" else "HTTP 请求失败或被企微拒绝"
                )
            }
            cb
        } else {
            null
        }
        queue.offer(PendingMessage(webhook, content, logId, callback))
        startWorker()
    }

    private fun startWorker() {
        synchronized(lock) {
            if (workerThread?.isAlive == true) return
            workerThread = Thread {
                while (true) {
                    val msg = queue.poll(60, TimeUnit.SECONDS) ?: break
                    waitForSlot()
                    val ok = post(msg.webhook, msg.content)
                    Log.d(TAG, "forward result=$ok")
                    try {
                        msg.onResult?.invoke(ok)
                    } catch (e: Exception) {
                        Log.e(TAG, "log update failed", e)
                    }
                }
            }.apply { isDaemon = true; name = "webhook-sender"; start() }
        }
    }

    @Synchronized
    private fun waitForSlot() {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            while (sentTimes.isNotEmpty() && now - sentTimes.first() >= 60_000) sentTimes.removeFirst()
            val windowStart = if (sentTimes.size >= MAX_PER_MINUTE) sentTimes.first() + 60_000 else now
            val delay = maxOf(windowStart, nextAttemptAt) - now
            if (delay <= 0) {
                sentTimes.addLast(now)
                nextAttemptAt = now + MIN_INTERVAL_MS
                return
            }
            Thread.sleep(delay)
        }
    }

    fun post(webhook: String, content: String): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val payload = buildPayload(content)
            val conn = URL(webhook).openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.doOutput = true
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                conn.errorStream?.close()
                return false
            }
            val response = conn.inputStream.bufferedReader().use { it.readText() }
            code == 200 && response.contains("\"errcode\":0")
        } catch (e: Exception) {
            Log.e(TAG, "post failed", e)
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun buildPayload(content: String): String {
        val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return "{\"msgtype\":\"text\",\"text\":{\"content\":\"$escaped\"}}"
    }

    fun formatTime(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(timestamp))

    fun formatMessage(sender: String, body: String, timestamp: Long): String {
        val time = formatTime(timestamp)
        return "【验证码转发】\n发送方: $sender\n\n${body}--SMS2WeCom--$time"
    }
}
