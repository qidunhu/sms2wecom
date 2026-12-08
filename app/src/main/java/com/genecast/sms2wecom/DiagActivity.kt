package com.genecast.sms2wecom

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断页：判断短信为什么没转发。
 * 1) 权限 / 通知使用权 / 广播是否真的到达本应用
 * 2) 通过短信库里验证码是否被脱敏，判断「读取通知类短信」是否授权
 * 3) 对库里任意一条短信手动补发
 */
class DiagActivity : AppCompatActivity() {
    private lateinit var tvDiag: TextView
    private lateinit var container: LinearLayout
    private var keywords: List<String> = emptyList()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diag)
        supportActionBar?.title = "诊断与补发"

        tvDiag = findViewById(R.id.tvDiag)
        container = findViewById(R.id.inboxContainer)

        findViewById<Button>(R.id.btnDiagRefresh).setOnClickListener { render() }
        findViewById<Button>(R.id.btnNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btnAppSettings).setOnClickListener { openOtpPermission() }
        findViewById<Button>(R.id.btnCopyDiag).setOnClickListener { copyDiag() }
        findViewById<Button>(R.id.btnPushSelfCheck).setOnClickListener { pushSelfCheck() }
        findViewById<Button>(R.id.btnClearUnknown).setOnClickListener {
            Prefs.clearUnknownNotify(this)
            render()
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        keywords = KeywordMatcher.parse(Prefs.getKeywords(this))

        val smsPerm = granted(Manifest.permission.RECEIVE_SMS)
        val readPerm = granted(Manifest.permission.READ_SMS)
        val notifyAccess = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val count = Prefs.broadcastCount(this)
        val last = Prefs.broadcastLast(this)
        val otpCheck = OtpPermission.selfCheck(this@DiagActivity)
        val isDefault = SmsReceiver.isDefaultSmsApp(this)

        val unknown = Prefs.unknownNotify(this)
        tvDiag.text = buildString {
            append("短信权限(RECEIVE_SMS): ").append(if (smsPerm) "已授予" else "未授予 ← 收不到任何短信").append('\n')
            append("读取短信(READ_SMS): ").append(if (readPerm) "已授予" else "未授予").append('\n')
            append("验证码权限自检: ").append(otpCheck.detail).append('\n')
            if (otpCheck.level == OtpPermission.Level.MASKED) {
                append("\n👉 结论：短信库里的验证码是星号，本应用读到的是脱敏内容。\n")
                append("   点下方【一键开启…】→ 其他权限 → 允许「读取通知类短信」。\n")
                append("   华为/OPPO/vivo：到系统「信息」App 设置里关闭「验证码安全保护」。\n")
                append("   授权后锁屏也能读到原文，不需要解锁手机。\n")
            }
            append("默认短信应用: ").append(if (isDefault) "本应用 ← 请回主界面点【②】改回系统信息 App" else "系统信息 App（正确）").append('\n')
            append("通知使用权: ").append(if (notifyAccess) "已开启" else "未开启").append('\n')
            append("短信广播已到达: ").append(count).append(" 次")
            if (last > 0) append("，最后一次 ").append(timeFormat.format(Date(last)))
            append('\n')
            if (count == 0) {
                append("\n👉 广播 0 次：验证码类短信在部分 ROM 上不向未授权应用发广播，\n")
                append("   先解决上面的「读取通知类短信」权限，再看短信库轮询能否捞到。\n")
            }
            append("\n关键词: ").append(Prefs.getKeywords(this@DiagActivity))
            val extra = Prefs.getExtraPkgs(this@DiagActivity)
            if (extra.isNotBlank()) append("\n额外监听包名: ").append(extra)

            val latestMsg = SmsStore.latestWithin(this@DiagActivity, 600_000)
            if (latestMsg == null) {
                append("\n短信库近 10 分钟: 无新记录")
            } else {
                append("\n短信库最新: ").append(timeFormat.format(Date(latestMsg.date)))
                    .append(' ').append(latestMsg.address)
                    .append(' ').append(latestMsg.body.take(30))
                if (Redaction.isMasked(latestMsg.body)) append("（脱敏内容）")
            }

            if (unknown.isEmpty()) {
                append("\n未识别通知: 无")
            } else {
                append("\n未识别通知（命中关键词但包名不在白名单，可把包名填到主界面）：")
                for (u in unknown) append("\n  · ").append(u)
            }
        }
        diagText = tvDiag.text.toString()

        renderInbox(readPerm)
    }

    private var diagText: String = ""

    private fun copyDiag() {
        val rows = queryInbox(10).joinToString("\n") {
            "${timeFormat.format(Date(it.date))} ${it.address} ${it.body.take(50)}"
        }
        val full = "$diagText\n\n短信库最近 10 条:\n$rows"
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("sms2wecom-diag", full))
        Toast.makeText(this, "诊断信息已复制，可直接粘贴发送", Toast.LENGTH_SHORT).show()
    }

    /**
     * 把权限状态 + 短信库原文推送到企微群。
     * 手机长期无人值守时，不用解锁翻看 App 界面，在电脑上就能判断
     * "短信库里到底有没有未脱敏的真码"。
     */
    private fun pushSelfCheck() {
        val webhook = Prefs.getWebhook(this)
        if (webhook.isBlank()) {
            Toast.makeText(this, "请先在主界面配置 Webhook 并保存", Toast.LENGTH_LONG).show()
            return
        }
        val rows = queryInbox(5)
        val content = buildString {
            append("【短信转发自检】").append('\n')
            append(timeFormat.format(Date())).append('\n')
            append(diagText).append("\n\n")
            append("短信库最近 ").append(rows.size).append(" 条原文：\n")
            if (rows.isEmpty()) {
                append("（读不到：无 READ_SMS 权限，或该消息不是普通短信）")
            } else {
                for (r in rows) {
                    append(timeFormat.format(Date(r.date))).append(' ')
                        .append(r.address).append('\n')
                        .append(r.body.take(200))
                    if (Redaction.isMasked(r.body)) append("  ← 脱敏")
                    append('\n')
                }
            }
        }.take(1800)
        WebhookSender.enqueue(this, webhook, content)
        Toast.makeText(this, "自检信息已推送到企微群", Toast.LENGTH_SHORT).show()
    }

    private fun renderInbox(readPerm: Boolean) {
        container.removeAllViews()
        if (!readPerm) {
            container.addView(hint("未授予读取短信权限，无法比对系统短信库。请到「设置→应用管理→本应用→权限」中允许短信。"))
            return
        }
        val rows = queryInbox(30)
        if (rows.isEmpty()) {
            container.addView(hint("短信库中读不到最近消息。请检查读取短信权限与「读取通知类短信」权限。"))
            return
        }
        container.addView(hint("系统短信库最近 ${rows.size} 条（带 ← 脱敏 的说明权限未开）："))
        for (r in rows) {
            container.addView(buildRow(r))
        }
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFF666666.toInt())
        setPadding(0, 12, 0, 12)
    }

    private data class Row(val address: String, val body: String, val date: Long)

    private fun queryInbox(limit: Int): List<Row> {
        val result = mutableListOf<Row>()
        try {
            contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("address", "body", "date"),
                null, null, "date DESC"
            )?.use { c ->
                while (c.moveToNext() && result.size < limit) {
                    result.add(
                        Row(
                            c.getString(0) ?: "未知",
                            c.getString(1) ?: "",
                            c.getLong(2)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            result.clear()
        }
        return result
    }

    private fun buildRow(r: Row): LinearLayout {
        val matched = KeywordMatcher.hit(keywords, r.address, r.body)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 14, 0, 14)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(TextView(this).apply {
            text = timeFormat.format(Date(r.date))
            textSize = 12f
            setTextColor(0xFF888888.toInt())
        })
        header.addView(TextView(this).apply {
            text = "  " + if (matched != null) "命中「$matched」" else "关键词不匹配"
            textSize = 12f
            setTextColor(if (matched != null) 0xFF2E7D32.toInt() else 0xFF9E9E9E.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(Button(this).apply {
            text = "转发"
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            setPadding(24, 0, 24, 0)
            setOnClickListener { forward(r) }
        })
        layout.addView(header)
        layout.addView(TextView(this).apply {
            text = r.address
            textSize = 12f
            setTextColor(0xFF555555.toInt())
        })
        layout.addView(TextView(this).apply {
            text = r.body.take(120) + if (Redaction.isMasked(r.body)) "  ← 脱敏" else ""
            textSize = 13f
        })
        layout.addView(android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(0xFFEEEEEE.toInt())
        })
        return layout
    }

    private fun forward(r: Row) {
        val webhook = Prefs.getWebhook(this)
        if (webhook.isBlank()) {
            Toast.makeText(this, "请先在主界面配置 Webhook 并保存", Toast.LENGTH_LONG).show()
            return
        }
        val matched = KeywordMatcher.hit(keywords, r.address, r.body)
        val detail = if (matched != null) "手动补发，命中关键词: $matched" else "手动补发（未命中关键词）"
        val logId = ForwardLog.add(
            this, r.date, r.address, r.body, ForwardLog.STATUS_PENDING, detail
        )
        WebhookSender.enqueue(this, webhook, WebhookSender.formatMessage(r.address, r.body, r.date), logId)
        Toast.makeText(this, "已加入发送队列", Toast.LENGTH_SHORT).show()
    }

    private fun granted(perm: String) =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    private fun openOtpPermission() {
        if (!OtpPermission.openEditor(this)) {
            Toast.makeText(this, "无法打开权限设置，请手动进入 设置→应用管理→本应用→其他权限", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "找到「其他权限」→ 允许「读取通知类短信」", Toast.LENGTH_LONG).show()
    }
}
