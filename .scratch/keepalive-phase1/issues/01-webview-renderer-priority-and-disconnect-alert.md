# 01: WebView 渲染进程保护与掉线提醒

**What to build:** 为 Android 壳的 WebView 启用后台高优先级渲染进程保护，降低切到大型游戏或相机等高内存应用时 Chromium 渲染进程被系统 LMKD 单独回收的概率；同时把极端内存压力下触发的 `onRenderProcessGone` 自动重建从“完全静默”改为明确提示——应用在前台时弹出简短 Toast，应用在后台时通过独立通知发送一条高可见度掉线提醒（点击可回到应用），避免用户毫无察觉地掉麦。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] WebView 创建后立即配置渲染进程优先级为 `RENDERER_PRIORITY_IMPORTANT` 且不可见时不降级（`waivedWhenNotVisible = false`），保持在 `minSdk = 26` 上无兼容报错
- [x] 当渲染进程意外终止并触发自动重建时，不再完全静默：若宿主应用当前处于前台可见状态，向用户弹出简短 Toast 提示连接已重载
- [x] 当渲染进程意外终止且宿主应用当前处于后台不可见状态时，通过独立通知渠道发出一条可滑动清除的掉线提醒通知，点击通知可将应用带回前台，且不覆盖或破坏常驻保活前台服务通知
- [x] 在 Android 13+ 未授予通知权限时，后台掉线通知的发送路径安全无崩溃
- [x] 保持既有“切后台不调用 `webView.onPause()` / `pauseTimers()`”以及重建 WebView 后正常恢复页面加载的行为不变
- [x] 工程编译通过（debug 与 release 构建均无错误）

## Comments

**实现**（提交 `ca23911`，分支 `feat/keepalive-phase1`）：

- `WebViewScreen.kt`：创建 WebView 时立即调用 `setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)`。`onRenderProcessGone` 先调用 `KeepAliveService.resetVoiceSession()`，再 `webViewKey++` 重建（新 WebView 在 factory 中重新 `loadUrl(url)`）；Activity 生命周期 ≥ `STARTED` 时弹 Toast「连接已重载，请检查语音状态」，处于 `CREATED`（已 onStop 的后台态）时调用 `RendererGoneNotifier.show(ctx)`，销毁中不提醒。
- `RendererGoneNotifier.kt`（新增）：独立渠道 `renderer_gone`（`IMPORTANCE_HIGH`，可滑动清除，`setAutoCancel(true)`），点击回 `MainActivity`；通知 ID 2、PendingIntent requestCode 2，与常驻保活通知（渠道 `keepalive`、ID 1）互不覆盖。Android 13+ 先检查 `POST_NOTIFICATIONS`，未授予直接返回，不崩溃。
- `KeepAliveService.kt`：新增显式归位入口 `KeepAliveService.resetVoiceSession()`：服务 `onCreate` 登记实例、`onDestroy` 清空，服务未运行时为空操作（不拉起服务、不抛异常）。实现点 `private fun resetVoiceSessionState()` 当前为空，供 Ticket 02 接入 WakeLock/WifiLock/MediaSession 释放与通知归位（要求幂等、主线程调用）。
- 顶层页面重载（`onPageStarted`）与 WebView 销毁（`onRelease`，含 renderer-gone 重建时旧 WebView 的释放）也调用同一 reset hook；`onTaskRemoved` 与服务 `onDestroy` 的释放留给 Ticket 02。
- 未改动后台行为：仍无 `webView.onPause()` / `pauseTimers()`，重建后正常重新加载页面。
- 未新增 JUnit 测试：本票没有纯 JVM 可观测接缝（渲染进程优先级、WebView 回调、通知权限均为 Android OS 行为）；JUnit 基座由 Ticket 02/04 引入。
- 未做真机验证（需制造渲染进程被杀）；本票验收为构建级。

**验证**（工作区干净，分支 `feat/keepalive-phase1`）：

- `./gradlew testDebugUnitTest assembleDebug` → `BUILD SUCCESSFUL`（`testDebugUnitTest NO-SOURCE`，仓库尚无单测）
- `./gradlew assembleRelease` → `BUILD SUCCESSFUL`（R8 通过）
- `./gradlew lintDebug` → `BUILD SUCCESSFUL`（0 errors, 8 warnings，均为既有问题；新增代码无 lint 告警）

**给 Ticket 02 的接口约定**：

- 唯一 reset 入口：`KeepAliveService.resetVoiceSession()`；服务实例由 `runningInstance` 在 `onCreate` / `onDestroy` 维护。需在主线程调用。
- 已接好三个调用点：`onRenderProcessGone`、主框架 `onPageStarted`、WebView `onRelease`。Ticket 02 无需重复添加，只需填充 `resetVoiceSessionState()`，并补上 `onTaskRemoved` 与 `onDestroy` 的释放。
- 通知 ID 约定：常驻保活 `keepalive` / ID 1；掉线提醒 `renderer_gone` / ID 2、PendingIntent requestCode 2。更新保活通知请只操作 ID 1，不要用 `cancelAll()`（会清掉掉线提醒）。

**代码审查修复**（提交 `9f28771`）：

- 掉线提醒通知此前从未被取消，划掉任务/退出后会残留。`RendererGoneNotifier` 新增幂等的 `cancel(context)`（只取消 ID 2，不触碰常驻保活通知 ID 1）；`KeepAliveService.onTaskRemoved`、`KeepAliveService.onDestroy` 与主动退出路径 `MainActivity.exitApp()`（在 `stopService` 异步执行前同步清理）均调用它。
