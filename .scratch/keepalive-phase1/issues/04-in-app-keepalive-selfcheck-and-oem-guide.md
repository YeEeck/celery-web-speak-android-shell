# 04: App 内置保活自检与主流厂商一键引导

**What to build:** 在 Android 壳内构建非侵入式的“后台保活自检与一键引导”闭环：在每次冷启动都会经过的启动入口页展示实时电池优化自检状态卡片，点开进入引导页即可一键弹出系统电池优化豁免确认框、按手机厂商自动提供 5 大主流 ROM（小米/红米、华为/荣耀、OPPO/一加/真我、vivo/iQOO、三星）的后台/省电设置快捷直达（不可达时优雅降级到应用信息详情页）以及最近任务加锁提示；同时通过 `celeryShell.openKeepAliveSettings()` 为后续 Web 设置页按需唤起同一引导页预留入口。

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] Manifest 声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限，供非 Google Play 分发渠道调用系统一键豁免弹窗
- [x] 启动入口页展示精简的“后台保活状态”卡片：实时反映 `PowerManager.isIgnoringBatteryOptimizations` 状态，未放行时高亮提醒、已放行时显示就绪；从系统设置切回应用（`ON_RESUME`）时状态自动刷新，且绝不阻塞用户连接服务器
- [x] 点击卡片打开保活引导页，包含系统电池优化一键按钮：未豁免时优先拉起 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 系统原生一键确认框，若异常或系统无法解析则自动降级跳转到 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 列表页
- [x] 引导页按 `Build.MANUFACTURER` 自动识别并覆盖 5 大主流厂商阵营（小米/红米、华为/荣耀、OPPO/一加/真我、vivo/iQOO、三星）：提供厂商专属分步文案、最近任务加锁提示与直达系统后台/省电设置按钮；若系统版本变更导致候选 Intent 均不可解析，自动安全降级打开“应用信息详情页”而不崩溃；其他/原生机型仅展示电池优化项与精简通用说明
- [x] `celeryShell` 新增 `openKeepAliveSettings()` 方法，在 WebView 界面被调用时可安全唤起同一保活引导页，关闭后回到原 WebView 会话且不刷新或销毁页面
- [x] 为厂商引导解析逻辑编写 JVM 单元测试（JUnit），覆盖 5 大厂商及子品牌识别、首个可解析 Intent 命中、全部不可解析时降级到应用详情页、以及未知/原生机型的精简输出，且测试全部通过

## Comments

**实现**（分支 `feat/keepalive-phase1`，提交 `19e1beb` / `4def275` / `9dfcb5c` / `5ccb5db`）：

- 纯规则（`19e1beb`）：新增 `keepalive/KeepAliveGuideRules.kt`（无 Android import）。`keepAliveVendorFor()` 按 `Build.MANUFACTURER` 归一 5 大阵营与子品牌（Xiaomi/Redmi/POCO、Huawei/HONOR、OPPO/OnePlus/realme、vivo/iQOO、Samsung）；`KeepAliveIntentSpec` 暴露 label/action/component/extras；`resolveKeepAliveGuide(manufacturer, isIgnoringBatteryOptimizations, canResolve)` 返回电池优化状态、厂商身份、首个可解析候选或应用详情页兜底，未知/原生机型只返回通用提示且不探测厂商候选。
- 引导页与卡片（`4def275`）：Manifest 声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，并加 `<queries>` 覆盖 15 个厂商系统包（Android 11+ 包可见性，保证 `resolveActivity` 能命中）；`SetupScreen` 增加可点击“后台保活状态”卡片，未豁免高亮/已豁免就绪，`ON_RESUME` 自动刷新（`rememberBatteryOptimizationIgnored`）；入口页改为可滚动并加 `imePadding()`，卡片不阻塞连接；`KeepAliveGuideScreen` 提供系统电池优化实时状态与一键按钮（`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` + package URI，`resolveActivity == null` 或任意异常降级 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`）、5 大厂商分步文案/直达按钮/最近任务加锁提示，未知/原生只展示通用提示；`KeepAliveGuideAndroid` 负责真实 Intent 构造、PackageManager 判断、`startActivity` 异常兜底与应用详情页降级。
- 桥接与保活（`9dfcb5c`）：`CeleryShellBridge` 新增 `@JavascriptInterface openKeepAliveSettings()`，WebView 桥接线程经主线程 Handler 调度；Activity 的 `openKeepAliveGuide()` 在 `isFinishing || isDestroyed` 时直接忽略。`KeepAliveGuideScreen` 以覆盖层叠加在根 `Box` 中，`screen` 不切换，`WebViewScreen` 与 WebView 始终留在组合内；关闭引导仅移除覆盖层，不触发 `onRelease`/`loadUrl`/`onPageStarted`，原 WebView 会话不重载。覆盖层根 Surface 消费指针事件，避免点击穿透；返回键由覆盖层的 `BackHandler` 先消费。
- 测试：`KeepAliveGuideResolverTest` 8 个 JUnit 用例覆盖 5 大厂商与子品牌归一、首个可解析候选、候选按序探测、全部不可解析降级、探测回调抛异常、未知/原生精简输出、电池优化状态文案；测试只注入“可解析”回调，不模拟 Android OS/ROM 行为。
- Lint（`5ccb5db`）：本应用仅通过 GitHub Releases / 直装 APK 分发，不使用 Google Play，故用 `@SuppressLint("BatteryLife")` 压制对应告警并注明理由。

**OEM 候选（按顺序，首个 `resolveActivity` 命中即打开）**：小米 `com.miui.powerkeeper/...HiddenAppsConfigActivity`（带 package_name/package_label extras）→ `com.miui.securitycenter/...AutoStartManagementActivity`；华为/荣耀 `com.huawei.systemmanager` 的启动管理/旧版/受保护应用 → `com.hihonor.systemmanager` 启动管理；OPPO/一加/realme `com.oplus.battery` 应用耗电管理、`com.coloros.oppoguardelf` 耗电管理、`com.coloros.safecenter`/`com.oplus.safecenter`/`com.oppo.safe` 自启动、`com.oneplus.security` 启动管理；vivo/iQOO `com.iqoo.secure` 自启动/白名单、`com.vivo.permissionmanager` 自启动、`com.vivo.abe` 后台高耗电；三星 `com.samsung.android.lool`/`com.samsung.android.sm` 的 BatteryActivity 新旧组件。全部不可解析或 `startActivity` 异常时统一打开 `ACTION_APPLICATION_DETAILS_SETTINGS`。

**验证**（最终代码，工作区干净）：

- `./gradlew testDebugUnitTest assembleDebug` → `BUILD SUCCESSFUL`；`KeepAliveGuideResolverTest` 8/8、`VoiceSessionKeepAliveCoordinatorTest` 12/12，共 20 个测试，failures=0 / errors=0 / skipped=0。
- `./gradlew assembleRelease` → `BUILD SUCCESSFUL`（R8 通过）；mapping 显示 `CeleryShellBridge.openKeepAliveSettings()` 方法名保留；`dexdump -a` 确认 release dex 中 `openKeepAliveSettings` 仍带 `@JavascriptInterface` 注解；`apkanalyzer manifest permissions` 含 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`。
- `./gradlew lintDebug` → `BUILD SUCCESSFUL`，0 errors，8 warnings + 1 information，均为既有项（新增 `BatteryLife` 已按非 Play 分发压制）。
- 未做真机验证：真实厂商设置页可达性与系统行为由 Ticket 05 拔线真机验收覆盖。

**代码审查修复**（提交 `5918d7d`）：

- 删除未使用/过度设计的规则面：`KeepAliveIntentSpec.label`、`KeepAliveIntentSpec.action` 与隐式 Intent 支持、`KeepAliveExtraValue.Literal`、`KeepAliveGuide.vendor`；候选仍为完整显式 component + extras，5 大厂商与候选顺序不变。测试覆盖不变，仅把对已删除 getter 的断言改为经 `vendorGuide` 断言。
- 引导页不再二次解析：`KeepAliveGuideScreen` 把本次展示的 `guide.vendorAction` 传给 `KeepAliveGuideAndroid.launchVendorSettings(context, action)`，适配器不再重新执行 `resolveKeepAliveGuide` / 探测候选；`startActivity` 异常与打开失败仍降级到应用详情页。

**代码审查修复：exported 校验与候选顺次降级**（提交 `93e0932`）：

- `KeepAliveGuideAndroid.canResolve` 与 `startSafely` 统一改用 `packageManager.resolveActivity(intent, MATCH_DEFAULT_ONLY)`，并校验 `ResolveInfo.activityInfo.exported == true` 且本应用已持有 Activity 声明的权限（`activityInfo.permission` 为空或 `checkSelfPermission` 已授予），避免未导出/受权限保护的 ROM 系统页在 `startActivity` 时抛 `SecurityException`。
- `KeepAliveVendorAction.Launch` 改为携带按优先级排序的完整候选列表 `candidates`；解析阶段仍按顺序探测并在首个可解析候选处提前结束，只决定“可直达还是应用详情页兜底”。新增纯 JVM `launchKeepAliveVendorAction(action, tryLaunch, openAppDetails)`：按候选顺序逐个尝试启动，前一个返回失败或抛异常则继续下一个，全部失败才统一调用一次 `openAppDetails`；`OpenAppDetails` 直接打开应用详情页，无厂商入口返回 `false`。`launchVendorSettings` 复用该函数，引导页仍使用展示时解析出的 `guide.vendorAction`，不重新选择厂商/候选集合。
- `KeepAliveGuideResolverTest` 增至 13 个 JVM 用例，新增覆盖：首候选启动失败自动回退次候选且不降级应用详情页、首个成功即停止、启动抛异常继续后续候选、全部候选失败只降级应用详情页一次、`OpenAppDetails` 直达与空动作不动作；原“首个命中”用例更新为断言完整候选列表保留且探测在首个可解析处停止。
- 最终验证：`./gradlew testDebugUnitTest assembleDebug assembleRelease lintDebug` 全通过，共 32 个 JVM 用例（引导 13 + 协调器 12 + 桥接 7）0 失败；release dex 仍保留全部 `@JavascriptInterface` 注解；lint `0 errors, 8 warnings`（均为既有项，无新增）。
