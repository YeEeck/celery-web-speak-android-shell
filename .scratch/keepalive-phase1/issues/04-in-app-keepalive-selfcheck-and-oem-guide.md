# 04: App 内置保活自检与主流厂商一键引导

**What to build:** 在 Android 壳内构建非侵入式的“后台保活自检与一键引导”闭环：在每次冷启动都会经过的启动入口页展示实时电池优化自检状态卡片，点开进入引导页即可一键弹出系统电池优化豁免确认框、按手机厂商自动提供 5 大主流 ROM（小米/红米、华为/荣耀、OPPO/一加/真我、vivo/iQOO、三星）的后台/省电设置快捷直达（不可达时优雅降级到应用信息详情页）以及最近任务加锁提示；同时通过 `celeryShell.openKeepAliveSettings()` 为后续 Web 设置页按需唤起同一引导页预留入口。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Manifest 声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限，供非 Google Play 分发渠道调用系统一键豁免弹窗
- [ ] 启动入口页展示精简的“后台保活状态”卡片：实时反映 `PowerManager.isIgnoringBatteryOptimizations` 状态，未放行时高亮提醒、已放行时显示就绪；从系统设置切回应用（`ON_RESUME`）时状态自动刷新，且绝不阻塞用户连接服务器
- [ ] 点击卡片打开保活引导页，包含系统电池优化一键按钮：未豁免时优先拉起 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 系统原生一键确认框，若异常或系统无法解析则自动降级跳转到 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 列表页
- [ ] 引导页按 `Build.MANUFACTURER` 自动识别并覆盖 5 大主流厂商阵营（小米/红米、华为/荣耀、OPPO/一加/真我、vivo/iQOO、三星）：提供厂商专属分步文案、最近任务加锁提示与直达系统后台/省电设置按钮；若系统版本变更导致候选 Intent 均不可解析，自动安全降级打开“应用信息详情页”而不崩溃；其他/原生机型仅展示电池优化项与精简通用说明
- [ ] `celeryShell` 新增 `openKeepAliveSettings()` 方法，在 WebView 界面被调用时可安全唤起同一保活引导页，关闭后回到原 WebView 会话且不刷新或销毁页面
- [ ] 为厂商引导解析逻辑编写 JVM 单元测试（JUnit），覆盖 5 大厂商及子品牌识别、首个可解析 Intent 命中、全部不可解析时降级到应用详情页、以及未知/原生机型的精简输出，且测试全部通过
