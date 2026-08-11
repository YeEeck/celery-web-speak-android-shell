# 04 · README OEM 保活白名单文档

## Question

按"只写文档"的决定,README 增加 OEM 保活设置章节:

1. 通用电池优化豁免(系统设置路径;说明 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 的取舍)
2. 小米(澎湃 OS / HyperOS)自启动 + 后台运行白名单设置路径(真机核对)
3. 华为 / OPPO / vivo 路径资料补全(标注"未真机验证")

产出:README 新章节。

Type: task
Blocked by: —
Status: resolved

## Answer

已随 v1.1.0 发版交付:仓库根目录新建 `README.md`,含「后台保活说明」章节:

- 保活语义说明(任务存在期间常驻 / 划掉全关 / 被杀不复活)
- 通用电池优化豁免路径(设置 → 电池 → 电池优化 → 不优化)
- 小米 / 澎湃 OS(HyperOS):省电策略=无限制 + 自启动=允许(Redmi K40 A13 真机核对 ✅)
- 华为 EMUI/HarmonyOS、OPPO ColorOS、vivo OriginOS:资料整理路径,标注「未真机验证」
- 权限用途表(麦克风 / 通知)与构建发布说明

后续若在真机核对其他厂商路径,直接更新 README 对应小节。
