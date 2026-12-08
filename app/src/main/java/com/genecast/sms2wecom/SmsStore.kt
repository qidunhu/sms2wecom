package com.genecast.sms2wecom

import android.content.Context
import android.net.Uri
import android.util.Log

/**
 * 直接读系统短信库。
 * 用途有两个：
 * 1) 通知被系统脱敏（验证码变成 ******）时，回读原文兜底；
 * 2) 短信广播被 ROM 拦掉时，靠定时轮询把新短信捞出来转发。
 */
object SmsStore {
    private const val TAG = "Sms2WeCom"

    data class Msg(val id: Long, val address: String, val body: String, val date: Long)

    fun recent(context: Context, limit: Int = 30): List<Msg> = query(context, limit, null)

    fun latestWithin(context: Context, windowMs: Long): Msg? =
        query(context, 5, System.currentTimeMillis() - windowMs).firstOrNull()

    fun fingerprint(msg: Msg): String =
        "${msg.date}|${msg.address}|${msg.body.take(80)}".hashCode().toString()

    private fun query(context: Context, limit: Int, minDate: Long?): List<Msg> {
        val out = mutableListOf<Msg>()
        try {
            context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("_id", "address", "body", "date"),
                null, null, "date DESC"
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val date = c.getLong(3)
                    if (minDate != null && date < minDate) break
                    out.add(
                        Msg(
                            id = c.getLong(0),
                            address = c.getString(1) ?: "",
                            body = c.getString(2) ?: "",
                            date = date
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "query sms store failed", e)
        }
        return out
    }

    /**
     * 轮询兜底：把最近窗口内、尚未转发过、命中关键词的短信补发出去。
     * 由前台服务每 8 秒调用一次，和广播/通知两条通道共用去重。
     */
    fun pollOnce(context: Context) {
        if (!Prefs.isEnabled(context)) return
        val webhook = Prefs.getWebhook(context)
        if (webhook.isBlank()) return

        // 窗口 10 分钟：即使短信库写入有延迟、或前台服务刚重启，也能把新短信捞出来。
        // 逐条判断 + 24 小时行指纹去重，不会把同一条反复转发。
        val since = System.currentTimeMillis() - 600_000
        val msgs = recent(context, 10).filter { it.date >= since }
        for (msg in msgs) handle(context, webhook, msg)
    }

    private fun handle(context: Context, webhook: String, msg: Msg) {
        if (msg.body.isBlank()) return
        if (Redaction.isMasked(msg.body)) return

        val fp = fingerprint(msg)
        if (Prefs.isForwardedFp(context, fp)) return

        val keywordRaw = Prefs.getKeywords(context)
        val keywords = KeywordMatcher.parse(keywordRaw)
        val hit = KeywordMatcher.hit(keywords, msg.address, msg.body)

        if (keywords.isNotEmpty() && hit == null) {
            Prefs.markForwardedFp(context, fp)
            ForwardLog.add(
                context, msg.date, msg.address, msg.body,
                ForwardLog.STATUS_SKIPPED, "未命中关键词，未转发（关键词: $keywordRaw）"
            )
            return
        }

        // 与广播/通知通道交叉去重
        if (Prefs.isDuplicate(context, msg.body)) {
            Prefs.markForwardedFp(context, fp)
            return
        }
        Prefs.markForwardedFp(context, fp)
        Prefs.markForwarded(context, msg.body)

        val detail = if (hit == null) "未设置关键词，全部转发（来源: 短信库轮询）"
        else "命中关键词: $hit（来源: 短信库轮询）"
        val logId = ForwardLog.add(
            context, msg.date, msg.address, msg.body,
            ForwardLog.STATUS_PENDING, detail
        )
        WebhookSender.enqueue(
            context, webhook,
            WebhookSender.formatMessage(msg.address, msg.body, msg.date),
            logId
        )
    }
}
