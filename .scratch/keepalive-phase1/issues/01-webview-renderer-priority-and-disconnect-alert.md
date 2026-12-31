# 01: WebView 渲染进程保护与掉线提醒

**What to build:** 为 Android 壳的 WebView 启用后台高优先级渲染进程保护，降低切到大型游戏或相机等高内存应用时 Chromium 渲染进程被系统 LMKD 单独回收的概率；同时把极端内存压力下触发的 `onRenderProcessGone` 自动重建从“完全静默”改为明确提示——应用在前台时弹出简短 Toast，应用在后台时通过独立通知发送一条高可见度掉线提醒（点击可回到应用），避免用户毫无察觉地掉麦。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] WebView 创建后立即配置渲染进程优先级为 `RENDERER_PRIORITY_IMPORTANT` 且不可见时不降级（`waivedWhenNotVisible = false`），保持在 `minSdk = 26` 上无兼容报错
- [ ] 当渲染进程意外终止并触发自动重建时，不再完全静默：若宿主应用当前处于前台可见状态，向用户弹出简短 Toast 提示连接已重载
- [ ] 当渲染进程意外终止且宿主应用当前处于后台不可见状态时，通过独立通知渠道发出一条可滑动清除的掉线提醒通知，点击通知可将应用带回前台，且不覆盖或破坏常驻保活前台服务通知
- [ ] 在 Android 13+ 未授予通知权限时，后台掉线通知的发送路径安全无崩溃
- [ ] 保持既有“切后台不调用 `webView.onPause()` / `pauseTimers()`”以及重建 WebView 后正常恢复页面加载的行为不变
- [ ] 工程编译通过（debug 与 release 构建均无错误）
