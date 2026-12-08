package com.genecast.sms2wecom

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * 兜底通道：部分机型（含 HyperOS）会把短信以「5G消息 / 智能短信」形式呈现，
 * 这类消息不触发 SMS_RECEIVED 广播，只能通过通知监听拿到正文。
 * 与短信广播共用关键词、Webhook 和转发记录，30 秒内同内容自动去重。
 */
class SmsNotifyListener : NotificationListenerService() {
    companion object {
        private const val TAG = "Sms2WeCom"
        private val SMS_PACKAGES = setOf(
            "com.android.mms",
            "com.android.messaging",
            "com.miui.smsextra",
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.vivo.mms",
            "com.oppo.mms",
            "com.hihonor.mms",
            "com.huawei.mms"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg !in SMS_PACKAGES) return
        if (!Prefs.isEnabled(this)) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: return

        val body = text.trim()
        if (body.isEmpty()) return

        val keywords = Prefs.getKeywords(this)
            .split(',', '，', '\n', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val haystack = "$title $body"
        val hitKeyword = if (keywords.isEmpty()) null
        else keywords.firstOrNull { haystack.contains(it, ignoreCase = true) }

        if (keywords.isNotEmpty() && hitKeyword == null) return

        val webhook = Prefs.getWebhook(this)
        if (webhook.isBlank()) return

        if (Prefs.isDuplicate(this, body)) {
            Log.d(TAG, "notification duplicate skipped")
            return
        }
        Prefs.markForwarded(this, body)

        val sender = title.ifBlank { "短信通知" }
        val detailText = if (hitKeyword == null) "通知监听转发（未设关键词）" else "命中关键词: $hitKeyword（来源: 通知监听）"
        val logId = ForwardLog.add(
            this, System.currentTimeMillis(), sender, body,
            ForwardLog.STATUS_PENDING, detailText
        )
        val content = WebhookSender.formatMessage(sender, body, System.currentTimeMillis())
        WebhookSender.enqueue(this, webhook, content, logId)
        Log.d(TAG, "notification forwarded from $pkg, logId=$logId")
    }
}
