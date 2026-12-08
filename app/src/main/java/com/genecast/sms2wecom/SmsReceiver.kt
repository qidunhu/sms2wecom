package com.genecast.sms2wecom

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.util.Log

class SmsReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "Sms2WeCom"

        /**
         * 两条到达通道共用的处理入口：
         * SMS_DELIVER（仅默认短信应用，最早、原文未脱敏）
         * SMS_RECEIVED（普通应用可收，部分 ROM 对侧载应用限发）
         */
        fun process(context: Context, intent: Intent, source: String) {
            val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (parts.isEmpty()) return

            // 长短信会被拆成多段，必须先合并正文再匹配
            val body = parts.mapNotNull { it.messageBody }.joinToString("").trim()
            if (body.isEmpty()) return
            val first = parts.firstOrNull()
            val sender = first?.displayOriginatingAddress
                ?: first?.originatingAddress
                ?: "未知号码"
            val smsTime = first?.timestampMillis ?: System.currentTimeMillis()

            // SMS_DELIVER / SMS_RECEIVED / 短信库轮询 / 通知回读共用同一行指纹，
            // 先到者处理，后到者直接跳过：既不重复写库，也不重复转发。
            val fp = "${smsTime}|${sender}|${body.take(80)}".hashCode().toString()
            if (Prefs.isForwardedFp(context, fp)) return
            Prefs.markForwardedFp(context, fp)

            // 沿用诊断页的到达计数
            Prefs.noteBroadcast(context)
            if (!Prefs.isEnabled(context)) return

            // 成为默认短信应用后，系统短信 App 不再写库，必须由本应用落库，
            // 否则用户在系统短信 App 里会看不到这条短信。
            if (isDefaultSmsApp(context)) writeInbox(context, sender, body, smsTime)

            val webhook = Prefs.getWebhook(context)
            val keywordRaw = Prefs.getKeywords(context)
            val keywords = KeywordMatcher.parse(keywordRaw)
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

            // 与通知监听通道的交叉去重
            if (Prefs.isDuplicate(context, body)) {
                Log.d(TAG, "duplicate sms skipped (other channel already forwarded)")
                return
            }
            Prefs.markForwarded(context, body)

            val detail = if (hitKeyword == null) {
                "未设置关键词，全部转发（来源: $source）"
            } else {
                "命中关键词: $hitKeyword（来源: $source）"
            }
            val logId = ForwardLog.add(
                context, smsTime, sender, body, ForwardLog.STATUS_PENDING, detail
            )
            WebhookSender.enqueue(
                context, webhook, WebhookSender.formatMessage(sender, body, smsTime), logId
            )
            Log.d(TAG, "matched sms from $sender via $source, logId=$logId")
        }

        fun isDefaultSmsApp(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT &&
                Telephony.Sms.getDefaultSmsPackage(context) == context.packageName

        private fun writeInbox(context: Context, sender: String, body: String, time: Long) {
            try {
                val values = ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, sender)
                    put(Telephony.Sms.BODY, body)
                    put(Telephony.Sms.DATE, time)
                    put(Telephony.Sms.DATE_SENT, time)
                    put(Telephony.Sms.READ, 0)
                    put(Telephony.Sms.SEEN, 0)
                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                }
                context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
            } catch (e: Exception) {
                Log.e(TAG, "write sms inbox failed", e)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        process(context, intent, "短信广播")
    }
}
