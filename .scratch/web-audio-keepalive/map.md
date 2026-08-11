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
- [03 · 真机最小保活原型验证](issues/03-device-prototype.md) — 小米 K40(A13/MIUI V816)真机全场景通过:后台/息屏双向、静默 10 分钟零断开、划掉全关、音频焦点混播、通知拒绝照常。**关键发现:小米在 A13 上按 A14 规则执行,后台麦克风必须由 mic 类型位(1<<7)FGS 解锁**(mediaPlayback-only 会被系统静音);与 record_control/省电白名单无关。划掉后 MIUI 会做一次惰性空复活(无 FGS 无会话,被回收)
- [04 · README OEM 保活白名单文档](issues/04-oem-whitelist-docs.md) — README.md 随 v1.1.0 交付:保活语义 + 通用电池优化豁免 + 小米/HyperOS 路径(真机核对)+ 华为/OPPO/vivo 资料补全(标注未验证)

## 地图状态

**路线已全部打通,map 完成。** 三个 research/原型 ticket 与文档 ticket 全部 resolved;实现(发版 v1.1.0)已按本 map 的结论执行。后续新 effort 重新开图。

## Not yet specified

- 通知权限被拒后"每次冷启动都重新弹窗"的 UX 处理(原型暴露,实现期定)
- 小时级静默后台的存活边界(10 分钟已验证;更长时间依赖 OEM 行为,随 ticket 04 文档补白名单后复测)
- 实现阶段的代码结构(原型代码在 prototype 分支,需整理进主分支:通知文案、POST_NOTIFICATIONS 单次提示、可选"无任务即 stopSelf"加固)

## Out of scope

- 开机自启 / BOOT_COMPLETED 复活(进程重启后无 WebView,无保活对象)
- 划掉任务后继续保活(用户已定:划掉 = 全关)
- 会话级启停协调(用户已定:先做常驻,不做 setVoiceSessionActive 之类)
- App 内 OEM 引导(用户已定:只写 README 文档)
