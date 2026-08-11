# 02 · WebView 后台行为与 LiveKit client 2.20.1(调查结论)

调查日期:2026-08-11。对应 ticket:[issues/02-webview-livekit-background.md](../issues/02-webview-livekit-background.md)。

## 一句话结论

**可行**:常驻 `microphone` + `mediaPlayback` 双类型 FGS 保住进程后,WebView 页面隐藏(Activity onStop)只会把 JS timer 节流到 ~1 秒粒度(LiveKit 会话"WebRTC in use"使密集节流永不生效),WebRTC 音频收发、evaluateJavascript、麦克风访问(FGS 解除 while-in-use 限制)全部继续,**后台双向可听可说成立**;`pagehide` 在后台不触发,web 端现有 pagehide 处理(LiveKit 自动断开、离开频道 beacon、关 socket)都不会误伤后台会话。web 端唯一必要改动是 `disconnectOnPageLeave: false`;shell 端需要按 ticket 01 落地 FGS 且**不得**在 onStop 调用 `webView.onPause()`/`pauseTimers()`。

---

## 问题 1:Chromium WebView 在宿主 Activity onStop / 不可见时的行为

### 1a. 页面可见性:Activity 后台 → WebView 页面进入 hidden(visibilitychange 触发)

- Android 视图体系:Activity stop 后窗口隐藏,视图树收到 `onWindowVisibilityChanged(GONE)`。
- Chromium WebView 把窗口可见性转发给 WebContents:`AwContents.onWindowVisibilityChanged` → `setWindowVisibilityInternal` → `postUpdateWebContentsVisibility` → `updateWebContentsVisibility()` → `mWebContents.updateWebContentsVisibility(Visibility.HIDDEN)`。
  来源:chromium 源码 `android_webview/java/src/org/chromium/android_webview/AwContents.java`(`onWindowVisibilityChanged` 约 5000 行、`setWindowVisibilityInternal` 约 3759 行、`updateWebContentsVisibility` 约 3767 行):
  https://github.com/chromium/chromium/blob/main/android_webview/java/src/org/chromium/android_webview/AwContents.java
- 结果:宿主 Activity 不可见时页面即 hidden,`document.visibilityState === 'hidden'`、`visibilitychange` 触发。**不依赖**宿主调用 `webView.onPause()`。
- **`pagehide` 不会在后台触发**:Page Lifecycle API 的状态机里,`pagehide` 只在页面走向 terminated(导航/卸载,`persisted=false`)或 bfcache(`persisted=true`)时触发;hidden 由 `visibilitychange` 表达。Home 键/切走不导航 → 无 pagehide。
  来源:https://developer.chrome.com/docs/web-platform/page-lifecycle-api(状态迁移表:hidden→terminated 触发 pagehide;passive↔hidden 触发 visibilitychange)
- 推论:web 端和 LiveKit 里所有挂在 `pagehide`/`beforeunload` 上的"离开"逻辑(见问题 3、4)在后台保活期间**不会**被触发。

### 1b. JS timer 节流:隐藏后 1 秒粒度;LiveKit 会话豁免密集节流

Chrome/WebView 共享同一 Blink scheduler,规则(Chrome 88 起,公开文档):

- 背景节流(Throttling):页面 hidden 时,定时器**每秒检查一次**;满足以下任一条件即豁免为"最小节流":页面可见、页面最近 30 秒内发出过声音(任何发声 API;静音音轨不算)。
- 密集节流(Intensive Throttling):仅当**全部**满足时降为每分钟一次:
  1. 页面已隐藏超过 5 分钟;
  2. 链式 timer 计数 ≥ 5;
  3. 页面已静音至少 30 秒;
  4. **WebRTC 不在使用中**——原文:"WebRTC is in use. Specifically, there's an RTCPeerConnection with an 'open' RTCDataChannel or a 'live' MediaStreamTrack."
  来源:https://developer.chrome.com/blog/timer-throttling-in-chrome-88/

Blink 源码佐证(`third_party/blink/renderer/platform/scheduler/main_thread/`):

- `FrameSchedulerImpl::ComputeThrottlingType`:`page_can_be_throttled_intensively = !IsAudioPlaying() && !IsPageVisible()`;背景节流要求 `!visible && !IsAudioPlaying()`。
  https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/platform/scheduler/main_thread/frame_scheduler_impl.cc
- `PageSchedulerImpl::AudioStateChanged` 维护 audible → recently-audible(30 秒宽限,`kRecentAudioDelay = base::Seconds(30)`)→ silent。
  https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/platform/scheduler/main_thread/page_scheduler_impl.cc
  https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/platform/scheduler/main_thread/page_scheduler_impl.h
- `TimerThrottlingForBackgroundTabs` 特性 `status: "stable"`(默认开启,对所有 embedder 含 WebView 生效)。
  https://github.com/chromium/chromium/blob/main/third_party/blink/renderer/platform/runtime_enabled_features.json5

**结论**:LiveKit 会话期间本地/远端音轨均保持 `readyState === 'live'` → "WebRTC in use" 豁免成立 → **密集节流永不适用**;JS timer 最坏 1 秒粒度。LiveKit 的 JS 侧定时器(重连调度、debounce、TrackActivityMonitor 轮询)在此粒度下正常工作。

### 1c. WebRTC 音流:持续,不受节流影响

- WebRTC 媒体(采集、编码、传输、渲染)运行在渲染进程的专用线程与网络服务上,不依赖 JS timers;timer 节流不影响音流。
- LiveKit client 2.20.1 不会因 visibilitychange 暂停/停止音频发布或订阅(见问题 3;`isInBackground` 只作用于视频与音轨重获取)。
- 渲染挂起(见 1d)不影响 WebRTC 音频。
- 反向风险只有两条:① 麦克风访问受系统后台 while-in-use 限制(问题 2,由 microphone FGS 解除);② 进程被冻结/杀死(进程级,见问题 2 末尾)。

### 1d. 渲染:隐藏时挂起,不影响音频

- 页面 hidden 时停止产出帧:官方文档明确 "requestAnimationFrame will wait for the page to be visible, so it doesn't use any CPU when the page is hidden"(同上 Chrome 88 博文)。
- WebView 侧:窗口隐藏一段时间后经 `afterWindowHiddenTask` 回收硬件绘制 functor(`AwContents.java`,约 3766 行起)。DOM/JS/WebRTC 状态不受影响,回前台自动恢复。
- 对纯音频场景无影响。

### 1e. evaluateJavascript:后台可用,无可见性限制

- AOSP `WebView.java` javadoc:"Asynchronously evaluates JavaScript in the context of the currently displayed page. If non-null, resultCallback will be invoked with any result returned from that execution. This method must be called on the UI thread and the callback will be made on the UI thread."——无任何可见性/后台限制;唯一前提是 renderer 进程存活。
  来源:https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/webkit/WebView.java
- **WebView 没有后台冻结机制**:android_webview 源码中无 page-freeze 逻辑("tab freezing"是 Chrome 浏览器层策略,不适用于 WebView);renderer 在后台保持存活。`freeze` 事件在 WebView 中不会触发。
  来源:chromium `android_webview/browser/aw_contents.cc`、`AwContents.java`(无 freeze 相关代码)。
- shell 已有 `onRenderProcessGone` 兜底重建(renderer 崩溃时 `webViewKey++` 重建,`WebViewScreen.kt`)。

### 1f. 宿主不调用 onPause/pauseTimers 时的行为(当前 shell 状态)

- `WebView.onPause()`:"Does a best-effort attempt to pause any processing that can be paused safely, such as animations and geolocation. **Note that this call does not pause JavaScript.** To pause JavaScript globally, use pauseTimers."
- `WebView.pauseTimers()`:"Pauses all layout, parsing, and JavaScript timers **for all WebViews**. This is a global request, not restricted to just this WebView."
  来源:同上 AOSP `WebView.java` javadoc。
- 当前 shell(`MainActivity.kt`)onStop/onPause 只做 `CookieManager.getInstance().flush()`,不调用二者 → JS/timers/WebRTC 继续运行,仅受 1b 节流。**保持现状即可,不要新增 onPause/pauseTimers。**

---

## 问题 2:Android 9+ 后台麦克风限制与 microphone FGS 豁免

### 限制本身

- **Android 9 起(所有 targetSdk)**:后台应用不能访问麦克风/摄像头。原文:"If your app is running in the background on a device running Android 9, the system applies the following restrictions to your app: Your app cannot access the microphone or camera."
  来源:https://developer.android.com/about/versions/pie/android-9.0-changes-all("Limited access to sensors in background")
- **RECORD_AUDIO 是 while-in-use 权限**:原文:"The RECORD_AUDIO runtime permission is subject to while-in-use restrictions."、"...it only has that permission while it's in the foreground."
  来源:https://developer.android.com/develop/background-work/services/fgs/service-types 、https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start("Restrictions on starting foreground services that need while-in-use permissions")

### microphone 型 FGS = 豁免机制

- `microphone` FGS 类型的官方用途描述:"**Continue microphone capture from the background**, such as voice recorders or communication apps."
  来源:https://developer.android.com/develop/background-work/services/fgs/service-types
- 因此:targetSdk 35 的 app 运行**常驻 `microphone` 型 FGS** 时,后台麦克风访问(含 WebView 内 getUserMedia)保持可用;无 FGS 时后台新发起 getUserMedia 会被拒,已有采集流也处于受限状态。
- WebView 的 getUserMedia 走宿主进程权限(运行时 RECORD_AUDIO + `WebChromeClient.onPermissionRequest` 全量 grant,shell 已实现 `WebViewScreen.kt`);后台限制作用于进程级,与页面是否可见无关。

### 约束(与既定架构一致)

- **microphone FGS 不能在后台创建**:原文:"you cannot create a microphone foreground service while your app is in the background and you cannot launch a microphone foreground service from a BOOT_COMPLETED receiver"(Android 14 起同样禁止 camera/mediaPlayback 等经 BOOT_COMPLETED 启动)。→ 必须在 App 前台时启动(map 已定"App 启动时启动" ✓)。
- targetSdk 34+ 必须:声明 `FOREGROUND_SERVICE_MICROPHONE` 权限 + `android:foregroundServiceType="microphone"`,创建 FGS 时系统校验 RECORD_AUDIO 已授予。
  来源:同上 service-types / restrictions-bg-start 页。

### 播放侧:Android 15(targetSdk 35)音频焦点限制

- 原文:"Apps that target Android 15 (API level 35) must be the top app or **running a foreground service in order to request audio focus**. If an app attempts to request focus when it does not meet one of these requirements, the call returns AUDIOFOCUS_REQUEST_FAILED."
  来源:https://developer.android.com/about/versions/15/behavior-changes-15("Restrictions on requesting audio focus")
- 后台播放远端语音要拿到音频焦点(或维持焦点)同样依赖 FGS → `mediaPlayback` 类型覆盖此场景。

### 进程级风险:cached 冻结/回收

- 运行 FGS 的进程处于"前台服务"优先级,系统按"相当于可见"对待;cached(可被杀/被冻结)是更低优先级状态。FGS 进程不落入 cached 冻结/回收范围。
  来源:https://developer.android.com/guide/components/activities/process-lifecycle("It has a Service that is running as a foreground service... essentially as if it were visible";"A cached process is one that is not currently needed, so the system is free to kill it")

---

## 问题 3:LiveKit client 2.20.1 对页面可见性/后台的处理(源码核查)

核查版本:`v2.20.1` tag(commit 3da1eb3a,仓库已更名 client-sdk-js)。
来源:https://github.com/livekit/client-sdk-js/tree/v2.20.1/src

### 3a. `disconnectOnPageLeave`(默认 **true**!)——最关键

- `RoomOptions.disconnectOnPageLeave`:"specifies whether the sdk should automatically disconnect the room on 'pagehide' and 'beforeunload' events",默认值 **true**(`src/room/defaults.ts:43`)。
- 实现:`Room.ts:1113-1117`,`if (isWeb() && this.options.disconnectOnPageLeave)` 时注册 `pagehide`/`beforeunload` → `onPageLeave` → `await this.disconnect()`(`Room.ts:1315-1317`)。
- **`freeze` 监听无条件注册**(`Room.ts:1118-1119`,`if (isWeb()) window.addEventListener('freeze', this.onPageLeave)`),与 disconnectOnPageLeave 无关。
- 影响:后台(仅 hidden)不触发 pagehide/beforeunload/freeze(问题 1a),所以默认配置下**后台不会自动断开**;但为免疫任何边缘情况(页面进 bfcache 的 `pagehide persisted=true`、WebView 变体行为),以及避免与 web 端自己的 leave beacon 重复触发,建议显式 `disconnectOnPageLeave: false`。真实关闭(划掉任务)时页面 unload,web 端自己的 `pagehide → sendBeacon(voice/leave)` 仍会发,服务端不会留幽灵成员。
- `freeze` 在 WebView 中不触发(问题 1e),此监听当前是惰性的。

### 3b. visibilitychange:音频不暂停,只有视频与音轨重获取

- `Track.ts:73/315-348`:`appVisibilityChangedListener` —— 隐藏时延迟 `BACKGROUND_REACTION_DELAY = 5000`ms 再置 `isInBackground`(回前台立即),`document.addEventListener('visibilitychange', ...)`。
- `LocalTrack.ts:415-457`(`handleAppVisibilityChanged`,仅 `isMobile()` 分支):回前台时若音轨 `needsReAcquisition`(track 非 live / muted / 被 OS 掐断 ended 于后台期间)且非用户提供、非静音 → `restart()` 重获取;`handleEnded` 在后台期间置 `reacquireTrack = true`;track `mute` 事件 → 5 秒 debounce 后 `pauseUpstream()`。
- `RemoteVideoTrack.ts:258` / `LocalVideoTrack.ts:618`:isInBackground 只用于视频(adaptiveStream 质量、摄像头停止发送)。
- **没有任何"隐藏即暂停/停止音频发布或订阅"的逻辑**;`autoSubscribe`、音频发布与可见性无关。

### 3c. `autoManageAudio` 不存在(v1 选项);自动播放处理

- v2.20.1 中无 `autoManageAudio` 选项(grep 全源码无命中);自动播放由 `ParticipantEvent.AudioStreamAcquired → this.startAudio`(`Room.ts:1544`)处理,配合 `webAudioMix`(可传自定义 AudioContext)。web 端已用 `webAudioMix: { audioContext }` + 自己的 `VoiceAudioContextController` 管理恢复,后台不依赖页面交互。

### 3d. 重连策略

- `DefaultReconnectPolicy`(`src/room/DefaultReconnectPolicy.ts`):10 次重试,延迟序列 `[0, 300, 1200, 2700, 4800, 7000×5]`(第 2 次起加 ≤1s 抖动),10 次后 `null` → 放弃并断开。
- `RTCEngine.ts`(`attemptReconnect` ~1256-1410 行)用 `CriticalTimers.setTimeout` 调度重连;而 `CriticalTimers` 只是 `setTimeout` 的包装(注释明言"可被平台实现覆盖",默认即普通 setTimeout,`src/room/timers.ts`)→ **重连定时器受后台节流影响**(最坏 1s 粒度,可接受)。
- 初始连接:`maxRetries` 默认 1(`defaults.ts`),web 端已传 `maxRetries: 5`。

### 3e. 结论:web 端要后台保活,需要改什么

唯一必要改动:创建 Room 时传 `disconnectOnPageLeave: false`(在 `voice.ts` 的 `createRoom(options)` 调用处)。其余(LiveKit 侧)无需任何配置;visibilitychange 对音频无自动暂停,重连在后台照常(1s 节流粒度)。

---

## 问题 4:web 端 celery-web-speak 现状核查(后台相关)

| 位置 | 现有逻辑 | 后台影响 |
|---|---|---|
| `web/src/stores/voice-session.ts` | `subscribePageHide` → `sendBeacon('/api/guilds/{id}/voice/leave')`(224-228 行);`isSessionLive` = status `connected\|connecting`(用于 MicrophonePublishOrchestrator) | pagehide 后台不触发 → 无影响;真实关闭时仍正常发 beacon |
| `web/src/stores/app-socket.ts` | `installPageLifecycle`(137-142 行):pagehide → `closeSocketForPageExit` 关 WebSocket;pageshow → 重连。`app.ts:60` 初始化时安装 | 同上,后台不触发;socket 在后台保持连接(WebSocket 消息分发不受 timer 节流影响) |
| `web/src/stores/voice-application-audio.ts` | pagehide → `bridge.stop(sessionId)`(94、378-382 行)——桌面端背景音(applicationAudioBridge,仅 Electron 有 `window.desktopApplicationAudio`) | Android WebView 无该 bridge → 无影响 |
| `web/src/stores/voice.ts` | `SpeechDetectionLifecycle` 把 `visibilitychange` 仅作为"失败引擎的重试事件"(280-288 行;`SpeechDetectionLifecycle.ts` `onRetryEvent`)——引擎不因隐藏停止 | 无影响 |
| `web/src/audio/VoiceAudioContextController.ts` | 无可见性逻辑,仅自动播放状态恢复(pointerdown/keydown/statechange) | 无影响;AudioContext 在隐藏页持续运行 |
| `web/src/audio/TrackActivityMonitor.ts` | 100ms `setInterval` 轮询 Web Audio analyser 算说话/背景音活动 | 后台节流到 ~1s,说话指示灯可能滞后 ~1s;无功能影响 |
| `web/src/audio/MicrophonePublishOrchestrator.ts` | `isSessionLive` 门控发布;无可见性逻辑 | 无影响 |

**结论**:web 端现有代码对后台保活**没有主动破坏行为**;不需要为后台改动现有 pagehide/可见性逻辑(它们本来就不在后台触发)。唯一改动是问题 3e 的 LiveKit 配置。

---

## 直接影响结论:shell 端与 web 端各需要改什么

### 判断

常驻 `microphone` + `mediaPlayback` 双类型 FGS + 不暂停 WebView + LiveKit 会话不因隐藏断开 → **后台双向可听可说成立**。机制链:进程被 FGS 保住(不落 cached)→ 页面隐藏仅触发 timer 1s 节流(WebRTC live 豁免密集节流)→ WebRTC 音流照常收发 → 麦克风访问被 microphone FGS 解除 while-in-use 限制 → 音频焦点被 mediaPlayback FGS 覆盖。

### shell 端(android-shell 仓库)

1. **落地 FGS**(细节见 ticket 01 结论):Manifest 声明 `FOREGROUND_SERVICE_MICROPHONE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 权限,Service 声明 `android:foregroundServiceType="microphone|mediaPlayback"`;App 前台时 `startForegroundService` 并 `startForeground`(两种类型);`onTaskRemoved` 停服(划掉 = 全关)。**不能在后台创建 microphone FGS**,保持"App 启动时启动"。
2. **不调用 `webView.onPause()` / `pauseTimers()`**(当前 onStop 仅 flush cookie,保持现状);不要 destroy/迁移 WebView。
3. 待真机验证:`visibilitychange` 在小米/模拟器后台是否如期触发、麦克风流后台是否持续、音频焦点与语音通道竞争(与来电/其他语音 App)。

### web 端(celery-web-speak 仓库)

1. `voice.ts` 的 `createRoom` 调用处(现传 `adaptiveStream/dynacast/webAudioMix/audioCaptureDefaults/publishDefaults/audioOutput`)追加 `disconnectOnPageLeave: false`——**唯一必要改动**。
2. 其余不改:pagehide leave beacon、socket 关闭逻辑保留(真实关闭时仍生效);无需为后台加任何暂停/恢复逻辑。

### 待后续 ticket(03 原型)验证的风险项

- 息屏时 Wi-Fi/移动网络是否保活(partial wakelock 问题,map「Not yet specified」未决项);
- OEM(小米)后台清理策略对 FGS 的实际容忍度(ticket 04 README 引导范围);
- 静默期(无人说话)超过 30 秒后节流表现——按文档 WebRTC live 豁免,密集节流不适用,仍建议原型实测确认。
