package com.genecast.sms2wecom

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * 兜底通道：部分机型（含 HyperOS）会把短信以「5G消息 / 智能短信」形式呈现，
 * 这类消息不触发 SMS_RECEIVED 广播，只能通过通知监听拿到正文。
 * 与短信广播共用关键词规则、Webhook 和转发记录，30 秒内同内容自动去重。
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

        // 这些包的通知绝不能被转发，否则会把转发结果再转发一次，形成死循环
        private val BLOCKED_PKGS = setOf(
            "com.tencent.wework",
            "com.tencent.mm",
            "com.tencent.wework.local"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg in BLOCKED_PKGS) return
        if (!Prefs.isEnabled(this)) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()

        // 通知里的正文可能被拆到 BIG_TEXT / TEXT_LINES / TEXT 三处，全部合并后再匹配
        val rawBody = buildString {
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
                val s = line?.toString()?.trim().orEmpty()
                if (s.isNotEmpty() && !contains(s)) append(s).append('\n')
            }
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            if (!big.isNullOrEmpty() && !contains(big)) append(big).append('\n')
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            if (!text.isNullOrEmpty() && !contains(text)) append(text).append('\n')
        }.trim()
        if (rawBody.isEmpty()) return

        var body = Redaction.cleanNotificationBody(rawBody)
        var sender = title.ifBlank { "短信通知" }
        var smsTime = System.currentTimeMillis()
        var logDetail = ""
        // 指纹必须稳定（不含当前时间），否则同一条通知重复 post 时永远判不了重
        var fp = "n|${body.take(80).hashCode()}"

        // 系统对含验证码的通知会脱敏（******），这时回读短信库拿原文，转发真码
        if (Redaction.isMasked(body)) {
            val original = SmsStore.latestWithin(this, 180_000)
            if (original != null && original.body.isNotBlank() && !Redaction.isMasked(original.body)) {
                body = original.body
                sender = original.address.ifBlank { sender }
                smsTime = original.date
                fp = SmsStore.fingerprint(original)
                logDetail = "通知被系统脱敏，已回读短信库原文。"
                // 不能在这里标记 fp：下面入队前的 isForwardedFp 会读到它，
                // 导致本条被自己拦掉，通知与轮询两条通道都发不出去。
            } else {
                logDetail = "通知内容被系统脱敏，短信库也读不到原文。"
            }
        }

        val keywordRaw = Prefs.getKeywords(this)
        val keywords = KeywordMatcher.parse(keywordRaw)

        // 发件人通常落在通知标题上，标题与正文任一命中即转发
        val hitKeyword = KeywordMatcher.hit(keywords, title, body)

        // 包名白名单：内置短信包 + 用户在主界面填写的额外包名（5G消息/RCS 可能不在内置列表里）
        val allowed = buildSet {
            addAll(SMS_PACKAGES)
            addAll(KeywordMatcher.parse(Prefs.getExtraPkgs(this@SmsNotifyListener)))
        }
        if (pkg !in allowed) {
            if (keywords.isNotEmpty() && hitKeyword != null) {
                Prefs.noteUnknownNotify(this, pkg, title, body)
            }
            return
        }

        if (keywords.isNotEmpty() && hitKeyword == null) return

        val webhook = Prefs.getWebhook(this)
        if (webhook.isBlank()) return

        if (Prefs.isForwardedFp(this, fp) || Prefs.isDuplicate(this, body)) {
            Log.d(TAG, "notification duplicate skipped")
            return
        }
        Prefs.markForwardedFp(this, fp)
        Prefs.markForwarded(this, body)

        // 正文仍是星号说明拿不到真码，转发出去对同事没用，只记录不发送
        if (Redaction.isMasked(body)) {
            ForwardLog.add(
                this, smsTime, sender, body,
                ForwardLog.STATUS_FAILED,
                "通知内容被系统脱敏（验证码变成*），短信库也读不到原文，未转发。请关闭「验证码安全保护」并在锁屏通知里选「显示全部通知内容」"
            )
            Log.d(TAG, "masked notification not forwarded")
            return
        }

        val detailText = buildString {
            if (hitKeyword == null) append("未设置关键词，全部转发") else append("命中关键词: ").append(hitKeyword)
            append("（来源: 通知监听）")
            if (logDetail.isNotBlank()) append("（").append(logDetail).append("）")
        }
        val logId = ForwardLog.add(
            this, smsTime, sender, body,
            ForwardLog.STATUS_PENDING, detailText
        )
        WebhookSender.enqueue(
            this, webhook,
            WebhookSender.formatMessage(sender, body, smsTime),
            logId
        )
        Log.d(TAG, "notification forwarded from $pkg, logId=$logId")
    }
}
