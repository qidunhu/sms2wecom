# sms2wecom

Android 应用：监听短信验证码，按关键词匹配后转发到企业微信群机器人 Webhook。

## 功能
- 接收 SMS_RECEIVED 广播，提取发件人/内容/时间
- 关键词匹配（逗号分隔，忽略大小写；留空转发全部）
- POST 到企微机器人 Webhook（text 消息）
- 内置限流（18 条/分钟 + 3.2 秒间隔），规避企微 20 条/分钟限制
- 前台服务保活 + 开机自启
- App 内配置 Webhook、关键词、申请权限、发送测试消息

## 构建
GitHub Actions 自动构建，Actions 页面下载 `sms2wecom-debug` artifact。

## 使用
1. 安装 APK
2. App 内填写 Webhook URL 和关键词，保存
3. 点击「申请短信权限」授予短信权限
4. 点击「设置电池不优化」关闭电池优化
5. 系统设置 → 应用管理 → 本应用 → 允许自启动
6. 点击「发送测试消息」验证
