# 03 · 真机最小保活原型验证 (HITL)

## Question

在 shell 仓库实现最小保活原型(常驻 FGS `mediaPlayback`+`microphone` + 通知 + `onTaskRemoved` 停服,接入现有 WebViewScreen),在小米真机 + 模拟器上验证"方案到底行不行":

1. Home / 切走 / 息屏下 LiveKit 音流是否持续(能听 + 能说)
2. 息屏静默期(房间无人说话)连接保持多久、是否掉线
3. 划掉任务是否全关(FGS 停、会话断)
4. 后台时音频焦点被其他 App 抢占的行为与恢复
5. POST_NOTIFICATIONS 被拒时功能是否正常

产出:可复现的验证清单 + 结论(方案可行 / 需要调整哪些点)。需要用户在场配合真机操作。

Type: prototype
Blocked by: 01, 02
Status: resolved

## Answer

**方案成立。** 在小米 Redmi K40(Android 13 / MIUI V816,HyperOS)真机 + 本机 dev 栈(adb reverse)上完成验证。

### 验证矩阵

| 场景 | 结果 |
|---|---|
| 1. Home 切后台 — 收听 | ✅ 电脑说话手机能听到 |
| 2. Home 切后台 — 说话 | ✅(见下方关键发现,修复后) |
| 3. 息屏 — 双向 | ✅ |
| 4. 静默期(息屏后台 10 分钟) | ✅ 进程/FGS/麦克风全存活,LiveKit 零断开,双向功能正常 |
| 5. 划掉任务 | ✅ FGS 停止、participant_left 会话关闭(27 分钟会话即断) |
| 6. 音频焦点被抢(网易云/哔哩播放) | ✅ 混播不打断,麦克风正常 |
| 7. POST_NOTIFICATIONS 拒绝 | ✅ FGS 照常前台运行(通知在任务管理器、不在抽屉) |

### 关键发现(修复):后台麦克风被系统静音 → mic 类型 FGS 解锁

- 症状:后台时 `AudioRecord` 持续输出 `[audioRecordData][mute]`——采集在跑但喂静音,电脑听不到手机
- 根因:**小米在 Android 13 上按 Android 14 的规则执行**——后台麦克风访问要求 `microphone` 类型的 FGS。原型最初只传 `mediaPlayback` 类型位,不符合;把类型位 1<<7(microphone)在 API 29+ 一并传入后彻底解决
- 归因:与 MIUI `enable_record_control`(录音控制)无关——恢复为 1 后依然正常;与省电策略/自启动白名单也无关(白名单开启前后行为一致)
- 推论:Android 14+ 设备上该类型是硬性要求(与 research 01 一致);Android 13 的 MIUI 已按同样规则执行

### 其他发现

- 划掉任务后 MIUI 约 1-2 分钟会为服务"复活"一次进程(即使 START_NOT_STICKY):复活的服务无法重新置前台(系统立即 Cancel FGS 通知),留下空进程随后被回收。语义上"全关"成立,此为小米 cosmetic 怪癖;可选加固:服务启动时检测无任务则立即 stopSelf
- POST_NOTIFICATIONS 被拒后每次冷启动都会重新弹请求(现有 `requestNotificationPermissionIfNeeded` 无记忆)——实现期需处理(如只提示一次)
- 静默期 10 分钟无需 partial wakelock 连接不断;更长时间(小时级)未验证,依赖 OEM 行为
- 长后台(10 分钟)会话存活与省电策略=无限制 + 自启动=允许 的组合有关(第一版配置在 ~16 分钟后会话死亡);确切的归因未做对照实验,文档建议用户开启

### 原型改动(保留到实现期)

- `KeepAliveService`:mediaPlayback|microphone 双类型(API 29+ 全带类型位)、START_NOT_STICKY、onTaskRemoved → stopForeground(STOP_FOREGROUND_REMOVE)+stopSelf、常驻通知(点击回 App)
- Manifest:`FOREGROUND_SERVICE`/`FOREGROUND_SERVICE_MEDIA_PLAYBACK`/`FOREGROUND_SERVICE_MICROPHONE`/`POST_NOTIFICATIONS` 权限 + service 声明 `foregroundServiceType="mediaPlayback|microphone"`
- MainActivity:RECORD_AUDIO 授予后启动服务(mic FGS 的 while-in-use 约束);`usesCleartextTraffic="true"`(仅原型——生产取决于服务器是否 https)
- 红线:不得调用 `webView.onPause()`/`pauseTimers()`(现有代码未调用,保持)
- Web 端(实现期):`createRoom` 传 `disconnectOnPageLeave: false`(research 02,原型未涉及)
