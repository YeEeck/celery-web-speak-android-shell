# Spec: Android 壳保活加固（阶段一）

**Status:** ready-for-agent

## Problem Statement

在 v1.1.0 落地常驻前台服务（`mediaPlayback|microphone`）后，用户在真实使用 Celery Web Speak Android 壳应用时仍频繁遭遇**后台语音中断与软件被杀**：

1. 切到后台打开大型游戏或相机等高内存应用后，WebView 的独立 Chromium 渲染进程优先级下降并被系统 LMKD 单独回收，触发静默重载页面，导致用户毫无察觉地掉麦。
2. 拔掉充电线息屏进入 Doze 后，仅有前台服务无法阻止 CPU 休眠和 Wi-Fi 进入低功耗省电模式，静默一段时间后 WebRTC 音频流即断连（此前原型仅在 USB 插线状态下验证，未能暴露此问题）。
3. 现有常驻通知仅为低优先级普通通知且未关联活跃媒体会话，在国产 ROM（HyperOS、ColorOS、OriginOS、HarmonyOS 等）上容易被墓碑机制冻结或被判定为空跑高耗电而查杀。
4. 绝大多数普通用户不会翻阅仓库 README，未关闭电池优化、未配置厂商后台放行与最近任务加锁时，在国产 ROM 上小时级后台几乎必杀。

## Solution

在保持 v1.1.0 既有产品语义（任务存在期间保活、划掉最近任务即全关、被杀不自动复活、不做开机自启、与音乐/视频应用正常混播）的前提下，构建**两级保活 + 渲染进程保护 + App 内置一键引导**的阶段一加固体系：

1. **WebView 渲染进程锁定与掉线可见化**：将 WebView 渲染进程锁定为不可见时不降级的高优先级；万一在极端内存压力下仍发生渲染进程被杀并自动重建，不再静默丢麦，而是立即在前台提示或向后台用户发送高可见度掉线提醒通知。
2. **两级保活架构（基础常驻 + 语音会话驱动强保活）**：
   - **基础层**：保留 App 前台启动、划掉任务全关的轻量常驻前台服务，保证非语音状态下切后台仍能维持 WebSocket 在线（含接收 1:1 来电）、规避 Android 14+ 后台启动 `microphone` 前台服务的合规限制，并对尚未升级的旧版 Web 服务端天然向后兼容。
   - **强保活层**：扩展 `celeryShell` 桥接协议，由 Web 端同步频道语音与 1:1 通话的活跃状态；仅在活跃语音期间持有 `PARTIAL_WAKE_LOCK`、`WifiLock` 并激活关联 `MediaSession` 的 `MediaStyle` 通知（不抢占独占音频焦点，保持混播）；退出语音或发生页面崩溃/重载/退出时无条件释放全部锁并归位常规轻通知，避免挂机空耗电被系统标红。
3. **App 内置保活自检与国产 ROM 一键引导**：在每次冷启动都会经过的启动入口页提供实时电池优化自检卡片，点开进入引导页即可一键弹出系统电池优化豁免确认框、按机型厂商智能直达后台/省电设置（不可达时优雅降级到应用详情页）并提示最近任务加锁，同时预留 `celeryShell` 唤起能力供后续 Web 设置页接入。

## User Stories

1. 作为正在语音频道挂机的 Android 用户，我希望切到后台玩大型游戏或使用相机时，WebView 渲染进程不被系统轻易单独回收，从而避免说话途中突然掉麦。
2. 作为正在语音频道挂机的 Android 用户，我希望在极端内存不足导致页面被迫重建时，前台能看到简短提示、后台能收到可点击返回应用的掉线提醒通知，从而第一时间知道自己已中断而非继续对着空气说话。
3. 作为拔掉充电线息屏挂语音的 Android 用户，我希望在活跃语音期间手机不会因为 CPU 休眠导致语音频道或通话断流，从而能在长时间息屏静默后依然双向可听可说。
4. 作为亮屏切到其他应用的 Android 用户，我希望活跃语音期间 Wi-Fi 保持低延迟工作状态，从而减少后台切应用时的语音卡顿与丢包。
5. 作为使用国产 ROM 手机的 Android 用户，我希望活跃语音期间系统能将本应用识别为正在进行活跃媒体播放，从而显著降低被厂商墓碑机制冻结或后台查杀的概率。
6. 作为拒绝了系统通知权限（Android 13+）的 Android 用户，我希望进入语音后的 `MediaStyle` 通知依然能凭借媒体会话豁免策略在通知栏呈现，从而随时掌握当前语音状态并一键返回应用。
7. 作为正在语音的 Android 用户，我希望在通知栏中一眼看到当前所在的频道名或 1:1 通话对象名称，并能点击通知直接回到应用页面。
8. 作为边挂语音边听音乐或刷视频的 Android 用户，我希望进入语音和激活媒体会话时不会抢占独占音频焦点，从而继续与音乐、视频应用正常混播而不互相暂停。
9. 作为挂在应用里但尚未进入语音频道或通话的 Android 用户，我希望在空闲切后台息屏时应用不持有 `WakeLock` 和 `WifiLock`，从而不造成无意义的待机耗电、也不被系统标为高耗电异常。
10. 作为暂未进语音频道但切到后台的 Android 用户，我希望基础保活服务仍保持运行，从而能及时收到 1:1 语音来电并快速切回应用，无需重新加载整页。
11. 作为参与 1:1 语音通话（呼出、响铃或通话中）的 Android 用户，我希望通话期间与频道语音一样自动开启强保活保护，避免通话切后台或息屏中断。
12. 作为同时处于频道语音与 1:1 语音通话的 Android 用户，我希望只有当两类语音会话都彻底退出后壳端才释放强保活资源，避免退出其中一方时误杀另一方的后台保护。
13. 作为在异常场景下遭遇页面刷新、渲染进程崩溃或退出应用的 Android 用户，我希望壳端无条件释放所有已持有的 `WakeLock`、`WifiLock` 与活跃 `MediaSession`，从而杜绝任何永久耗电的锁泄漏。
14. 作为从最近任务划掉应用的 Android 用户，我希望保活服务、各类系统锁与媒体会话全部立即停止并清理通知，维持“划掉即全关”的明确预期。
15. 作为使用新版 Android 壳连接尚未升级的旧版 Web 服务端的用户，我希望应用无需依赖新协议也能平稳运行在基础保活层且保有渲染进程优先级保护，不出现报错、不弱于 v1.1.0，也不会错误常驻 `WakeLock`。
16. 作为使用普通桌面/手机浏览器或旧版 Android 壳访问新版 Web 端的用户，我希望 Web 端新增的语音状态上报逻辑静默跳过、不抛出任何异常，完全不影响既有语音功能。
17. 作为首次安装或尚未放行后台保活的 Android 用户，我希望在启动入口页一眼看到当前电池优化是否已豁免的自检状态，而不需要去翻阅开发者文档。
18. 作为尚未豁免电池优化的 Android 用户，我希望在保活引导页点击按钮即可直接弹出系统原生“忽略电池优化”一键确认框，无需在多层系统设置里手动翻找应用。
19. 作为在系统一键弹窗不可用设备上的 Android 用户，我希望点击电池优化按钮时能自动降级跳转到系统的电池优化列表页，保证操作路径不死胡同。
20. 作为使用小米/红米、华为/荣耀、OPPO/一加/真我、vivo/iQOO 或三星手机的用户，我希望引导页能自动识别我的手机厂商，提供对应后台/省电设置的快捷直达入口与精简步骤提示，并在系统版本改名无法直达时自动降级打开应用信息详情页。
21. 作为使用原生 Android 或其他小众品牌手机的用户，我希望引导页仅展示电池优化自检与简洁通用提示，不被无关国产厂商的步骤干扰。
22. 作为配置完系统设置后返回应用的 Android 用户，我希望引导页与启动入口页的自检状态自动实时刷新为“已就绪”，立即获得明确反馈。
23. 作为进入全屏 WebView 后想重新调整后台保活设置的 Android 用户，我希望不需要强行反复弹窗打扰我，同时壳端为 Web 设置页预留按需唤起保活引导页的能力。
24. 作为负责发版验收的维护者，我希望能在拔掉 USB 线的真实环境与系统诊断工具中验证息屏 30 分钟不断流、后台切重型应用不重载以及精确的锁获取/释放行为，确保阶段一加固真实有效而非纸面生效。

## Implementation Decisions

### 1. 两级保活状态模型

- **基础层（常驻）**：沿用既有常驻前台服务（`mediaPlayback|microphone` 双类型，在应用可见且 `RECORD_AUDIO` 已授予后由前台启动；`START_NOT_STICKY` + 无任务守卫；`onTaskRemoved` 与主动退出均执行 `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`）。基础层不持有 `WakeLock` / `WifiLock`，不激活 `MediaSession`，保持低存在感通知。
- **强保活层（语音会话驱动）**：在常驻保活服务内引入一层独立的“会话保活协调器”，管理活跃状态与标签：
  - 当进入活跃语音时：获取非引用计数的 `PARTIAL_WAKE_LOCK`、获取非引用计数的 `WifiLock`（API 29+ 使用 `WIFI_MODE_FULL_LOW_LATENCY`，API 26–28 降级为 `WIFI_MODE_FULL_HIGH_PERF`）、激活 `MediaSessionCompat`（状态置为 `STATE_PLAYING`，不暴露动作位、不请求独占音频焦点），并将前台通知更新为纯状态展示的 `MediaStyle` 通知（展示当前频道名或通话对象名称，空值时回退默认文案“语音通话中”，点击返回应用）。
  - 当退出活跃语音、渲染进程崩溃、WebView 顶层页面重载或销毁、或服务停止/划掉任务时：无条件释放 `WakeLock` 与 `WifiLock`，停用 `MediaSessionCompat`，将通知恢复为常规轻提示（服务停止时则直接移除通知）。
- **依赖选型**：Android 壳端仅引入轻量的 `androidx.media:media`（1.7.0），不引入重型的 `Media3`；因为音频采集与播放均在 WebView 内完成，原生侧无需播放器实现。
- **分发策略与权限声明**：本应用仅通过 GitHub Releases / 直装 APK 分发，不上架 Google Play。Manifest 新增 `WAKE_LOCK`、`ACCESS_WIFI_STATE` 与 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限。

### 2. WebView 渲染进程保护与掉线提醒

- 创建 WebView 时立即调用 `setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, false)`（`minSdk = 26` 原生可用，无需版本分支）。
- 渲染进程被系统杀死触发 `onRenderProcessGone` 时：
  1. 立即通知保活服务归位会话状态并释放所有强保活锁；
  2. 执行既有的 WebView 自动重建流程；
  3. 根据当前应用是否处于前台分支提醒：前台弹短 Toast 告知连接已重载，后台通过独立通知渠道发送一条高可见度掉线提醒通知（可滑动清除，点击返回应用，不替代常驻保活通知）。
- 配置变化不重建 Activity：`MainActivity` 声明 `configChanges="orientation|screenSize|smallestScreenSize|screenLayout|uiMode|keyboardHidden"`，使系统深色/浅色模式切换（`uiMode`）与小窗/分屏（`screenLayout|smallestScreenSize`）只触发 `onConfigurationChanged` 而不销毁 Activity，避免 WebView 被释放导致语音中断。Compose 主题通过 `LocalConfiguration` 读取 `uiMode` 自动重算；状态栏图标按 Web 深色头部固定为浅色，不随系统模式翻转。

### 3. `celeryShell` JS 桥接协议扩展（双向兼容）

- 保留既有方法：`platform(): String`、`version(): String`。
- 新增壳端暴露方法（调用线程经主线程调度到保活服务 / UI 导航，空安全防御）：
  - `setVoiceSessionState(active: Boolean, label: String)`：驱动强保活层启停与通知文案刷新。允许 `label` 为空字符串；重复传入相同的 `(active, label)` 视为幂等无副作用操作。
  - `openKeepAliveSettings()`：按需唤起壳端内置的“后台保活引导页”。
- **旧版 Web 降级**：若服务端页面从未调用 `setVoiceSessionState`，壳端稳定保持在基础层，既享有常驻前台服务与渲染进程优先级锁，也不会误常驻 `WakeLock`。
- **Web 端统一状态上报**：在 Web 端语音聚合 store 中集中观察两类语音状态：
  - 频道语音活跃态：`connecting`、`connected`、`reconnecting`
  - 1:1 语音通话活跃态：`outgoing`、`ringing`、`active`
  - 任一活跃即计算 `active = true`，标签优先呈现当前活跃通话对象或频道名称；仅当两者均非活跃时上报 `active = false`。
  - 仅在汇总后的 `(active, label)` 实际变化时调用 `window.celeryShell?.setVoiceSessionState?.(active, label)`，对普通浏览器和旧版 Android 壳完全无害。

### 4. App 内置保活自检与国产 ROM 引导

- **入口与非侵入原则**：在每次冷启动都会经过的启动入口页底部/醒目位置增加精简的“后台保活状态”卡片（监听页面 `ON_RESUME` 实时刷新 `PowerManager.isIgnoringBatteryOptimizations` 状态，未放行高亮提示、已放行显示就绪；绝不阻塞用户进入服务器）。全屏 WebView 内不叠加常驻悬浮窗，也不主动弹出打断式弹窗，仅通过 `celeryShell.openKeepAliveSettings()` 保留后续从 Web 设置页按需唤起的通道。
- **引导页结构**：
  1. **系统电池优化（通用必选）**：实时状态指示 + 一键按钮，优先发起 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 系统一键确认框，异常或不可解析时降级跳转 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`。
  2. **厂商专属后台放行（按 `Build.MANUFACTURER` 自动识别）**：内置规则覆盖 5 大主流阵营——小米/红米（MIUI/HyperOS）、华为/荣耀（EMUI/HarmonyOS/MagicOS）、OPPO/一加/真我（ColorOS）、vivo/iQOO（OriginOS）、三星（One UI）。每家维护按优先级排序的候选 Intent 列表，调用前检测系统是否可解析，首个命中即直达；若全部失效则统一降级打开“应用信息详情页”，并配精简分步操作文案。非上述厂商（含原生 Android）不展示冗余厂商卡片。
  3. **最近任务加锁提示**：向国产 ROM 用户简明提示在多任务卡片中下拉或长按锁定应用。

## Testing Decisions

### 什么是好测试

- 只测试通过高层接缝可观测的外部行为（状态迁移结果、发出的资源动作、路由/降级决策、向桥接接口上报的调用序列），不耦合内部私有字段、协程调度细节或具体系统 SDK 私有实现。
- 不强行在 JVM 中伪造 Android OS 的 Doze、LMKD 或厂商 ROM 行为；系统边界行为交由拔线真机专项验收覆盖。

### 被测模块与测试接缝

1. **Android 壳端 · 会话保活协调器接缝（新增 JVM 单测，JUnit）**：
   - 隔离底层的 `WakeLock` / `WifiLock` / `MediaSession` / 通知更新为极薄适配接口，在纯 JVM 中直接向协调器喂入 `voiceSessionChanged`、`renderProcessGone`、`webViewReloadOrRelease`、`taskRemoved` 等事件序列，断言资源获取/释放配对、重复事件幂等、异常路径零锁泄漏以及无事件时的基础层默认行为。
   - 先例：Android 壳仓库目前无既有自动化测试，本阶段引入轻量 JUnit 作为首个 JVM 单测基础。
2. **Android 壳端 · 厂商引导解析器接缝（JVM 单测，JUnit）**：
   - 纯函数/解析器接缝，传入 `manufacturer`、电池优化状态及“候选 Intent 可解析判定”回调，验证 5 大厂商识别与子品牌归一、首选直达命中的决策、全部不可达时自动降级到应用详情页的决策，以及原生/未知机型的精简输出。
3. **Web 端 · 语音状态同步接缝（Vitest）**：
   - 注入模拟的 `window.celeryShell` 记录 `setVoiceSessionState` 调用参数与次数，驱动频道语音与 1:1 通话状态组合切换，验证单会话进出、双会话并存与先后退出、状态未实质变化时的去重、以及非壳端或旧版壳缺方法时的静默安全。
   - 先例：沿用 `celery-web-speak` 既有 Vitest 语音桥接测试模式（如既有覆盖层桥接与语音状态标签单元测试）。
4. **拔线真机端到端验收**：
   - 严格拔掉 USB 数据线（采用 Wi-Fi ADB 或离线日志），覆盖息屏静默 ≥ 30 分钟不断流、切大型游戏/相机不触发 WebView 重载、`dumpsys power` / `dumpsys wifi` 零锁泄漏核对、音乐/视频混播不打断、划掉任务全关、引导页真实跳转/状态刷新与旧版 Web 兼容验证。

## Out of Scope

- **阶段二网络/Web 侧长重连与网络切换联动**：例如延长 LiveKit 默认重连策略、原生 `ConnectivityManager` 网络变化主动通知 Web 重连等。
- **通知栏双向语音控制按钮**：例如在 `MediaStyle` 通知上提供“静音 / 退出语音”按钮及壳→Web 双向状态回传（留待阶段二评估多会话控制语义后再做）。
- **Google Play 合规适配**：不使用受限的 Play 电池优化跳转策略，也不针对 Play 审核重写常驻 `microphone` 前台服务。
- **开机自启、被杀自动复活、划掉任务继续保活**：继续严格遵守既定产品边界，不做黑科技保活。
- **修改 Web 端 `pagehide` / 离开信标逻辑**：沿用 v1.1.0 已验证结论，真实卸载时仍正常发送离开信标。

## Further Notes

- **与 v1.1.0 决策的演进说明**：v1.1.0 阶段曾将“会话级启停协调”与“App 内 OEM 引导”列为 Out of scope；本阶段（阶段一）基于真实用户反馈的后台断流与国产 ROM 查杀问题，正式将其纳入方案，并升级为“基础 FGS 常驻 + 强保活会话驱动”的两级模型。
- **关于 `WIFI_MODE_FULL_LOW_LATENCY` 的系统边界**：Android 10+ 下该模式主要在亮屏（含切后台跑其他前台应用）期间生效，熄屏后系统可能降级 Wi-Fi 功耗模式；因此熄屏保活的核心防线是 `PARTIAL_WAKE_LOCK` + 系统电池优化豁免 + 活跃 `MediaSession` 组合，三者缺一不可。
- **双仓库发布顺序友好**：壳端与 Web 端均做了向后兼容处理——先发壳端或先发 Web 端均不会破坏现有用户；两者均更新后自动激活完整的会话级强保活能力。
