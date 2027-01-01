# 02: 壳端两级保活：会话级 WakeLock / WifiLock 与 MediaStyle 通知

**What to build:** 在 Android 壳端落地“基础常驻 + 语音会话驱动强保活”的两级保活闭环。保留既有常驻前台服务作为基础层（非语音时不持锁、不激活媒体会话，维持低耗电与旧版 Web 兼容）；同时扩展 `celeryShell` 桥接协议提供 `setVoiceSessionState(active, label)`，当进入活跃语音时自动持有 `PARTIAL_WAKE_LOCK` 与 `WifiLock` 并激活 `MediaSessionCompat`（不抢占独占音频焦点，保持与音乐/视频混播）将保活通知切换为纯状态展示的 `MediaStyle` 通知；离开语音或遭遇任何异常/退出路径时无条件释放全部锁并归位常规通知，杜绝锁泄漏。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] 引入轻量 `androidx.media:media` 依赖（不引入 `Media3`）并在 Manifest 中声明 `WAKE_LOCK`、`ACCESS_WIFI_STATE` 权限
- [x] 扩展 `celeryShell` JS 桥接接口新增 `setVoiceSessionState(active: Boolean, label: String)`，兼容空字符串标签与重复调用幂等，并保留既有 `platform()` / `version()` 行为不变
- [x] 当上报 `active = true` 时：持有非引用计数的 `PARTIAL_WAKE_LOCK` 与 `WifiLock`（API 29+ 用 `WIFI_MODE_FULL_LOW_LATENCY`，API 26–28 用 `WIFI_MODE_FULL_HIGH_PERF`），激活 `MediaSessionCompat`（播放态为 `STATE_PLAYING`，不请求独占音频焦点、不附带通知栏控制按钮），并将前台服务通知更新为 `MediaStyle`（展示传入标签，标签为空时回退默认文案，点击返回应用）
- [x] 当上报 `active = false` 时：立即释放 `WakeLock` 与 `WifiLock`，停用 `MediaSessionCompat`，将前台服务通知恢复为常规低存在感通知，前台服务继续作为基础层运行
- [x] 锁泄漏防线完备：以下任意事件发生时均无条件释放 `WakeLock`、`WifiLock` 并退出 `MediaSessionCompat` 活跃态——WebView 渲染进程崩溃（`onRenderProcessGone`）、WebView 顶层页面重载或销毁、从最近任务划掉应用（`onTaskRemoved`）、主动退出或服务销毁（`onDestroy`）
- [x] 旧版 Web 兼容：当页面从未调用 `setVoiceSessionState` 时，应用稳定处于基础层，不持有 `WakeLock` / `WifiLock`，体验不弱于 v1.1.0
- [x] 建立壳端 JVM 单元测试（JUnit），针对会话保活协调器高层接缝覆盖：进/出语音状态切换、重复事件幂等、空标签默认文案、各类异常与退出路径零锁泄漏、无事件默认基础层行为，且测试全部通过

## Comments

**实现**（分支 `feat/keepalive-phase1`，提交 `9d200d8` / `5d4c6d0` / `81b5046` / `fb75a13`）：

- 依赖与声明（`9d200d8`）：`app/build.gradle.kts` 引入 `androidx.media:media:1.7.0`（未引入 Media3）与 `testImplementation("junit:junit:4.13.2")`；Manifest 新增 `WAKE_LOCK`、`ACCESS_WIFI_STATE`；`app/proguard-rules.pro` 新增 `@JavascriptInterface` 成员保留规则。
- 协调器接缝（`5d4c6d0`）：新增纯 JVM `VoiceSessionKeepAliveCoordinator`，只依赖资源接缝 `VoiceSessionKeepAliveResources`（协调器与接缝均无 Android import）。`voiceSessionChanged(active, label)` 负责进/出/换标签，重复相同 `(active, label)` 零资源动作；空或仅空白的标签回退「语音通话中」；进入中途任一适配器抛异常时逐项回滚已获取的锁/媒体会话并恢复基础通知。`reset()` 供 WebView 异常路径使用（释放 + 停用 + 曾在强保活时恢复基础通知）；`shutdown()` 供服务停止路径使用（同样无条件释放，但不更新通知，由服务移除）；两者均幂等。
- Android 适配器（`5d4c6d0`）：`AndroidVoiceSessionResources` 持有非引用计数 `PARTIAL_WAKE_LOCK`（tag `celery:voice`，不设超时，`@SuppressLint("WakelockTimeout")`）与非引用计数 WifiLock（API 29+ `WIFI_MODE_FULL_LOW_LATENCY`，API 26–28 `WIFI_MODE_FULL_HIGH_PERF`）；`MediaSessionCompat` 仅置 `STATE_PLAYING`、无 actions、无 Callback、不请求音频焦点，离开/销毁时停用并释放；`KeepAliveNotifications` 统一构造通知 ID 1 / 渠道 `keepalive` 的基础通知与纯状态 MediaStyle 通知（标题为标签、点击回 MainActivity、无控制按钮）。
- 服务接线（`5d4c6d0`）：`onCreate` 装配适配器与协调器；`onRenderProcessGone` / `onPageStarted` / `onRelease` 仍经 Ticket 01 的 `KeepAliveService.resetVoiceSession()` → `resetVoiceSessionState()` → `coordinator.reset()` 归位；`onTaskRemoved`、`onDestroy` 与 `onStartCommand` 的无任务守卫调用 `coordinator.shutdown()`，随后仍按既有语义 `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`（并释放 MediaSessionCompat）。服务未运行时 `resetVoiceSession()` / 新增的 `setVoiceSessionState()` 均为空操作，不拉起服务。适配器保存当前通知，`startAsForeground()` 直接使用它，重复 `onStartCommand` 不会把 MediaStyle 通知降级。
- JS 桥接（`81b5046`）：`CeleryShellBridge` 新增 `@JavascriptInterface setVoiceSessionState(active: Boolean, label: String?)`，在 WebView 桥接线程收到调用后经主线程 `Handler` 调 `KeepAliveService.setVoiceSessionState(active, safeLabel)`；`label` 为 null 时按空字符串处理。`platform()` / `version()` 未改。已复核 `onPageStarted` 只对主框架加载触发（SPA 的 pushState/hash 路由与 iframe 不触发），无需额外过滤，仅补充注释。
- 测试（`fb75a13`）：`VoiceSessionKeepAliveCoordinatorTest` 共 12 个 JUnit 用例，经资源接缝的内存假实现验证进/出语音、重复事件幂等、空/空白标签回退、活跃时换标签、`reset()` 的渲染进程/页面重载销毁路径、`shutdown()` 的划掉任务/退出/服务销毁/无任务守卫路径、无事件默认基础层，以及进入阶段任一动作失败后的回滚；未模拟 Android OS 行为。

**验证**（最终代码，工作区干净）：

- `./gradlew testDebugUnitTest assembleDebug` → `BUILD SUCCESSFUL`；测试报告 `tests="12" skipped="0" failures="0" errors="0"`
- `./gradlew assembleRelease` → `BUILD SUCCESSFUL`（R8 通过）；最终 release dex 中 `platform`、`version`、`setVoiceSessionState` 均保留 `@JavascriptInterface` 注解与方法名（mapping：`CeleryShellBridge -> q1.b`，三个方法名未混淆）；`aapt2 dump permissions` 含 `WAKE_LOCK` 与 `ACCESS_WIFI_STATE`
- `./gradlew lintDebug` → `BUILD SUCCESSFUL`，`0 errors, 8 warnings`；8 个 warning 均为既有项（GradleDependency ×3、LockedOrientationActivity、DiscouragedApi、ObsoleteSdkInt、VectorPath、MonochromeLauncherIcon），新增代码无告警
- 未做真机验证：锁 / Wi-Fi / MediaSession 的系统行为需 Ticket 05 拔线真机验收。

**给后续票据的接口**：

- 壳端桥接方法名为 `window.celeryShell.setVoiceSessionState(active, label)`（JS 布尔 + 字符串），Ticket 03 直接按此上报；壳端空标签回退文案为「语音通话中」。
- 通知 ID 约定不变：常驻保活 `keepalive` / ID 1（MediaStyle 仅在 ID 1 上切换），掉线提醒 `renderer_gone` / ID 2；未新增或修改 Ticket 01 的 reset 语义与 PendingIntent requestCode。

**代码审查修复**（提交 `9f28771` / `0ad8e14`）：

- 无任务守卫：`onStartCommand` 在 `shutdown()` 后补 `stopForeground(STOP_FOREGROUND_REMOVE)` 再 `stopSelf()`，停服语义完整。
- 协调器把“清空 `activeLabel` + 逐项释放资源 + 按需恢复基础通知”收拢为 `fallBackToBase(showBaseNotification = ...)`；`reset()` 仍只在曾处于强保活时重发基础通知，`shutdown()` 仍不更新通知，行为与测试可见语义不变（12 个 JUnit 用例全过）。

**代码审查修复：桥接回调代际门控**（提交 `13ef20f`）：

- 新增纯 JVM `CeleryShellBridgeCallbacks`（`BridgeMainThreadQueue` 调度接缝）：`post` 捕获当前代际；`reset()` / `release()` 递增代际并调用 `cancel(token)` 移除队列中同 token 任务；任务执行时再校验代际（及 `release` 后的永久失效），覆盖“取消与投递交错”的竞态。Android 侧 `HandlerBridgeMainThreadQueue` 用 `postAtTime(runnable, token, ...)` + `removeCallbacksAndMessages(token)` 适配。
- `CeleryShellBridge` 的 `setVoiceSessionState` 与 `openKeepAliveSettings` 均经代际门控投递；`WebViewScreen` 在 `onPageStarted` / `onRenderProcessGone` 调用当前 WebView 对应桥接的 `resetCallbacks()`，在 `onRelease` 移除并 `release()`，随后照旧 `KeepAliveService.resetVoiceSession()`。旧页面在 reset 之前发出的回调无法在 reset 之后重新持有 `WakeLock` / `WifiLock` / `MediaSession`，新页面回调仍可正常生效。
- 新增 `CeleryShellBridgeCallbacksTest` 7 个 JVM 用例：正常执行、reset 取消已排队回调、取消失效时仍由代际丢弃、reset 后新回调生效、reset 只影响此前队列、release 永久失效（含取消失效场景）。
- 最终验证：`./gradlew testDebugUnitTest assembleDebug assembleRelease lintDebug` 全通过，共 32 个 JVM 用例（协调器 12 + 引导 13 + 桥接 7）0 失败；release dex 中 `platform` / `version` / `setVoiceSessionState` / `openKeepAliveSettings` 均保留 `@JavascriptInterface` 注解；lint `0 errors, 8 warnings`（均为既有项，无新增）。
