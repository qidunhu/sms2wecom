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
    private const val EXTRA_PKGS = "extra_pkgs"
    private const val UNKNOWN_NOTIFY = "unknown_notify"
    private const val FWD_FP = "fwd_fp"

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
     * 短信广播、通知监听、短信库轮询三条链路可能同时命中同一条消息。
     * 窗口需覆盖轮询窗口里"广播先转发、轮询稍后才看到"的间隔，
     * 与 24 小时行指纹配合，避免重复转发。
     */
    fun isDuplicate(context: Context, text: String): Boolean {
        val s = sp(context)
        val lastBody = s.getString(LAST_FWD_BODY, "") ?: ""
        val lastTs = s.getLong(LAST_FWD_TS, 0L)
        if (lastBody.isBlank()) return false
        if (System.currentTimeMillis() - lastTs > 180_000) return false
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

    // ---- 已转发指纹：按短信库行去重，避免轮询把同一条反复转发 ----

    fun isForwardedFp(context: Context, fp: String): Boolean {
        val array = fpArray(context)
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            if (o.optString("fp") == fp) return true
        }
        return false
    }

    fun markForwardedFp(context: Context, fp: String) {
        val now = System.currentTimeMillis()
        val array = fpArray(context)
        val merged = org.json.JSONArray()
        merged.put(
            org.json.JSONObject().apply {
                put("fp", fp)
                put("ts", now)
            }
        )
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            if (o.optString("fp") == fp) continue
            if (now - o.optLong("ts", 0L) > 24 * 3600_000L) continue
            if (merged.length() >= 50) break
            merged.put(o)
        }
        sp(context).edit { putString(FWD_FP, merged.toString()) }
    }

    private fun fpArray(context: Context): org.json.JSONArray = try {
        org.json.JSONArray(sp(context).getString(FWD_FP, null) ?: "[]")
    } catch (e: Exception) {
        org.json.JSONArray()
    }

    private fun normalize(s: String): String =
        s.replace(Regex("[\\s\\u3000]+"), "").take(300)

    // ---- 额外监听的通知包名：5G消息/RCS 可能由非短信包发出 ----

    fun getExtraPkgs(context: Context): String = sp(context).getString(EXTRA_PKGS, "") ?: ""

    fun setExtraPkgs(context: Context, value: String) {
        sp(context).edit { putString(EXTRA_PKGS, value.trim()) }
    }

    // ---- 未识别通知：命中关键词但包名不在白名单，记录下来供排查 ----

    fun noteUnknownNotify(context: Context, pkg: String, title: String, preview: String) {
        val s = sp(context)
        val array = try {
            org.json.JSONArray(s.getString(UNKNOWN_NOTIFY, null) ?: "[]")
        } catch (e: Exception) {
            org.json.JSONArray()
        }
        // 同包名只保留最新一条
        val merged = org.json.JSONArray()
        merged.put(
            org.json.JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("pkg", pkg)
                put("title", title.take(40))
                put("preview", preview.take(60))
            }
        )
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            if (o.optString("pkg") == pkg) continue
            if (merged.length() >= 8) break
            merged.put(o)
        }
        s.edit { putString(UNKNOWN_NOTIFY, merged.toString()) }
    }

    fun unknownNotify(context: Context): List<String> {
        val s = sp(context)
        val array = try {
            org.json.JSONArray(s.getString(UNKNOWN_NOTIFY, null) ?: "[]")
        } catch (e: Exception) {
            return emptyList()
        }
        val result = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            result.add("${o.optString("pkg")} ｜ ${o.optString("title")}: ${o.optString("preview")}")
        }
        return result
    }

    fun clearUnknownNotify(context: Context) {
        sp(context).edit { remove(UNKNOWN_NOTIFY) }
    }
}
