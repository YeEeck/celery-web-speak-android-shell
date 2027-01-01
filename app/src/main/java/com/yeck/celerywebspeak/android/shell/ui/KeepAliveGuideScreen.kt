package com.yeck.celerywebspeak.android.shell.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yeck.celerywebspeak.android.shell.keepalive.BatteryOptimizationGuide
import com.yeck.celerywebspeak.android.shell.keepalive.KeepAliveGuideAndroid
import com.yeck.celerywebspeak.android.shell.keepalive.KeepAliveVendorGuide

/**
 * App 内置「后台保活引导」页，由启动入口页卡片或 WebView 的
 * celeryShell.openKeepAliveSettings() 打开。
 *
 * 页面可能覆盖在仍然存活的 WebView 之上：根 Surface 会消费指针事件，
 * 避免点击穿透到下层 WebView；状态在每次 ON_RESUME 时刷新。
 */
@Composable
internal fun KeepAliveGuideScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val ignored = rememberBatteryOptimizationIgnored()
    val guide = KeepAliveGuideAndroid.resolveGuide(context, ignored)

    BackHandler(onBack = onClose)

    Surface(
        modifier = Modifier
            .fillMaxSize()
            // 引导页作为覆盖层时挡住下层 WebView 的触摸事件。
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "后台保活",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text("关闭")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "按下面的指引放行后台限制，可显著降低锁屏或切到后台后被系统断开的概率。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))

            BatteryOptimizationSection(
                battery = guide.batteryOptimization,
                context = context
            )

            val vendorGuide = guide.vendorGuide
            if (vendorGuide != null) {
                Spacer(modifier = Modifier.height(12.dp))
                VendorGuideSection(
                    vendorGuide = vendorGuide,
                    lockTip = guide.recentTasksLockTip,
                    onOpenSettings = {
                        // 使用本次展示时解析出的动作与候选顺序，不再重新选择厂商/候选集合。
                        if (!KeepAliveGuideAndroid.launchVendorSettings(context, guide.vendorAction)) {
                            Toast.makeText(
                                context,
                                "无法打开系统设置，请手动前往设置",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                )
            } else {
                Spacer(modifier = Modifier.height(12.dp))
                GenericGuideSection(guide.genericHint.orEmpty())
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun BatteryOptimizationSection(
    battery: BatteryOptimizationGuide,
    context: Context
) {
    GuideCard {
        Text(
            text = "系统电池优化",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = battery.status,
            style = MaterialTheme.typography.bodyMedium,
            color = if (battery.ignoringBatteryOptimizations) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            }
        )
        val actionLabel = battery.actionLabel
        if (actionLabel != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    KeepAliveGuideAndroid.requestIgnoreBatteryOptimizations(context)
                }
            ) {
                Text(actionLabel)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "点击后优先弹出系统「忽略电池优化」确认框；系统无法处理时自动打开电池优化列表。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun VendorGuideSection(
    vendorGuide: KeepAliveVendorGuide,
    lockTip: String?,
    onOpenSettings: () -> Unit
) {
    GuideCard {
        Text(
            text = vendorGuide.title,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        vendorGuide.steps.forEachIndexed { index, step ->
            Text(
                text = "${index + 1}. $step",
                style = MaterialTheme.typography.bodyMedium
            )
            if (index != vendorGuide.steps.lastIndex) {
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onOpenSettings) {
            Text("打开厂商后台 / 省电设置")
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "若当前系统版本无法直达，会自动打开应用信息详情页。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!lockTip.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "最近任务加锁",
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = lockTip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GenericGuideSection(hint: String) {
    GuideCard {
        Text(
            text = "通用提示",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun GuideCard(content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            content = content
        )
    }
}
