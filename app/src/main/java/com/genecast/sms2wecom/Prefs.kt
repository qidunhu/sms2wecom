package com.genecast.sms2wecom

import android.content.Context
import androidx.core.content.edit

object Prefs {
    private const val NAME = "sms2wecom"
    private const val KEY_WEBHOOK = "webhook"
    private const val KEY_KEYWORDS = "keywords"
    private const val KEY_ENABLED = "enabled"
    private const val BATTERY_THRESHOLD = "battery_threshold"
    private const val BATTERY_SENT = "battery_sent"
    private const val BCAST_COUNT = "bcast_count"
    private const val BCAST_LAST = "bcast_last"
    private const val LAST_FWD_BODY = "last_fwd_body"
    private const val LAST_FWD_TS = "last_fwd_ts"

    private fun sp(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun batteryThreshold(context: Context) = sp(context).getInt(BATTERY_THRESHOLD, 0)

    fun configureBattery(context: Context, threshold: Int, webhook: String) {
        if (threshold != batteryThreshold(context) || webhook != getWebhook(context)) {
            sp(context).edit {
                putInt(BATTERY_THRESHOLD, threshold)
                remove(BATTERY_SENT)
            }
        }
    }

    fun batterySent(context: Context) = sp(context).getBoolean(BATTERY_SENT, false)

    fun setBatterySent(context: Context, sent: Boolean) {
        if (sent != batterySent(context)) sp(context).edit { putBoolean(BATTERY_SENT, sent) }
    }

    fun getWebhook(context: Context): String = sp(context).getString(KEY_WEBHOOK, "") ?: ""

    fun setWebhook(context: Context, value: String) {
        sp(context).edit { putString(KEY_WEBHOOK, value.trim()) }
    }

    fun getKeywords(context: Context): String = sp(context).getString(KEY_KEYWORDS, "验证码,code") ?: "验证码,code"

    fun setKeywords(context: Context, value: String) {
        sp(context).edit { putString(KEY_KEYWORDS, value.trim()) }
    }

    fun isEnabled(context: Context): Boolean = sp(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        sp(context).edit { putBoolean(KEY_ENABLED, value) }
    }

    /** 记录一次短信广播到达，用于判断"SMS_RECEIVED 是否真的送达本应用" */
    fun noteBroadcast(context: Context) {
        val s = sp(context)
        s.edit {
            putInt(BCAST_COUNT, s.getInt(BCAST_COUNT, 0) + 1)
            putLong(BCAST_LAST, System.currentTimeMillis())
        }
    }

    fun broadcastCount(context: Context) = sp(context).getInt(BCAST_COUNT, 0)

    fun broadcastLast(context: Context) = sp(context).getLong(BCAST_LAST, 0L)

    /**
     * 短信广播与通知监听两条链路可能同时命中同一条消息，
     * 这里用 30 秒内的内容指纹去重，避免重复转发。
     */
    fun isDuplicate(context: Context, text: String): Boolean {
        val s = sp(context)
        val lastBody = s.getString(LAST_FWD_BODY, "") ?: ""
        val lastTs = s.getLong(LAST_FWD_TS, 0L)
        if (lastBody.isBlank()) return false
        if (System.currentTimeMillis() - lastTs > 30_000) return false
        val a = normalize(lastBody)
        val b = normalize(text)
        return a.contains(b) || b.contains(a)
    }

    fun markForwarded(context: Context, text: String) {
        sp(context).edit {
            putString(LAST_FWD_BODY, text.take(300))
            putLong(LAST_FWD_TS, System.currentTimeMillis())
        }
    }

    private fun normalize(s: String): String =
        s.replace(Regex("[\\s\\u3000]+"), "").take(120)
}
