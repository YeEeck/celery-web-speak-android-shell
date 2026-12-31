package com.yeck.celerywebspeak.android.shell.keepalive

/**
 * 后台保活引导的纯 JVM 规则（不依赖 Android）。
 *
 * 这里只做“决策”：识别厂商、暴露候选系统页面的 Intent 规格、按调用方注入的
 * 可解析性判断选择首个命中项，全部不可达时给出应用详情页兜底。真实 Intent 的
 * 构造与 PackageManager / startActivity 调用在 Android 适配器中完成，便于在
 * JVM 单测中验证决策而不伪造 Android OS 行为。
 */

/** 引导页覆盖的五大厂商阵营；子品牌在 [keepAliveVendorFor] 中归一化。 */
internal enum class KeepAliveVendor {
    XIAOMI,
    HUAWEI,
    OPPO,
    VIVO,
    SAMSUNG
}

/** 候选 Intent 中额外参数的取值来源；由 Android 适配器填入真实值。 */
internal sealed interface KeepAliveExtraValue {
    data class Literal(val value: String) : KeepAliveExtraValue

    data object PackageName : KeepAliveExtraValue

    data object AppLabel : KeepAliveExtraValue
}

/**
 * 候选系统页面的纯规格。Android 适配器据此构造 Intent：
 * - 有完整 component 时按显式组件启动；
 * - 仅 action 时按隐式 Intent 启动；
 * - extras 的键名与取值来源来自规则，实际值由适配器提供。
 */
internal data class KeepAliveIntentSpec(
    val label: String,
    val action: String? = null,
    val componentPackage: String? = null,
    val componentClass: String? = null,
    val extras: Map<String, KeepAliveExtraValue> = emptyMap()
) {
    init {
        require(action != null || (componentPackage != null && componentClass != null)) {
            "候选 Intent 必须声明 action 或完整 component"
        }
    }
}

/** 某个厂商分支的展示文案与按优先级排序的候选直达入口。 */
internal data class KeepAliveVendorGuide(
    val vendor: KeepAliveVendor,
    val title: String,
    val steps: List<String>,
    val candidates: List<KeepAliveIntentSpec>
)

/** 系统电池优化项的实时状态与是否仍需展示一键操作。 */
internal data class BatteryOptimizationGuide(
    val ignoringBatteryOptimizations: Boolean,
    val status: String,
    val actionLabel: String?
)

/** 厂商入口的最终决策：首个可解析的候选，或应用信息详情页兜底。 */
internal sealed interface KeepAliveVendorAction {
    data class Launch(val spec: KeepAliveIntentSpec) : KeepAliveVendorAction

    data object OpenAppDetails : KeepAliveVendorAction
}

/**
 * 解析后的引导页内容。
 * - [vendor] 为 null 表示原生 Android / 未知品牌，只展示通用电池优化与说明；
 * - [vendorAction] 仅在存在厂商入口时有值。
 */
internal data class KeepAliveGuide(
    val batteryOptimization: BatteryOptimizationGuide,
    val vendorGuide: KeepAliveVendorGuide?,
    val vendorAction: KeepAliveVendorAction?,
    val recentTasksLockTip: String?,
    val genericHint: String?
) {
    val vendor: KeepAliveVendor?
        get() = vendorGuide?.vendor
}

/** 最近任务加锁提示：仅对国产 ROM 等需要加锁的厂商展示。 */
internal const val RECENT_TASKS_LOCK_TIP =
    "在最近任务（多任务）中下拉或长按本应用卡片，选择「锁定」或「加锁」，避免被一键清理。"

/** 原生 Android / 未知品牌的最小说明。 */
internal const val GENERIC_KEEP_ALIVE_HINT =
    "你的设备没有额外的厂商后台入口。完成上面的电池优化豁免后，通常即可保持后台运行；如仍被限制，请在系统「应用信息 → 电池」中允许后台活动。"

/**
 * 把 Build.MANUFACTURER 归一化为厂商阵营；未知/原生 Android 返回 null。
 * 大小写、首尾空白与子品牌（Redmi / POCO / HONOR / OnePlus / realme / iQOO）都在这里处理。
 */
internal fun keepAliveVendorFor(manufacturer: String): KeepAliveVendor? {
    val normalized = manufacturer.trim().lowercase()
    if (normalized.isEmpty()) return null
    return when {
        normalized.contains("xiaomi") ||
            normalized.contains("redmi") ||
            normalized.contains("poco") -> KeepAliveVendor.XIAOMI

        normalized.contains("huawei") ||
            normalized.contains("honor") -> KeepAliveVendor.HUAWEI

        normalized.contains("oppo") ||
            normalized.contains("oneplus") ||
            normalized.contains("realme") -> KeepAliveVendor.OPPO

        normalized.contains("vivo") ||
            normalized.contains("iqoo") -> KeepAliveVendor.VIVO

        normalized.contains("samsung") -> KeepAliveVendor.SAMSUNG

        else -> null
    }
}

/**
 * 解析保活引导决策。
 *
 * @param manufacturer 设备厂商（通常是 Build.MANUFACTURER）
 * @param isIgnoringBatteryOptimizations 当前是否已忽略电池优化
 * @param canResolve 候选 Intent 是否可解析；由 Android 适配器用 PackageManager 实现
 */
internal fun resolveKeepAliveGuide(
    manufacturer: String,
    isIgnoringBatteryOptimizations: Boolean,
    canResolve: (KeepAliveIntentSpec) -> Boolean
): KeepAliveGuide {
    val batteryOptimization = batteryOptimizationGuide(isIgnoringBatteryOptimizations)
    val vendor = keepAliveVendorFor(manufacturer)
        ?: return KeepAliveGuide(
            batteryOptimization = batteryOptimization,
            vendorGuide = null,
            vendorAction = null,
            recentTasksLockTip = null,
            genericHint = GENERIC_KEEP_ALIVE_HINT
        )

    val vendorGuide = keepAliveVendorGuide(vendor)
    val resolved = vendorGuide.candidates.firstOrNull { spec ->
        runCatching { canResolve(spec) }.getOrDefault(false)
    }
    return KeepAliveGuide(
        batteryOptimization = batteryOptimization,
        vendorGuide = vendorGuide,
        vendorAction = if (resolved != null) {
            KeepAliveVendorAction.Launch(resolved)
        } else {
            KeepAliveVendorAction.OpenAppDetails
        },
        recentTasksLockTip = RECENT_TASKS_LOCK_TIP,
        genericHint = null
    )
}

private fun batteryOptimizationGuide(isIgnoring: Boolean): BatteryOptimizationGuide =
    if (isIgnoring) {
        BatteryOptimizationGuide(
            ignoringBatteryOptimizations = true,
            status = "已忽略电池优化，后台运行已就绪",
            actionLabel = null
        )
    } else {
        BatteryOptimizationGuide(
            ignoringBatteryOptimizations = false,
            status = "尚未忽略电池优化，息屏后可能被系统限制",
            actionLabel = "一键忽略电池优化"
        )
    }

/** 返回厂商对应的展示文案与有序候选入口。 */
internal fun keepAliveVendorGuide(vendor: KeepAliveVendor): KeepAliveVendorGuide =
    when (vendor) {
        KeepAliveVendor.XIAOMI -> KeepAliveVendorGuide(
            vendor = vendor,
            title = "小米 / Redmi（MIUI / HyperOS）",
            steps = listOf(
                "在「省电策略」中选择「无限制」",
                "在「自启动」中允许本应用",
                "在多任务卡片中锁定本应用"
            ),
            candidates = listOf(
                KeepAliveIntentSpec(
                    label = "省电策略",
                    componentPackage = "com.miui.powerkeeper",
                    componentClass = "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    extras = mapOf(
                        "package_name" to KeepAliveExtraValue.PackageName,
                        "package_label" to KeepAliveExtraValue.AppLabel
                    )
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理",
                    componentPackage = "com.miui.securitycenter",
                    componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            )
        )

        KeepAliveVendor.HUAWEI -> KeepAliveVendorGuide(
            vendor = vendor,
            title = "华为 / 荣耀（EMUI / HarmonyOS / MagicOS）",
            steps = listOf(
                "在「应用启动管理」中关闭本应用的「自动管理」",
                "允许自启动、关联启动和后台活动",
                "在「电池」中将本应用设为允许后台运行"
            ),
            candidates = listOf(
                KeepAliveIntentSpec(
                    label = "应用启动管理",
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "应用启动管理（旧版）",
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
                ),
                KeepAliveIntentSpec(
                    label = "受保护应用",
                    componentPackage = "com.huawei.systemmanager",
                    componentClass = "com.huawei.systemmanager.optimize.process.ProtectActivity"
                ),
                KeepAliveIntentSpec(
                    label = "荣耀应用启动管理",
                    componentPackage = "com.hihonor.systemmanager",
                    componentClass = "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "荣耀应用启动管理（旧版）",
                    componentPackage = "com.hihonor.systemmanager",
                    componentClass = "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"
                )
            )
        )

        KeepAliveVendor.OPPO -> KeepAliveVendorGuide(
            vendor = vendor,
            title = "OPPO / 一加 / realme（ColorOS）",
            steps = listOf(
                "在「耗电管理」中允许完全后台行为（或关闭智能优化）",
                "开启「自启动」",
                "在多任务卡片中锁定本应用"
            ),
            candidates = listOf(
                KeepAliveIntentSpec(
                    label = "应用耗电管理",
                    componentPackage = "com.oplus.battery",
                    componentClass = "com.oplus.battery.settings.AppBatteryManagerActivity"
                ),
                KeepAliveIntentSpec(
                    label = "耗电管理",
                    componentPackage = "com.coloros.oppoguardelf",
                    componentClass = "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity"
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理",
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理（新版）",
                    componentPackage = "com.coloros.safecenter",
                    componentClass = "com.coloros.safecenter.startupapp.StartupAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理（OPLUS）",
                    componentPackage = "com.oplus.safecenter",
                    componentClass = "com.oplus.safecenter.permission.startup.StartupAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理（旧版）",
                    componentPackage = "com.oppo.safe",
                    componentClass = "com.oppo.safe.permission.startup.StartupAppListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "一加启动管理",
                    componentPackage = "com.oneplus.security",
                    componentClass = "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"
                )
            )
        )

        KeepAliveVendor.VIVO -> KeepAliveVendorGuide(
            vendor = vendor,
            title = "vivo / iQOO（OriginOS）",
            steps = listOf(
                "开启「自启动」",
                "在「后台耗电管理」中允许后台高耗电",
                "在多任务卡片中锁定本应用"
            ),
            candidates = listOf(
                KeepAliveIntentSpec(
                    label = "自启动管理",
                    componentPackage = "com.iqoo.secure",
                    componentClass = "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                ),
                KeepAliveIntentSpec(
                    label = "白名单管理",
                    componentPackage = "com.iqoo.secure",
                    componentClass = "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                ),
                KeepAliveIntentSpec(
                    label = "自启动管理（权限管理）",
                    componentPackage = "com.vivo.permissionmanager",
                    componentClass = "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                ),
                KeepAliveIntentSpec(
                    label = "后台高耗电管理",
                    componentPackage = "com.vivo.abe",
                    componentClass = "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"
                )
            )
        )

        KeepAliveVendor.SAMSUNG -> KeepAliveVendorGuide(
            vendor = vendor,
            title = "三星（One UI）",
            steps = listOf(
                "在「电池」中将本应用设为「不受限制」",
                "在「后台使用限制」中把本应用加入「从不休眠的应用」",
                "在多任务卡片中锁定本应用"
            ),
            candidates = listOf(
                KeepAliveIntentSpec(
                    label = "电池",
                    componentPackage = "com.samsung.android.lool",
                    componentClass = "com.samsung.android.sm.ui.battery.BatteryActivity"
                ),
                KeepAliveIntentSpec(
                    label = "电池（新版）",
                    componentPackage = "com.samsung.android.lool",
                    componentClass = "com.samsung.android.sm.battery.ui.BatteryActivity"
                ),
                KeepAliveIntentSpec(
                    label = "电池（旧版）",
                    componentPackage = "com.samsung.android.sm",
                    componentClass = "com.samsung.android.sm.ui.battery.BatteryActivity"
                )
            )
        )
    }
