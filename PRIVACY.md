# AgentPal 3.4.0 · Privacy

**Notification access.** Android grants broad access. AgentPal looks for supported live ChatGPT and Google notifications and uses their status to select a Glyph pattern on your phone. Notification bodies are processed locally.

**Optional accessibility service.** With your permission, AgentPal checks the active window for ChatGPT voice controls or Gemini panel identifiers. It does not save or upload notification bodies or screen text.

**Voice Follow.** The app uses available speech and playback indicators. The optional fallback meter requires Android’s microphone permission to measure output levels. It does not record microphone audio or save a volume history. Turn Voice Follow off in the app’s display settings. Other accessibility and notification permissions can be revoked in Android settings.

**Network and local storage.** The app declares Internet access for optional account features. The distributed community APK has no OAuth client configured. Sign-in and account usage retrieval are disabled. Builds configured for account access request usage information directly from OpenAI, store account data locally using encryption and clear that data on sign-out. Display settings and status information stay on the device. Only share copied diagnostics after reviewing them. External links open in your browser.

## 隐私说明

**通知使用权**　Android 授予的通知读取范围较广。AgentPal 在本机识别受支持的 ChatGPT 和 Google 实时通知，根据会话状态切换 Glyph 图案。

**可选的无障碍服务**　授权后，应用检查前台窗口里的 ChatGPT 语音控件或 Gemini 语音面板标识。通知正文和窗口文字不会保存或上传。

**语音跟随**　应用会参考发声和播放状态。可选的输出音量检测需要 Android 麦克风权限。应用不录制麦克风声音，也不保存音量历史。可在应用的显示设置中关闭语音跟随，在系统设置中撤销其他权限。

**联网与本地存储**　应用为可选账号功能声明了联网权限。公开的社区安装包没有配置 OAuth 客户端，无法登录和查询配额。自行配置账号功能的版本会直接向 OpenAI 查询配额，在本机加密保存账号数据，退出登录时清除。显示偏好和状态信息留在设备上。分享诊断信息前请先检查内容。外部链接由浏览器打开。
