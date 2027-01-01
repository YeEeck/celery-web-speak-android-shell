# 03: Web 端语音状态同步上报（celery-web-speak）

**What to build:** 在相邻的 Web 仓库 `celery-web-speak` 中对接阶段一扩展的 `celeryShell` 协议：统一观察频道语音会话与 1:1 语音通话的活跃状态，任一处于活跃期即向 Android 壳上报 `setVoiceSessionState(true, label)`，仅当两类会话全部退出后才上报 `setVoiceSessionState(false, '')`，从而在真实使用场景中端到端驱动壳端的 `WakeLock`、`WifiLock` 与 `MediaStyle` 通知，同时对普通浏览器与旧版 Android 壳保持完全向后兼容。

**Blocked by:** 02 (壳端两级保活：会话级 WakeLock / WifiLock 与 MediaStyle 通知)

**Status:** resolved

- [x] 更新 Web 端全局 `window.celeryShell` 类型声明，补充可选方法 `setVoiceSessionState?: (active: boolean, label: string) => void` 与 `openKeepAliveSettings?: () => void`
- [x] 频道语音进入 `connecting`、`connected` 或 `reconnecting` 状态时，向壳端上报 `active = true` 并附带当前语音频道名称（获取不到时传空字符串）
- [x] 1:1 语音通话进入 `outgoing`、`ringing` 或 `active` 状态时，向壳端上报 `active = true` 并附带通话对象显示名称（获取不到时传空字符串）
- [x] 当频道语音与 1:1 语音通话同时存在时，退出其中一方仍维持 `active = true` 并更新为剩余活跃会话的标签；只有两者均退出为非活跃态时才上报 `active = false`
- [x] 汇总后的 `(active, label)` 未发生实质变化时不重复触发冗余调用；仅通过可选链安全调用，普通浏览器及旧版 Android 壳（未提供该方法）下零报错、无副作用
- [x] 在 `celery-web-speak` 现有 Vitest 测试套件中新增语音桥接状态同步单元测试，通过模拟 `window.celeryShell` 覆盖单会话进出、双会话并存与先后退出、状态去重及非壳/旧版壳静默降级，且测试全部通过

## Comments

**实现**（Web 仓库 `celery-web-speak`，分支 `feat/keepalive-phase1`，提交 `79bb54e` / `2be33c1`）：

- 类型声明（`79bb54e`）：`web/src/env.d.ts` 的 `window.celeryShell` 保留 `platform` / `version`，新增可选 `setVoiceSessionState(active, label)` 与 `openKeepAliveSettings()`，并注明仅新版壳提供、调用方必须可选链访问；本票据只补声明，`openKeepAliveSettings()` 尚无 Web 调用点。
- 上报模块（`79bb54e`）：新增模块 `web/src/stores/voice-shell-reporter.ts`（原名 `voice-shell-session.ts`，代码审查后更名）。频道 `connecting` / `connected` / `reconnecting` 或 1:1 通话 `outgoing` / `ringing` / `active` 任一活跃即 `active = true`；仅两类均非活跃时上报 `(false, '')`。标签优先级：1:1 通话对象 `displayName` > 频道名 `connectedChannelName` > 空字符串（通话是更聚焦的会话，而壳端只展示一个标签；空标签由壳端回退「语音通话中」）。以 `(false, '')` 为初始基线，聚合结果与上次相同即跳过，空闲启动不产生调用；进入语音后任一活跃态或标签变化才调用桥接。
- Store 接线（`79bb54e`，代码审查后重构）：`web/src/stores/voice.ts` 只把 `session.status`、`session.connectedChannelName`、`call.status`、`call.peer` 四个 ref 交给 `useVoiceShellReporter(ctx)`；`watch`、聚合与去重都在 reporter 模块内（ADR-0037：副作用与 watch 归有测试的模块）。实际调用为 `window.celeryShell?.setVoiceSessionState?.(active, label)`，普通浏览器（无 `celeryShell`）与旧版壳（无该方法）零报错、无副作用。未改动 `pagehide` / 离开信标逻辑。
- 测试（`2be33c1`，代码审查后扩展）：新增 `web/tests/voice-shell-reporter.test.ts`（原名 `voice-shell-session.test.ts`），沿用仓库既有 `node:test` + `assert`（非 spec 旧称的 Vitest），用假的 `window.celeryShell` 记录调用，覆盖：频道单会话进出（三个活跃态）、1:1 单会话进出（三个活跃态）、双会话并存与两种退出顺序/同时退出、标签优先级与空标签回退、无实质变化去重（含被通话标签遮蔽的频道名变化）、无壳与旧壳缺方法静默降级；共 10 个聚合用例，代码审查后另加 3 个真实 Vue ref 的接线/降级用例（共 13 个）。

**验证**（最终代码，Web 工作区干净）：

- `cd web && npm run test:unit` → 退出码 0，`tests 423`、`pass 423`、`fail 0`（其中新增 10 个用例）
- `cd web && npm run typecheck` → 退出码 0（`vue-tsc -b --pretty false` 无输出）
- `cd web && npm run build` → 退出码 0（`vue-tsc -b && vite build`；仅既有 chunk > 500 kB 提示）
- 未做真机验证：桥接上报后的 `WakeLock` / `WifiLock` / `MediaSession` 系统行为由 Ticket 05 拔线真机验收覆盖。

**代码审查修复**（Web 提交 `7b9d00c`）：

- B1 命名：`voice-shell-session.ts` 更名为 `voice-shell-reporter.ts`，导出名改为 `createVoiceShellReporter` / `useVoiceShellReporter` / `VoiceShellReporter` / `VoiceShellReporterInput` / `VoiceShellReport`；测试文件同步更名，导入与本票据引用一并更新。
- B2 术语：票据 03 新增的注释与测试统一使用 CONTEXT.md 的「语音通话」，不再使用「1:1 通话」。
- B3 watch 迁移：`watch` 从 `voice.ts` 移入 reporter 模块的 `useVoiceShellReporter(ctx)`（接收 `channelStatus` / `channelName` / `callStatus` / `callPeer` 四个 ref），`voice.ts` 只构造调用；保持空闲基线、相同 `(active, label)` 去重与 `window.celeryShell` 可选链降级。新增 3 个真实 Vue ref 的 `node:test` 接线用例。
- 验证（代码审查后最终代码）：`npm run test:unit` 426/426、`npm run typecheck` 退出码 0、`npm run build` 退出码 0。
