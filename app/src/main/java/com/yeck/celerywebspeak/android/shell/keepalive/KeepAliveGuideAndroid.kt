package com.yeck.celerywebspeak.android.shell.keepalive

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * [KeepAliveGuideRules] 的 Android 适配器。
 *
 * 只负责真实 Intent 的构造、PackageManager 可解析性判断与 startActivity 异常兜底。
 * 选哪个候选、何时降级到应用信息页由纯规则 [resolveKeepAliveGuide] 决定。
 */
internal object KeepAliveGuideAndroid {

    /** 当前是否已获得电池优化豁免（PowerManager.isIgnoringBatteryOptimizations）。 */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return try {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    /** 用当前设备厂商与真实可解析性解析引导决策。 */
    fun resolveGuide(context: Context, isIgnoringBatteryOptimizations: Boolean): KeepAliveGuide =
        resolveKeepAliveGuide(Build.MANUFACTURER.orEmpty(), isIgnoringBatteryOptimizations) { spec ->
            canResolve(context, spec)
        }

    /**
     * 按规则打开厂商后台/省电设置：首个可解析候选优先，全部不可解析或启动异常时
     * 打开应用信息详情页。未知/原生机型或最终都打不开时返回 false（不崩溃）。
     */
    fun launchVendorSettings(context: Context): Boolean {
        val guide = resolveKeepAliveGuide(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations(context)
        ) { spec -> canResolve(context, spec) }

        return when (val action = guide.vendorAction) {
            is KeepAliveVendorAction.Launch -> {
                if (startSafely(context, buildIntent(context, action.spec))) {
                    true
                } else {
                    openAppDetails(context)
                }
            }

            KeepAliveVendorAction.OpenAppDetails -> openAppDetails(context)
            null -> false
        }
    }

    /**
     * 一键忽略电池优化：优先 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS（带 package URI），
     * resolveActivity 为 null 或启动异常时降级 ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS。
     *
     * 本应用仅通过 GitHub Releases / 直装 APK 分发（不上架 Google Play），
     * 因此有意使用 Play 政策限制的该 Intent；压制对应的 BatteryLife lint 告警。
     */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        val request = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        if (startSafely(context, request)) return

        val settings = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        if (!startSafely(context, settings)) {
            // 两个系统入口都不可用时再退到应用信息页，保证不出现无处可去/崩溃。
            openAppDetails(context)
        }
    }

    /** 打开系统“应用信息详情页”；应用详情页不可解析或启动失败时返回 false。 */
    fun openAppDetails(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        return startSafely(context, intent)
    }

    /** 把纯规则中的 Intent 规格转换成真实 Intent（含 extras 的实际取值）。 */
    fun buildIntent(context: Context, spec: KeepAliveIntentSpec): Intent {
        val intent = Intent(spec.action)
        if (spec.componentPackage != null && spec.componentClass != null) {
            intent.component = ComponentName(spec.componentPackage, spec.componentClass)
        }
        spec.extras.forEach { (key, value) ->
            val extra = when (value) {
                is KeepAliveExtraValue.Literal -> value.value
                KeepAliveExtraValue.PackageName -> context.packageName
                KeepAliveExtraValue.AppLabel -> appLabel(context)
            }
            intent.putExtra(key, extra)
        }
        return intent
    }

    private fun canResolve(context: Context, spec: KeepAliveIntentSpec): Boolean =
        try {
            buildIntent(context, spec).resolveActivity(context.packageManager) != null
        } catch (_: Exception) {
            false
        }

    private fun startSafely(context: Context, intent: Intent): Boolean {
        val resolvable = try {
            intent.resolveActivity(context.packageManager) != null
        } catch (_: Exception) {
            false
        }
        if (!resolvable) return false
        return try {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun appLabel(context: Context): String =
        try {
            context.applicationInfo.loadLabel(context.packageManager)
                .toString()
                .ifBlank { context.packageName }
        } catch (_: Exception) {
            context.packageName
        }
}
