package com.genecast.sms2wecom

import android.content.Context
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
    private var workerThread: Thread? = null
    private val lock = Any()

    private data class PendingMessage(val webhook: String, val content: String)

    fun enqueue(context: Context, webhook: String, content: String) {
        if (webhook.isBlank()) return
        queue.offer(PendingMessage(webhook, content))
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
                }
            }.apply { isDaemon = true; name = "webhook-sender"; start() }
        }
    }

    @Synchronized
    private fun waitForSlot() {
        while (true) {
            val now = System.currentTimeMillis()
            while (sentTimes.isNotEmpty() && now - sentTimes.first() >= 60_000) sentTimes.removeFirst()
            if (sentTimes.size < MAX_PER_MINUTE) {
                sentTimes.addLast(now)
                return
            }
            Thread.sleep(1000)
        }
    }

    fun post(webhook: String, content: String): Boolean {
        return try {
            val payload = buildPayload(content)
            val conn = URL(webhook).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.doOutput = true
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            val response = conn.inputStream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            Log.d(TAG, "HTTP $code $response")
            Thread.sleep(MIN_INTERVAL_MS)
            code == 200 && response.contains("\"errcode\":0")
        } catch (e: Exception) {
            Log.e(TAG, "post failed", e)
            false
        }
    }

    private fun buildPayload(content: String): String {
        val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return "{\"msgtype\":\"text\",\"text\":{\"content\":\"$escaped\"}}"
    }

    fun formatMessage(sender: String, body: String, timestamp: Long): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
        return "【验证码转发】\n发送方: $sender\n时间: $time\n\n$body"
    }
}
