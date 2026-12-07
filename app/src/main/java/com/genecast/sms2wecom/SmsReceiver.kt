package com.genecast.sms2wecom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log

class SmsReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "Sms2WeCom"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!Prefs.isEnabled(context)) return

        val webhook = Prefs.getWebhook(context)
        if (webhook.isBlank()) {
            Log.w(TAG, "webhook not configured")
            return
        }

        val keywords = Prefs.getKeywords(context)
            .split(',', '，', '\n', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        for (sms in messages) {
            val body = sms.messageBody ?: continue
            val sender = sms.displayOriginatingAddress ?: "未知号码"

            val matched = if (keywords.isEmpty()) true
            else keywords.any { body.contains(it, ignoreCase = true) }

            if (!matched) continue

            val content = WebhookSender.formatMessage(sender, body, sms.timestampMillis)
            WebhookSender.enqueue(context, webhook, content)
            Log.d(TAG, "matched sms from $sender, queued")
        }
    }
}
