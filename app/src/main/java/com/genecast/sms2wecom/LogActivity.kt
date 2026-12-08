package com.genecast.sms2wecom

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogActivity : AppCompatActivity() {
    private lateinit var container: LinearLayout
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        supportActionBar?.title = "转发记录"

        container = findViewById(R.id.logContainer)

        findViewById<Button>(R.id.btnRefresh).setOnClickListener { render() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { confirmClear() }
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("清空转发记录")
            .setMessage("将删除全部本地记录，不影响已转发的消息。确认清空？")
            .setNegativeButton("取消", null)
            .setPositiveButton("清空") { _, _ ->
                ForwardLog.clear(this)
                render()
                Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun render() {
        container.removeAllViews()
        val records = ForwardLog.recent(this, 200)
        if (records.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "暂无记录。\n\n收到短信后，这里会显示每条短信是否命中关键词、是否成功转发。"
                textSize = 14f
                setPadding(0, 32, 0, 0)
            })
            return
        }

        val (sent, failed) = ForwardLog.todayCounts(this)
        container.addView(TextView(this).apply {
            text = "近 24 小时：成功 $sent 条 / 失败 $failed 条    共 ${records.size} 条记录"
            textSize = 13f
            setTextColor(0xFF666666.toInt())
            setPadding(0, 0, 0, 16)
        })

        for (r in records) {
            container.addView(buildItem(r))
        }
    }

    private fun buildItem(r: ForwardLog.Record): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 18, 0, 18)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        header.addView(TextView(this).apply {
            text = r.status
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(statusColor(r.status))
        })
        header.addView(TextView(this).apply {
            text = "  ${timeFormat.format(Date(if (r.smsTime > 0) r.smsTime else System.currentTimeMillis()))}"
            textSize = 13f
            setTextColor(0xFF888888.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = r.sender
            textSize = 13f
            setTextColor(0xFF555555.toInt())
        })
        item.addView(header)

        if (r.body.isNotBlank()) {
            item.addView(TextView(this).apply {
                text = r.body.take(120)
                textSize = 13f
                setPadding(0, 6, 0, 0)
            })
        }

        if (r.detail.isNotBlank()) {
            item.addView(TextView(this).apply {
                text = r.detail
                textSize = 12f
                setTextColor(0xFF999999.toInt())
                setPadding(0, 4, 0, 0)
            })
        }

        item.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(0xFFEEEEEE.toInt())
        })
        return item
    }

    private fun statusColor(status: String): Int = when (status) {
        ForwardLog.STATUS_SENT -> 0xFF2E7D32.toInt()
        ForwardLog.STATUS_FAILED -> 0xFFC62828.toInt()
        ForwardLog.STATUS_PENDING -> 0xFFF57C00.toInt()
        else -> 0xFF9E9E9E.toInt()
    }
}
