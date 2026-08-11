# Research 01 · Android 14/15 FGS 类型与权限细则(targetSdk 35)

调查日期:2026-08-11。全部结论基于 developer.android.com 官方文档(下文逐条附链接),冲突处已标注。本文服务于"常驻后台保活"方案(mediaPlayback + microphone 双类型 FGS,App 启动时由前台 Activity 启动,划掉任务全关)。

## 结论摘要(TL;DR)

- 方案可行:targetSdk 35 下,`mediaPlayback` + `microphone` 双类型 FGS **无任何运行时长限制**(Android 15 的 6 小时超时仅针对 dataSync/mediaProcessing/shortService),可常驻后台。
- 冷启动时由可见的前台 Activity 启动 FGS 完全合规:既满足 Android 12+ 后台启动限制的豁免(用户可见状态),也满足 Android 14+ microphone 类型的 while-in-use 检查(启动时必须持有 RECORD_AUDIO,而 while-in-use 权限只有前台才持有)。
- 必须声明:`FOREGROUND_SERVICE_MEDIA_PLAYBACK` 与 `FOREGROUND_SERVICE_MICROPHONE`(均 API 34 新增、normal 级安装时权限,声明即可,无需运行时请求)+ `RECORD_AUDIO`(危险运行时权限)+ 建议 `POST_NOTIFICATIONS`(拒绝不影响 FGS 运行,只影响通知可见性)。
- 划掉任务全关的正确写法:`onTaskRemoved` 中 `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`;`stopForeground(boolean)` 已在 API 33 弃用。
- 不要做开机自启:Android 15 禁止 BOOT_COMPLETED receiver 启动 mediaPlayback / microphone FGS(会抛 ForegroundServiceStartNotAllowedException),与既定 Out of scope 一致。

---

## 问题 1:manifest 声明与权限

### 1.1 foregroundServiceType 双类型写法

`<service>` 元素的 `android:foregroundServiceType` 属性接受以 `|` 分隔的多个值,语法表为 `android:foregroundServiceType=["camera" | "connectedDevice" | "dataSync" | "health" | "location" | "mediaPlayback" | "mediaProjection" | "microphone" | "phoneCall" | "remoteMessaging" | "shortService" | "specialUse" | "systemExempted"]`;文档明确"You can assign multiple foreground service types to a particular service"(一个 service 可分配多个类型)。

来源:[`<service>` manifest 元素参考(android:foregroundServiceType)](https://developer.android.com/guide/topics/manifest/service-element)

写法示例:

```xml
<service
    android:name=".KeepAliveService"
    android:exported="false"
    android:foregroundServiceType="mediaPlayback|microphone" />
```

代码侧:`startForeground(id, notification, type)`(API 29 起的重载)传入的类型参数必须是 manifest 声明的子集,否则抛 `IllegalArgumentException`;也可传 `ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST` 表示使用 manifest 全部类型。因此应传 `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | FOREGROUND_SERVICE_TYPE_MICROPHONE`。

来源:[Service.startForeground(int, Notification, int) 参考](https://developer.android.com/reference/android/app/Service#startForeground(int,android.app.Notification,int))

### 1.2 两个 FOREGROUND_SERVICE_* 权限:都需要,均 API 34 新增、normal 级

- `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` — **Added in API level 34**,Protection level:**normal|instant**("Allows a regular application to use Service.startForeground with the type 'mediaPlayback'")。
  - 来源:[Manifest.permission#FOREGROUND_SERVICE_MEDIA_PLAYBACK](https://developer.android.com/reference/android/Manifest.permission#FOREGROUND_SERVICE_MEDIA_PLAYBACK)
- `android.permission.FOREGROUND_SERVICE_MICROPHONE` — **Added in API level 34**,Protection level:**normal|instant**("Allows a regular application to use Service.startForeground with the type 'microphone'")。
  - 来源:[Manifest.permission#FOREGROUND_SERVICE_MICROPHONE](https://developer.android.com/reference/android/Manifest.permission#FOREGROUND_SERVICE_MICROPHONE)

两者都是 **normal(安装时授予)权限**,在 manifest 里声明即可,不需要运行时请求。但 targetSdk 34/35 时,启动对应类型的 FGS **必须**已持有该权限,否则抛 `SecurityException`(见 Service.startForeground 参考的 Throws 段:"SecurityException — If the app targeting API is UPSIDE_DOWN_CAKE or later and doesn't have the permission to start the foreground service with the specified type")。

来源:[Service.startForeground 参考(Throws 段)](https://developer.android.com/reference/android/app/Service#startForeground(int,android.app.Notification,int))

### 1.3 各自的运行时前置条件

- mediaPlayback:**无**("Runtime prerequisites: None")。
- microphone:**必须已授予 `RECORD_AUDIO` 运行时权限**(RECORD_AUDIO 是 dangerous 权限,API 1 起存在)。
  - 来源:[Foreground service types(Media / Microphone 小节)](https://developer.android.com/develop/background-work/services/fgs/service-types)
  - RECORD_AUDIO 权限级别来源:[Manifest.permission#RECORD_AUDIO](https://developer.android.com/reference/android/Manifest.permission#RECORD_AUDIO)

### 1.4 Android 14 强制要求

targetSdk 34+ 的 app,每个 FGS 必须指定至少一个 foregroundServiceType("If your app targets Android 14 (API level 34) or higher, it must specify at least one foreground service type for each foreground service")。未声明类型启动会抛 `MissingForegroundServiceTypeException`;声明为 NONE 抛 `InvalidForegroundServiceTypeException`。

来源:[Android 14 behavior changes — Foreground service types are required](https://developer.android.com/about/versions/14/behavior-changes-14);[Service.startForeground 参考(Throws 段)](https://developer.android.com/reference/android/app/Service#startForeground(int,android.app.Notification,int))

---

## 问题 2:Android 14 microphone FGS 的 while-in-use 语义

### 2.1 启动时机:必须 App 在前台(有可见 Activity)且 RECORD_AUDIO 已授予

- Android 14+(targetSdk 34+)在**创建** microphone FGS 时,系统会检查 app 当前是否持有 `RECORD_AUDIO` 权限,未持有则抛 `SecurityException`("when you create a foreground service of type microphone, the operating system verifies that your app currently has the RECORD_AUDIO permission. If you don't have that permission, the system throws a SecurityException")。
- 由于 RECORD_AUDIO 是 while-in-use 权限,app 在后台时系统视为未持有该权限("If your app has a while-in-use permission, it only has that permission while it's in the foreground")——所以**后台状态启动 microphone FGS 必然抛 SecurityException**,除非属于豁免情形。
- 官方结论:"if your foreground service needs a while-in-use permission, you must call Context.startForegroundService() or Context.bindService() **while your app has a visible activity**, unless the service falls into one of the defined exemptions"(豁免:系统组件、widget、通知交互、可见 app 发来的 PendingIntent、设备所有者等,与本方案无关)。
- 注意 `checkSelfPermission()` 不顶用:while-in-use 权限在后台检查时仍返回 GRANTED,但系统创建服务时的实际检查会抛异常。

来源:[Restrictions on starting a foreground service from the background — Restrictions on starting foreground services that need while-in-use permissions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start#wiu-restrictions)

本方案冷启动 → MainActivity 可见 → 启动 FGS,完全满足该时机要求。

### 2.2 运行中是否强制 mic 实际在采集

**官方文档没有任何"运行中必须持续采集"的强制检测,也没有 microphone FGS 的运行时长限制。**依据:

- 类型定义只是使用场景声明:"Continue microphone capture from the background, such as voice recorders or communication apps"(来源:[Foreground service types — Microphone](https://developer.android.com/develop/background-work/services/fgs/service-types));mediaPlayback 同理,定义是"Continue audio or video playback from the background",运行时前置条件为 None。
- 超时限制官方明确只覆盖 dataSync 与 mediaProcessing("Currently, this restriction only applies to dataSync and mediaProcessing foreground service type foreground services"),shortService 另有更严限制——microphone/mediaPlayback 不在其中(来源:[Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout))。
- while-in-use 的权限检查发生在**创建服务时**(权限持有检查),不是对 mic 使用状态的持续监控。FGS 一旦以前台状态启动,App 转入后台后 mic 采集可继续(这正是该类型的存在意义)。
- 注意:Android 14 起 mic 实际采集时状态栏有隐私指示器(绿色圆点),这是使用指示器,不是 FGS 类型合规检查。
- **超出 Android 文档范围的警示**:Google Play 政策(非 Android 平台文档)要求 FGS 必须实际执行所声明的用途。声明 microphone FGS 却常驻空闲从不采集,存在 Play 政策合规风险。来源:[Play Console Help — Foreground service policy](https://support.google.com/googleplay/android-developer/answer/13392821)(标注:此为 Play 政策,非 Android OS 规则)。

---

## 问题 3:Android 15(targetSdk 35)对 FGS 的变更

### 3.1 类型超时限制:仅 dataSync / mediaProcessing(6 小时/24 小时),不波及 mediaPlayback / microphone

- dataSync 与 mediaProcessing(Android 15 新增类型)均为 **6 小时/24 小时滚动窗口**,两类型分别计时;到点后系统回调 `Service.onTimeout(int, int)`(API 35 新增),服务只剩几秒调用 `stopSelf()`,否则抛 `RemoteServiceException`("A foreground service of type dataSync did not stop within its timeout");App 回到前台计时重置;配额耗尽后再启动抛 `ForegroundServiceStartNotAllowedException`。
- **mediaPlayback 与 microphone 无任何超时限制**(官方:超时"only applies to dataSync and mediaProcessing")。

来源:[Android 15 behavior changes — Changes to foreground services](https://developer.android.com/about/versions/15/behavior-changes-15);[Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout)

### 3.2 BOOT_COMPLETED 限制:波及 mediaPlayback 和 microphone——但本方案不做开机自启,不受影响

Android 15(targetSdk 35)起,**BOOT_COMPLETED receiver 禁止启动以下类型 FGS**:dataSync、camera、mediaPlayback、phoneCall、mediaProjection、microphone(microphone 自 Android 14 起就已禁止)。违反抛 `ForegroundServiceStartNotAllowedException`。可 `adb shell am compat enable FGS_BOOT_COMPLETED_RESTRICTIONS` 测试。

来源:[Android 15 behavior changes — Restrictions on BOOT_COMPLETED broadcast receivers launching foreground services](https://developer.android.com/about/versions/15/behavior-changes-15)

结论:**波及**。mediaPlayback 和 microphone 均被 Android 15 的 BOOT_COMPLETED 限制覆盖(microphone 更早在 Android 14 就受限)。map 已定"不做开机自启 / BOOT_COMPLETED 复活",与该规则不冲突。

### 3.3 其他相关变更

- SYSTEM_ALERT_WINDOW 豁免收紧:targetSdk 35+ 必须同时持有 SYSTEM_ALERT_WINDOW 且有可见 overlay 窗口才能豁免后台启动限制(来源同上,Android 15 behavior changes)。
- mediaProcessing 新类型(6h/24h,见 3.1)。

---

## 问题 4:POST_NOTIFICATIONS 被拒后的行为

- **FGS 启动不受影响**:官方明确"Apps don't need to request the POST_NOTIFICATIONS permission in order to launch a foreground service. However, apps must include a notification when they start a foreground service"(不需要该权限也能启动 FGS,但启动 FGS 时仍必须提供通知)。
- **通知可见性**:拒绝后,"they still see notices related to foreground services in the Task Manager but don't see them in the notification drawer"——FGS 通知**仍出现在任务管理器(Active apps 列表),但不再出现在通知抽屉**。
- **豁免**:media session 相关通知不受此限制影响("Notifications related to media sessions are exempt from this behavior change")。若常驻通知采用 MediaStyle/MediaSession 形式,抽屉里仍可见;普通通知形式则抽屉不可见。
- FGS 本身照常运行,无任何"被拒绝则停止 FGS"的规则。

来源:[Notification runtime permission(Exemptions 小节)](https://developer.android.com/develop/ui/views/notifications/notification-permission)

对方案的影响:应照常请求 POST_NOTIFICATIONS 并在 onRequestPermissionsResult 被拒时继续启动 FGS;用户可通过任务管理器看到服务在跑。

---

## 问题 5:onTaskRemoved 与正确全关写法

### 5.1 划掉任务时的行为

- 用户从最近任务划掉(app 的 task)时,若服务正在运行,系统回调 `onTaskRemoved(Intent rootIntent)`(API 14+):"This is called if the service is currently running and the user has removed a task that comes from the service's application. If you have set ServiceInfo.FLAG_STOP_WITH_TASK then you will not receive this callback; instead, the service will simply be stopped."
  - 来源:[Service.onTaskRemoved 参考](https://developer.android.com/reference/android/app/Service#onTaskRemoved(android.content.Intent))
- `android:stopWithTask` 属性(默认 false):设为 true 时系统自动停服、不回调(来源:[`<service>` 元素参考 — android:stopWithTask](https://developer.android.com/guide/topics/manifest/service-element))。本方案要自行处理断开会话,应保持默认 false、用 onTaskRemoved 收尾。
- **划掉 ≠ force-stop**:系统不保证立即杀进程;onTaskRemoved 是官方给的应用收尾钩子。若 app 被系统判定 force-stop(如 Task Manager 的 Stop 按钮),**不会收到任何回调**(含 onTaskRemoved),整个进程被移除内存、FGS 通知被移除;重启后可查 `ApplicationExitInfo` 的 `REASON_USER_REQUESTED` 确认。来源:[Handle user-initiated stopping of apps running foreground services](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping)
- 备注(非官方文档范围):部分 OEM(如小米 MIUI)可能把划掉任务当作 force-stop,回调不保证到达——需在小米真机上实测(仓库已有该验证项)。

### 5.2 正确全关写法

- 停止 FGS 的官方途径:服务内 `stopSelf()`,或外部 `stopService()`;"If you stop the service while it runs in the foreground, its notification is removed"(以前台状态停止服务时,通知会被移除)。
- 只降级不退前台:调用 `stopForeground(int)`("Remove this service from foreground state, allowing it to be killed if more memory is needed"),flag 用 `STOP_FOREGROUND_REMOVE`(同时移除通知)或 `STOP_FOREGROUND_DETACH`(保留通知);`stopForeground(boolean)` 已在 **API 33 弃用**,须改用 int 版本。
- 全关标准写法(onTaskRemoved 内):

```kotlin
override fun onTaskRemoved(rootIntent: Intent?) {
    stopForeground(STOP_FOREGROUND_REMOVE) // 或 Service.STOP_FOREGROUND_REMOVE
    stopSelf()
}
```

说明:官方文档对两者顺序无强制规定;`stopSelf()` 单独调用即会停止服务并移除通知,`stopForeground(STOP_FOREGROUND_REMOVE)` 先行是防御性标准写法(立即解除前台状态并清理通知)。

来源:[Stop a foreground service](https://developer.android.com/develop/background-work/services/fgs/stop-fgs);[Service.stopForeground(int) 与 STOP_FOREGROUND_* 常量参考](https://developer.android.com/reference/android/app/Service#stopForeground(int));[Service.stopSelf 参考](https://developer.android.com/reference/android/app/Service#stopSelf())

---

## 问题 6:Android 12+ 后台启动 FGS 限制,前台 Activity 启动是否完全规避

- 规则:targetSdk 31+ 的 app 在后台启动 FGS 会抛 `ForegroundServiceStartNotAllowedException`,除非命中豁免列表。
- 豁免列表第一条:"Your app transitions from a **user-visible state, such as an activity**"——由可见 Activity(前台状态)启动 FGS 完全合规,不存在"仍受限"的例外。
- 额外约束(Android 14+):需要 while-in-use 权限的类型(microphone)还要求**创建时 App 持有该权限**,而 while-in-use 权限只有前台才持有——所以这类 FGS 同样必须在前台(可见 Activity)启动(见问题 2)。
- 本方案:FGS 由冷启动时可见的 MainActivity 启动 → 完全满足以上两条;FGS 启动后 App 切后台,FGS 照常运行(这正是 FGS 的用途)。
- 注意:豁免仅解决"启动"环节;运行中用户仍可经 Task Manager Stop / 设置里停止应用 / force-stop 终止 FGS,这些不受启动豁免保护。

来源:[Restrictions on starting a foreground service from the background(Exemptions 小节)](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)

---

## 来源链接清单

| # | 页面 | 用于 |
|---|------|------|
| 1 | [Foreground services overview](https://developer.android.com/develop/background-work/services/fgs) | FGS 总览、通知要求 |
| 2 | [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) | 各类型权限/前置条件/BOOT_COMPLETED 注记(Q1/Q2/Q3) |
| 3 | [Restrictions on starting a foreground service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)(含 [#wiu-restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start#wiu-restrictions)) | Android 12+ 后台启动限制、豁免、while-in-use 检查(Q2/Q6) |
| 4 | [Foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout) | 超时仅限 dataSync/mediaProcessing(Q3) |
| 5 | [Stop a foreground service](https://developer.android.com/develop/background-work/services/fgs/stop-fgs) | stopSelf/stopForeground 语义(Q5) |
| 6 | [Handle user-initiated stopping of apps running foreground services](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping) | Task Manager Stop、无回调、REASON_USER_REQUESTED(Q5) |
| 7 | [Android 14 behavior changes](https://developer.android.com/about/versions/14/behavior-changes-14)(Foreground service types are required) | targetSdk 34 类型强制(Q1) |
| 8 | [Android 15 behavior changes](https://developer.android.com/about/versions/15/behavior-changes-15)(Changes to foreground services) | dataSync 超时、mediaProcessing、BOOT_COMPLETED 限制(Q3) |
| 9 | [`<service>` manifest 元素](https://developer.android.com/guide/topics/manifest/service-element) | foregroundServiceType 语法、stopWithTask(Q1/Q5) |
| 10 | [Manifest.permission#FOREGROUND_SERVICE_MEDIA_PLAYBACK](https://developer.android.com/reference/android/Manifest.permission#FOREGROUND_SERVICE_MEDIA_PLAYBACK) | API 34、normal\|instant(Q1) |
| 11 | [Manifest.permission#FOREGROUND_SERVICE_MICROPHONE](https://developer.android.com/reference/android/Manifest.permission#FOREGROUND_SERVICE_MICROPHONE) | API 34、normal\|instant(Q1) |
| 12 | [Service 参考(onTaskRemoved / startForeground / stopForeground / STOP_FOREGROUND_*)](https://developer.android.com/reference/android/app/Service) | 异常、flag、回调(Q1/Q5) |
| 13 | [Notification runtime permission](https://developer.android.com/develop/ui/views/notifications/notification-permission) | POST_NOTIFICATIONS 行为(Q4) |
| 14 | [Play Console Help — Foreground service policy](https://support.google.com/googleplay/android-developer/answer/13392821)(非 Android 平台文档,仅作警示) | mic 类型需真实使用场景(Q2 警示) |

备注:以上页面均以 developer.android.com 英文页核对(2026-08-11 抓取);中文页(hl=zh-cn)为同一内容翻译,未发现与英文页矛盾之处。页面均标注 "Last updated 2026-08-07 UTC"(FGS 相关页)。

## 对"常驻保活方案"的直接影响结论

1. **方案合规成立**:mediaPlayback|microphone 双类型 FGS 在 targetSdk 35 下无时长限制、可跨 Home/切走/息屏常驻;启动时机(前台 Activity 冷启动)满足全部规则。
2. **实现 checklist**(全部来自上述官方来源):
   - manifest:`<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"/>`、`<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MICROPHONE"/>`、`<uses-permission android:name="android.permission.RECORD_AUDIO"/>`、`<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>`;
   - `<service android:foregroundServiceType="mediaPlayback|microphone" ...>`;
   - 运行时:先请求 RECORD_AUDIO 与 POST_NOTIFICATIONS;授权(或拒绝)后在 MainActivity 可见时 `startForegroundService()`;Service 内 `startForeground(id, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | FOREGROUND_SERVICE_TYPE_MICROPHONE)`。
3. **全关路径**:`onTaskRemoved` → `stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`;不要设置 `android:stopWithTask="true"`(会失去回调,无法主动断开会话)。
4. **风险点**:
   - 用户拒绝 POST_NOTIFICATIONS:FGS 照常运行,通知不进抽屉但任务管理器可见(可用 MediaStyle/MediaSession 通知规避抽屉不可见问题)。
   - OEM(小米)划掉任务可能直接 force-stop、onTaskRemoved 不达——需真机验证。
   - Play 政策(非 OS 规则):microphone FGS 需有真实采集场景;若"常驻但从不采集"被审核视为滥用类型,有下架风险——需在方案评审中明确该取舍。
   - 开机自启明确不可行(BOOT_COMPLETED 禁 mediaPlayback/microphone),与 map 的 Out of scope 一致。
