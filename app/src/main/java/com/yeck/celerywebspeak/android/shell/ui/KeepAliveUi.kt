package com.yeck.celerywebspeak.android.shell.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yeck.celerywebspeak.android.shell.keepalive.KeepAliveGuideAndroid

/**
 * 电池优化豁免状态：初始读取一次，之后在每次 ON_RESUME（从系统设置返回应用）
 * 时重新查询 PowerManager.isIgnoringBatteryOptimizations。引导页覆盖在设置/WebView
 * 之上时也同样会被刷新。
 */
@Composable
internal fun rememberBatteryOptimizationIgnored(): Boolean {
    val context = LocalContext.current
    var ignored by remember {
        mutableStateOf(KeepAliveGuideAndroid.isIgnoringBatteryOptimizations(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignored = KeepAliveGuideAndroid.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    return ignored
}

/**
 * 启动入口页的精简“后台保活状态”卡片。
 * 未豁免时用高亮容错色提醒，已豁免时显示就绪；点击进入保活引导页。
 * 卡片本身不阻塞输入服务器地址或连接服务器。
 */
@Composable
internal fun KeepAliveStatusCard(
    ignored: Boolean,
    onClick: () -> Unit
) {
    val containerColor = if (ignored) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (ignored) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "后台保活状态",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (ignored) "已就绪" else "未设置",
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (ignored) {
                    "系统已允许本应用后台运行"
                } else {
                    "电池优化未豁免，息屏后可能被系统限制"
                },
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (ignored) "查看保活引导 ›" else "去设置 ›",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
