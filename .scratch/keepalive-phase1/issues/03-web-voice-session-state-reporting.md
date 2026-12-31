# 03: Web 端语音状态同步上报（celery-web-speak）

**What to build:** 在相邻的 Web 仓库 `celery-web-speak` 中对接阶段一扩展的 `celeryShell` 协议：统一观察频道语音会话与 1:1 语音通话的活跃状态，任一处于活跃期即向 Android 壳上报 `setVoiceSessionState(true, label)`，仅当两类会话全部退出后才上报 `setVoiceSessionState(false, '')`，从而在真实使用场景中端到端驱动壳端的 `WakeLock`、`WifiLock` 与 `MediaStyle` 通知，同时对普通浏览器与旧版 Android 壳保持完全向后兼容。

**Blocked by:** 02 (壳端两级保活：会话级 WakeLock / WifiLock 与 MediaStyle 通知)

**Status:** ready-for-agent

- [ ] 更新 Web 端全局 `window.celeryShell` 类型声明，补充可选方法 `setVoiceSessionState?: (active: boolean, label: string) => void` 与 `openKeepAliveSettings?: () => void`
- [ ] 频道语音进入 `connecting`、`connected` 或 `reconnecting` 状态时，向壳端上报 `active = true` 并附带当前语音频道名称（获取不到时传空字符串）
- [ ] 1:1 语音通话进入 `outgoing`、`ringing` 或 `active` 状态时，向壳端上报 `active = true` 并附带通话对象显示名称（获取不到时传空字符串）
- [ ] 当频道语音与 1:1 语音通话同时存在时，退出其中一方仍维持 `active = true` 并更新为剩余活跃会话的标签；只有两者均退出为非活跃态时才上报 `active = false`
- [ ] 汇总后的 `(active, label)` 未发生实质变化时不重复触发冗余调用；仅通过可选链安全调用，普通浏览器及旧版 Android 壳（未提供该方法）下零报错、无副作用
- [ ] 在 `celery-web-speak` 现有 Vitest 测试套件中新增语音桥接状态同步单元测试，通过模拟 `window.celeryShell` 覆盖单会话进出、双会话并存与先后退出、状态去重及非壳/旧版壳静默降级，且测试全部通过
