package com.genecast.sms2wecom

import android.content.Context
import androidx.core.content.edit

object Prefs {
    private const val NAME = "sms2wecom"
    private const val KEY_WEBHOOK = "webhook"
    private const val KEY_KEYWORDS = "keywords"
    private const val KEY_ENABLED = "enabled"

    private fun sp(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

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
}
