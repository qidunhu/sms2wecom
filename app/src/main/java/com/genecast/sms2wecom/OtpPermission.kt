package com.genecast.sms2wecom

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.core.content.ContextCompat

/**
 * 验证码类（通知类）短信权限。
 *
 * 小米 / HyperOS 没有全局的「关闭验证码安全保护」开关，取而代之的是
 * 针对单个应用的「读取通知类短信」权限：未授予时，应用从短信库读到的
 * 验证码是脱敏的星号；授予后读到的是原文，锁屏状态也一样。
 * 华为 / OPPO / vivo 则是关掉信息 App 里的「验证码安全保护」。
 */
object OtpPermission {

    enum class Level { OK, MASKED, NO_RECORD, NO_PERMISSION }

    data class Check(val level: Level, val detail: String)

    /** 依次尝试厂商权限编辑器，最后回退到系统应用详情页。 */
    fun openEditor(context: Context): Boolean {
        // MIUI / HyperOS：直达应用权限编辑器，里面「其他权限」有「读取通知类短信」
        try {
            val i = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", context.packageName)
                putExtra("extra_package_name", context.packageName)
                putExtra("packageName", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
            return true
        } catch (e: Exception) {
            // 非 MIUI，继续
        }
        // OPPO：权限管理页
        try {
            val i = Intent().apply {
                component = ComponentName(
                    "com.oppo.safe",
                    "com.oppo.safe.permission.PermissionTopActivity"
                )
                putExtra("packageName", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
            return true
        } catch (e: Exception) {
            // 非 OPPO，继续
        }
        return try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 弹出系统「默认短信应用」选择框，让用户改回系统信息 App。 */
    fun restoreDefaultSms(context: Context): Boolean = try {
        context.startActivity(
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        false
    }

    /**
     * 通过短信库里的验证码短信是否被脱敏，反推「读取通知类短信」是否已生效。
     * 这是唯一可靠的自检：系统没有公开 API 查询该权限。
     */
    fun selfCheck(context: Context): Check {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return Check(Level.NO_PERMISSION, "未授予读取短信权限")
        }
        val rows = SmsStore.recent(context, 30)
        if (rows.isEmpty()) {
            return Check(Level.NO_RECORD, "短信库无记录")
        }
        val otp = rows.filter { looksLikeOtp(it.body) }
        if (otp.isEmpty()) {
            return Check(
                Level.NO_RECORD,
                "最近 ${rows.size} 条短信里没有验证码类短信，暂无法判断（先让服务器发一条登录验证码再刷新）"
            )
        }
        val masked = otp.filter { Redaction.isMasked(it.body) }
        return if (masked.isEmpty()) {
            Check(Level.OK, "已读到 ${otp.size} 条验证码原文，未脱敏 → 权限已生效")
        } else {
            Check(
                Level.MASKED,
                "有 ${masked.size} 条验证码是星号/脱敏内容 → 「读取通知类短信」未开启，去点上方按钮开启"
            )
        }
    }

    private fun looksLikeOtp(body: String): Boolean {
        if (Redaction.isMasked(body)) return true
        val words = listOf("验证码", "校验码", "动态码", "一次性", "口令", "code", "otp", "password")
        if (words.any { body.contains(it, ignoreCase = true) }) return true
        return Regex("\\b\\d{4,8}\\b").containsMatchIn(body)
    }
}
