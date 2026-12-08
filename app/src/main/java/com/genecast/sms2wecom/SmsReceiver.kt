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
        val keywordRaw = Prefs.getKeywords(context)
        val keywords = KeywordMatcher.parse(keywordRaw)

        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        // 长短信会被拆成多段，必须先合并正文再匹配：
        // 否则关键词跨段、或关键词只出现在非首段，都会被判成未命中；命中时也只会转发片段。
        val body = parts.mapNotNull { it.messageBody }.joinToString("").trim()
        if (body.isEmpty()) return
        val first = parts.firstOrNull()
        val sender = first?.displayOriginatingAddress
            ?: first?.originatingAddress
            ?: "未知号码"
        val smsTime = first?.timestampMillis ?: System.currentTimeMillis()

        val hitKeyword = KeywordMatcher.hit(keywords, sender, body)

        if (keywords.isNotEmpty() && hitKeyword == null) {
            ForwardLog.add(
                context, smsTime, sender, body,
                ForwardLog.STATUS_SKIPPED, "未命中关键词，未转发（关键词: $keywordRaw）"
            )
            return
        }

        if (webhook.isBlank()) {
            ForwardLog.add(
                context, smsTime, sender, body,
                ForwardLog.STATUS_FAILED, "未配置 Webhook，未转发"
            )
            return
        }

        if (Prefs.isDuplicate(context, body)) {
            Log.d(TAG, "duplicate sms skipped (notification path already forwarded)")
            return
        }
        Prefs.markForwarded(context, body)
        // 与短信库轮询共用同一套行指纹：date|address|body。
        // 广播的 timestampMillis / 号码 / 合并正文通常与短信库行一致，
        // 标记后轮询再读到同一条会直接跳过，避免重复转发。
        Prefs.markForwardedFp(
            context,
            "${smsTime}|${sender}|${body.take(80)}".hashCode().toString()
        )

        val detail = if (hitKeyword == null) {
            "未设置关键词，全部转发（来源: 短信广播）"
        } else {
            "命中关键词: $hitKeyword（来源: 短信广播）"
        }
        val logId = ForwardLog.add(
            context, smsTime, sender, body,
            ForwardLog.STATUS_PENDING, detail
        )
        val content = WebhookSender.formatMessage(sender, body, smsTime)
        WebhookSender.enqueue(context, webhook, content, logId)
        Log.d(TAG, "matched sms from $sender, queued logId=$logId")
    }
}
