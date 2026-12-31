# 02: 壳端两级保活：会话级 WakeLock / WifiLock 与 MediaStyle 通知

**What to build:** 在 Android 壳端落地“基础常驻 + 语音会话驱动强保活”的两级保活闭环。保留既有常驻前台服务作为基础层（非语音时不持锁、不激活媒体会话，维持低耗电与旧版 Web 兼容）；同时扩展 `celeryShell` 桥接协议提供 `setVoiceSessionState(active, label)`，当进入活跃语音时自动持有 `PARTIAL_WAKE_LOCK` 与 `WifiLock` 并激活 `MediaSessionCompat`（不抢占独占音频焦点，保持与音乐/视频混播）将保活通知切换为纯状态展示的 `MediaStyle` 通知；离开语音或遭遇任何异常/退出路径时无条件释放全部锁并归位常规通知，杜绝锁泄漏。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] 引入轻量 `androidx.media:media` 依赖（不引入 `Media3`）并在 Manifest 中声明 `WAKE_LOCK`、`ACCESS_WIFI_STATE` 权限
- [ ] 扩展 `celeryShell` JS 桥接接口新增 `setVoiceSessionState(active: Boolean, label: String)`，兼容空字符串标签与重复调用幂等，并保留既有 `platform()` / `version()` 行为不变
- [ ] 当上报 `active = true` 时：持有非引用计数的 `PARTIAL_WAKE_LOCK` 与 `WifiLock`（API 29+ 用 `WIFI_MODE_FULL_LOW_LATENCY`，API 26–28 用 `WIFI_MODE_FULL_HIGH_PERF`），激活 `MediaSessionCompat`（播放态为 `STATE_PLAYING`，不请求独占音频焦点、不附带通知栏控制按钮），并将前台服务通知更新为 `MediaStyle`（展示传入标签，标签为空时回退默认文案，点击返回应用）
- [ ] 当上报 `active = false` 时：立即释放 `WakeLock` 与 `WifiLock`，停用 `MediaSessionCompat`，将前台服务通知恢复为常规低存在感通知，前台服务继续作为基础层运行
- [ ] 锁泄漏防线完备：以下任意事件发生时均无条件释放 `WakeLock`、`WifiLock` 并退出 `MediaSessionCompat` 活跃态——WebView 渲染进程崩溃（`onRenderProcessGone`）、WebView 顶层页面重载或销毁、从最近任务划掉应用（`onTaskRemoved`）、主动退出或服务销毁（`onDestroy`）
- [ ] 旧版 Web 兼容：当页面从未调用 `setVoiceSessionState` 时，应用稳定处于基础层，不持有 `WakeLock` / `WifiLock`，体验不弱于 v1.1.0
- [ ] 建立壳端 JVM 单元测试（JUnit），针对会话保活协调器高层接缝覆盖：进/出语音状态切换、重复事件幂等、空标签默认文案、各类异常与退出路径零锁泄漏、无事件默认基础层行为，且测试全部通过
