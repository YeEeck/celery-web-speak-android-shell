# 01 · Android 14/15 FGS 类型与权限细则

## Question

targetSdk 35 下,为"常驻后台保活"声明 foreground service 的精确规则是什么?逐一核实官方文档:

1. `foregroundServiceType` 声明 `mediaPlayback` + `microphone` 的 manifest 写法;对应的 `FOREGROUND_SERVICE_MEDIA_PLAYBACK` / `FOREGROUND_SERVICE_MICROPHONE` 权限是否都需要、各自要求的 API 级别与权限类型
2. Android 14 (API 34) `microphone` FGS 的 while-in-use 约束:启动时机是否要求 App 可见且 mic 权限已授予;运行中是否强制 mic 实际在采集(常驻但空闲是否违规)
3. Android 15 (targetSdk 35) 对 FGS 的变更:类型超时限制(dataSync/mediaProcessing)、BOOT_COMPLETED 启动限制是否波及 mediaPlayback/microphone
4. Android 13+ POST_NOTIFICATIONS 被拒绝后:FGS 通知的行为(是否仍出现在任务管理器)、FGS 是否照常运行
5. 划掉任务(onTaskRemoved)时 FGS 的行为;正确全关的写法(stopForeground + stopSelf)
6. Android 12+ 后台启动 FGS 限制:本方案 FGS 由前台 Activity 启动是否完全规避

Type: research
Blocked by: —
Status: resolved

## Answer

结论摘要(完整调查见 [research/01-fgs-rules.md](../research/01-fgs-rules.md)):

- 方案合规成立:`mediaPlayback|microphone` 双类型 FGS 在 targetSdk 35 下无运行时长限制(6 小时超时仅限 dataSync/mediaProcessing/shortService),可跨 Home/切走/息屏常驻。
- 两个 `FOREGROUND_SERVICE_MEDIA_PLAYBACK` / `FOREGROUND_SERVICE_MICROPHONE` 权限均需声明:API 34 新增、normal 级安装时权限;microphone 类型还要求 RECORD_AUDIO 运行时权限(启动时检查,缺失抛 SecurityException)。
- microphone FGS 必须在前台(可见 Activity)且 RECORD_AUDIO 已授予时启动(Android 14 while-in-use 检查);冷启动前台启动完全满足。官方无"必须持续采集"的强制检测,但 Play 政策(非 OS 规则)要求类型真实使用,常驻空闲有政策风险。
- Android 15 BOOT_COMPLETED 限制覆盖 mediaPlayback 与 microphone(禁开机自启,与本方案 Out of scope 一致)。
- POST_NOTIFICATIONS 被拒不影响 FGS 运行;通知不进抽屉但任务管理器仍可见(media session 通知豁免)。
- 全关写法:`onTaskRemoved` 内 `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`(不要设 stopWithTask=true,会失去回调);Task Manager Stop 是 force-stop、无回调。
- 风险点:小米等 OEM 划掉任务可能直接 force-stop 导致回调不达,需真机验证。
