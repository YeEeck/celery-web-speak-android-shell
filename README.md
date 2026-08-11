# Celery Web Speak Android Shell

Celery Web Speak 的 Android 客户端:全屏 WebView 壳应用,内置语音会话后台保活,让 LiveKit 语音在切后台、息屏时持续(能听也能说)。

## 后台保活说明

### 保活语义

- **任务存在期间常驻**:App 在最近任务里时,切后台 / 息屏 / 锁屏,语音会话保持不断,双向可听可说
- **划掉任务 = 全关**:从最近任务划掉 App,保活服务与会话立即停止(不留后台空转)
- **进程被杀后不自动复活**:系统或厂商杀进程后,下次打开 App 重新生效

### 在国产 ROM 上需要手动放行

后台保活在原生 Android 上开箱即用;国产 ROM 的后台清理较激进,建议按以下路径放行,否则长时间后台(小时级)可能被杀。

**通用:电池优化豁免**

- 设置 → 电池 → 电池优化 → 找到 Celery Web Speak → 选择"不优化"

**小米 / 澎湃 OS(HyperOS)✅ 已真机验证**

- 设置 → 应用设置 → 应用管理 → Celery Web Speak Android → **省电策略** = 无限制
- 同上页 → **自启动** = 允许

**华为 / EMUI / HarmonyOS(资料整理,未真机验证)**

- 设置 → 应用 → 应用管理 → Celery Web Speak → 电池 → 耗电保护/启动管理:关闭"自动管理",手动允许自启动、关联启动、后台活动

**OPPO / ColorOS(资料整理,未真机验证)**

- 设置 → 应用 → 应用管理 → Celery Web Speak → 耗电管理:允许后台运行;允许自启动

**vivo / OriginOS(资料整理,未真机验证)**

- 设置 → 应用与权限 → 应用管理 → Celery Web Speak → 后台耗电管理:允许后台高耗电;自启动:允许

> 提示:各厂商系统版本差异较大,路径可能略有出入。小米路径以 HyperOS(Android 13)真机核对为准,其余厂商仅供参考。

## 权限说明

| 权限 | 用途 |
|---|---|
| 麦克风 | 语音对讲采集(必需) |
| 通知(Android 13+) | 常驻保活通知,拒绝不影响保活功能 |

## 构建

```bash
./gradlew assembleDebug        # 调试包
./gradlew assembleRelease      # 发布包(需要签名环境变量,见 CI)
```

发布:推送 `v1.2.3` 形式的 tag,GitHub Actions 自动构建并生成 Release(版本号取自 tag,签名密钥在仓库 Secrets)。
