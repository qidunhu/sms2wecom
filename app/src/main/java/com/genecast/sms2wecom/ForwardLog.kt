package com.genecast.sms2wecom

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * 转发记录：每条收到的短信都落一条，记录是否命中关键词、是否成功转发。
 * 存 SharedPreferences（JSON 数组，最新在前，最多 200 条）。
 */
object ForwardLog {
    private const val NAME = "sms2wecom_log"
    private const val KEY = "records"
    private const val MAX_RECORDS = 200

    const val STATUS_PENDING = "待发送"
    const val STATUS_SENT = "已转发"
    const val STATUS_FAILED = "转发失败"
    const val STATUS_SKIPPED = "未命中"

    data class Record(
        val id: Long,
        val smsTime: Long,
        val sender: String,
        val body: String,
        val status: String,
        val detail: String
    )

    private val sequence = AtomicLong(0)

    private fun sp(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private fun loadArray(context: Context): JSONArray {
        val raw = sp(context).getString(KEY, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun save(context: Context, array: JSONArray) {
        sp(context).edit { putString(KEY, array.toString()) }
    }

    @Synchronized
    fun add(
        context: Context,
        smsTime: Long,
        sender: String,
        body: String,
        status: String,
        detail: String = ""
    ): Long {
        val id = System.currentTimeMillis() * 1000 + (sequence.incrementAndGet() % 1000)
        val obj = JSONObject().apply {
            put("id", id)
            put("smsTime", smsTime)
            put("sender", sender)
            put("body", body.take(500))
            put("status", status)
            put("detail", detail)
        }
        val merged = JSONArray()
        merged.put(obj)
        val old = loadArray(context)
        for (i in 0 until old.length()) {
            if (merged.length() >= MAX_RECORDS) break
            merged.put(old.getJSONObject(i))
        }
        save(context, merged)
        return id
    }

    @Synchronized
    fun update(context: Context, id: Long, status: String, detail: String = "") {
        val array = loadArray(context)
        var changed = false
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            if (obj.optLong("id", -1L) == id) {
                obj.put("status", status)
                obj.put("detail", detail)
                changed = true
                break
            }
        }
        if (changed) save(context, array)
    }

    @Synchronized
    fun recent(context: Context, limit: Int = 50): List<Record> {
        val array = loadArray(context)
        val result = mutableListOf<Record>()
        val count = minOf(array.length(), limit)
        for (i in 0 until count) {
            val obj = array.getJSONObject(i)
            result.add(
                Record(
                    id = obj.optLong("id", 0L),
                    smsTime = obj.optLong("smsTime", 0L),
                    sender = obj.optString("sender", ""),
                    body = obj.optString("body", ""),
                    status = obj.optString("status", ""),
                    detail = obj.optString("detail", "")
                )
            )
        }
        return result
    }

    @Synchronized
    fun clear(context: Context) {
        sp(context).edit { remove(KEY) }
    }

    /** 近 24 小时统计：已转发 / 失败 */
    @Synchronized
    fun todayCounts(context: Context): Pair<Int, Int> {
        val since = System.currentTimeMillis() - 24 * 3600_000L
        val array = loadArray(context)
        var sent = 0
        var failed = 0
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            if (obj.optLong("smsTime", 0L) < since) continue
            when (obj.optString("status", "")) {
                STATUS_SENT -> sent++
                STATUS_FAILED -> failed++
            }
        }
        return sent to failed
    }
}
