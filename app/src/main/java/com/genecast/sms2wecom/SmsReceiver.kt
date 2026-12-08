package com.genecast.sms2wecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log

class SmsReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "Sms2WeCom"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        // 先记下广播已到达：用于区分"权限/ROM 拦截"和"关键词不匹配"
        Prefs.noteBroadcast(context)
        if (!Prefs.isEnabled(context)) return

        val webhook = Prefs.getWebhook(context)
        val keywords = Prefs.getKeywords(context)
            .split(',', '，', '\n', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        for (sms in messages) {
            val body = sms.messageBody ?: continue
            val sender = sms.displayOriginatingAddress ?: "未知号码"

            val hitKeyword = if (keywords.isEmpty()) null
            else keywords.firstOrNull { body.contains(it, ignoreCase = true) }

            if (keywords.isNotEmpty() && hitKeyword == null) {
                ForwardLog.add(
                    context, sms.timestampMillis, sender, body,
                    ForwardLog.STATUS_SKIPPED, "未命中关键词，未转发"
                )
                continue
            }

            if (webhook.isBlank()) {
                ForwardLog.add(
                    context, sms.timestampMillis, sender, body,
                    ForwardLog.STATUS_FAILED, "未配置 Webhook，未转发"
                )
                continue
            }

            if (Prefs.isDuplicate(context, body)) {
                Log.d(TAG, "duplicate sms skipped (notification path already forwarded)")
                continue
            }
            Prefs.markForwarded(context, body)

            val detail = if (hitKeyword == null) "未设置关键词，全部转发" else "命中关键词: $hitKeyword"
            val logId = ForwardLog.add(
                context, sms.timestampMillis, sender, body,
                ForwardLog.STATUS_PENDING, "$detail（来源: 短信广播）"
            )
            val content = WebhookSender.formatMessage(sender, body, sms.timestampMillis)
            WebhookSender.enqueue(context, webhook, content, logId)
            Log.d(TAG, "matched sms from $sender, queued logId=$logId")
        }
    }
}
