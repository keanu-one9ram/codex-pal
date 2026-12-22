# AgentPal 3.4.0

Watch Codex tasks and voice activity on Glyph Matrix. A hammer means work is in progress, a question mark means Codex needs your input and a ready signal means there’s a result to review. During supported Gemini or ChatGPT voice sessions, Glyph shows an animated voice pattern.

[Download the Android APK](https://github.com/keanu-one9ram/codex-pal/releases/download/v3.4.0/AgentPal-3.4.0.apk) · [Checksums and release notes](https://github.com/keanu-one9ram/codex-pal/releases/tag/v3.4.0) · [Android source](android/) · [Privacy](PRIVACY.md)

## Try it

1. Use a Nothing phone with Glyph Matrix and Android 13 or later. The layouts target Phone (3) and Phone (4a) Pro. On Phone (4a) Pro, use the always-on Toy. Availability depends on your OS and apps.
2. Install the community APK. It uses the same Android package and signing certificate as Codex Pal Community 3.0.0. If you already have that version, install the update over it.
3. Open AgentPal and set it up in Glyph Toys. Review the permissions in [Privacy](PRIVACY.md). Notification access lets AgentPal detect supported live sessions. The other detection options are optional.
4. Start a task or voice session in the corresponding app. If a pattern does not appear, check the live notification, your selected Toy and the app’s display settings. Signal availability varies by app version and device.

You can download the APK and source without a GitHub account. Basic activity indicators do not need an AgentPal login. The community APK has no OAuth client configured, so account sign-in and quota display are unavailable. The services you use may require their own accounts.

## 中文

[下载 Android 安装包](https://github.com/keanu-one9ram/codex-pal/releases/download/v3.4.0/AgentPal-3.4.0.apk) · [源码](android/) · [隐私说明](PRIVACY.md)

AgentPal 把 Codex 任务状态和语音活动显示在手机背面的 Glyph Matrix 上。小锤表示正在工作，问号表示等你确认，完成提示表示结果已就绪。支持的 Gemini 和 ChatGPT 语音会话也会触发动态灯效。

1. 适用于配备 Glyph Matrix 的 Nothing 手机，最低要求为 Android 13。已为 Phone (3) 和 Phone (4a) Pro 设计布局，后者使用常亮玩具模式。
2. 安装社区版，已装 Codex Pal 社区版 3.0.0 的用户可以直接覆盖升级。
3. 打开 AgentPal，在 Glyph Toys 里选中它。阅读[权限说明](PRIVACY.md)后，根据需要开启通知使用权。前台识别和语音跟随均可选。
4. 在对应应用里发起任务或语音会话。显示效果取决于系统版本、应用版本和实时通知。

安装包和源码无需登录 GitHub 即可下载。查看任务状态和语音灯效无需登录 AgentPal。此版本未配置 OAuth 客户端，暂不提供账号登录和配额显示。第三方服务可能需要独立账号。

## Build

Use JDK 17 and Android SDK 35. The Gradle 8.13 wrapper is included. Review the [Glyph Matrix Developer Kit](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit) license and place the original `glyph-matrix-sdk-2.0.aar` in `android/app/libs/`.

```sh
cd android
./gradlew :app:assembleRelease :app:lintRelease
```

The output is an unsigned community APK in `app/build/outputs/apk/release/`. The signing key, local configuration and standalone Glyph SDK are excluded. An APK signed with your own key cannot update the published build.

This is an independent community project. OpenAI, Google and Nothing are not affiliated with it. See the [personal use terms](LICENSE.md) and [third-party notices](NOTICES.md). Earlier screenshots and the [original demo](images/demo.mp4) show Codex Pal 3.0.
