package com.yeck.celerywebspeak.android.shell.keepalive

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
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
     * 按规则打开厂商后台/省电设置：按候选顺序逐个尝试启动，成功即止；全部候选不可达
     * 或启动失败时才统一打开应用信息详情页。未知/原生机型或最终都打不开时返回 false（不崩溃）。
     *
     * [action] 必须是引导页已经展示的那次解析结果：本方法不再重新执行
     * [resolveKeepAliveGuide] 重新选择厂商/候选集合，只按展示时的候选顺序逐个尝试，
     * 全部失败才降级，避免“展示的引导”与“点击后打开的页面”不一致。
     */
    fun launchVendorSettings(context: Context, action: KeepAliveVendorAction?): Boolean =
        launchKeepAliveVendorAction(
            action = action,
            tryLaunch = { spec -> startSafely(context, buildIntent(context, spec)) },
            openAppDetails = { openAppDetails(context) }
        )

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
        val intent = Intent()
        intent.component = ComponentName(spec.componentPackage, spec.componentClass)
        spec.extras.forEach { (key, value) ->
            val extra = when (value) {
                KeepAliveExtraValue.PackageName -> context.packageName
                KeepAliveExtraValue.AppLabel -> appLabel(context)
            }
            intent.putExtra(key, extra)
        }
        return intent
    }

    private fun canResolve(context: Context, spec: KeepAliveIntentSpec): Boolean =
        try {
            canStartActivity(context, buildIntent(context, spec))
        } catch (_: Exception) {
            false
        }

    /**
     * 目标 Activity 必须真实可启动：可解析、已 exported 且本应用持有其声明的权限。
     * 部分国产 ROM 的系统页存在但未导出或受权限保护，直接 startActivity 会抛 SecurityException。
     */
    private fun canStartActivity(context: Context, intent: Intent): Boolean {
        val resolveInfo = context.packageManager.resolveActivity(
            intent,
            PackageManager.MATCH_DEFAULT_ONLY
        ) ?: return false
        val activityInfo: ActivityInfo? = resolveInfo.activityInfo
        if (activityInfo == null || !activityInfo.exported) return false
        val requiredPermission = activityInfo.permission
        if (!requiredPermission.isNullOrEmpty() &&
            context.checkSelfPermission(requiredPermission) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }

    private fun startSafely(context: Context, intent: Intent): Boolean {
        val resolvable = try {
            canStartActivity(context, intent)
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
