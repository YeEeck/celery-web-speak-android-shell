# 02 · WebView 后台行为与 LiveKit client 2.20.1

## Question

WebView 在后台(Activity 不可见)时的行为,以及 LiveKit client 2.20.1 的表现,决定"进程保活后会话是否真的持续":

1. Chromium WebView 在宿主 Activity onStop/不可见时:JS timer 节流策略、WebRTC 音流是否持续、渲染是否挂起、evaluateJavascript 是否受限
2. Android 9+ 后台麦克风限制:targetSdk 35 下后台 WebView 的 getUserMedia 是否被拒;运行 microphone 类型 FGS 是否解除该限制
3. LiveKit client 2.20.1:对页面可见性/后台的处理(自动暂停发布?autoManageAudio?重连策略);有无需要 web 端调整的配置
4. web 端 celery-web-speak 现有代码对可见性/后台的处理(voice-session.ts 的 isSessionLive、app-socket.ts 的 pageLifecycle 相关逻辑)——要达成后台双向保活,shell 端和 web 端各自需要改什么

Type: research
Blocked by: —
Status: resolved

## Answer

结论摘要(完整调查含逐条来源,见 [research/02-webview-livekit.md](../research/02-webview-livekit.md)):

- **后台双向保活成立**:常驻 `microphone` + `mediaPlayback` FGS 保住进程后,Activity onStop 仅把 WebView 页面置为 hidden(visibilitychange 触发;`pagehide` 不触发),JS timer 节流到 ~1s 粒度;LiveKit 会话"WebRTC in use(live MediaStreamTrack)"使密集节流(1/min)永不生效,WebRTC 音频收发与 evaluateJavascript 均不受影响,渲染挂起与音频无关。
- **麦克风**:RECORD_AUDIO 是 while-in-use 权限,无 FGS 时后台 getUserMedia 被拒;`microphone` 型 FGS 官方用途即"Continue microphone capture from the background",且必须在可见时启动(targetSdk 35 合规,与既定"启动时启动"一致);`mediaPlayback` FGS 同时覆盖 Android 15 的音频焦点请求限制。
- **LiveKit 2.20.1**:默认 `disconnectOnPageLeave: true`(pagehide/beforeunload 自动 disconnect)+ 无条件监听 `freeze`;visibilitychange 只影响视频与本地音轨重获取,不暂停音频发布/订阅;无 autoManageAudio(v1 选项);重连 10 次上限(0~7s 退避),定时器受节流(1s)影响可接受。
- **web 端唯一必要改动**:`createRoom` 传 `disconnectOnPageLeave: false`(`voice.ts`);现有 pagehide(leave beacon、关 socket)后台不触发,无需改动。
- **shell 端**:按 ticket 01 落地双类型 FGS;不得调用 `webView.onPause()`/`pauseTimers()`(现状已满足);真机验证 visibilitychange、麦克风流与音频焦点。
