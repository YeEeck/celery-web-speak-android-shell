# Wayfinder Map: Web 音频后台保活 (web-audio-keepalive)

## Destination

让 celery-web-speak-android-shell(Android WebView shell)在**任务存在期间**(Home 键 / 切走 / 息屏)保持 WebView 内 LiveKit 语音会话存活,**双向可听可说**;从最近任务划掉即**全关**(FGS 停止、会话断开);进程被系统/OEM 杀死后不自动复活;OEM 保活引导只写进 README,App 内不做引导。

## Notes

- Shell 仓库:celery-web-speak-android-shell(Compose 单 Activity + 全屏 WebView,minSdk 26 / targetSdk 35,已有 `celeryShell` JS bridge)
- Web 仓库:celery-web-speak(LiveKit 2.20.1 / Vue,已有 `isSessionLive()` 状态与 `celeryShell` 识别)
- 已定架构:常驻 FGS(`mediaPlayback` + `microphone` 类型,App 启动时启动);`onTaskRemoved` 停服;WebView 留在 Activity 不迁移;不做开机自启
- 验证设备:小米真机 x1 + 模拟器
- 语言:中文;map 与 ticket 用中文书写
- 相关 skill:/research(子任务)、/grilling(用户决策)、/prototype

## Decisions so far

<!-- 每个 closed ticket 一行:标题 — 结论 gist -->

- [01 · Android 14/15 FGS 类型与权限细则](issues/01-fgs-rules-android-14-15.md) — mediaPlayback|microphone 双类型 FGS 在 targetSdk 35 下无时长限制、前台 Activity 冷启动完全合规;需声明两个 FOREGROUND_SERVICE_* 权限 + RECORD_AUDIO,POST_NOTIFICATIONS 拒绝不影响运行;onTaskRemoved 里 stopForeground(STOP_FOREGROUND_REMOVE)+stopSelf 全关;BOOT_COMPLETED 禁启 mediaPlayback/microphone(不做开机自启)
- [02 · WebView 后台行为与 LiveKit client 2.20.1](issues/02-webview-livekit-background.md) — FGS 保进程后后台双向会话成立:页面隐藏仅触发 timer ~1s 节流(WebRTC live 豁免密集节流),pagehide 后台不触发、LiveKit 不因隐藏暂停音频;web 端只需 `disconnectOnPageLeave: false`,shell 端需 microphone+mediaPlayback FGS 且不调用 onPause/pauseTimers(详见 [research/02-webview-livekit.md](research/02-webview-livekit.md))

## Not yet specified

- 常驻通知的文案/点击行为/图标(依赖原型形态,随 ticket 03 决定)
- 息屏静默期(房间无人说话)是否需要 partial wakelock 保网络(依赖 ticket 02 的 research + ticket 03 的原型结论)
- 实现阶段的代码结构(依赖两个 research 的结论)

## Out of scope

- 开机自启 / BOOT_COMPLETED 复活(进程重启后无 WebView,无保活对象)
- 划掉任务后继续保活(用户已定:划掉 = 全关)
- 会话级启停协调(用户已定:先做常驻,不做 setVoiceSessionActive 之类)
- App 内 OEM 引导(用户已定:只写 README 文档)
