package com.genecast.sms2wecom

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.provider.Telephony

/**
 * 成为「默认短信应用」必需的四个组件。
 *
 * 只有声明齐全，系统才会把本应用列入默认短信应用选择列表，并发送
 * android.provider.Telephony.SMS_DELIVER —— 短信到达 Telephony 层的第一手广播，
 * 早于短信库查询过滤和通知层脱敏，因此能拿到未脱敏的验证码原文，与锁屏无关。
 * 这四个组件不实现实际收发/彩信功能（本机只收不发），仅用于取得默认应用资格。
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.SMS_DELIVER_ACTION) {
            SmsReceiver.process(context, intent, "SMS_DELIVER（默认短信应用）")
        }
    }
}

class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // 占位：不处理彩信
    }
}

class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

class ComposeSmsActivity : Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
