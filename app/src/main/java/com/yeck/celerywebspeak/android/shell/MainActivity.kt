package com.yeck.celerywebspeak.android.shell

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yeck.celerywebspeak.android.shell.ui.AppTheme
import com.yeck.celerywebspeak.android.shell.ui.KeepAliveGuideScreen
import com.yeck.celerywebspeak.android.shell.ui.SetupScreen
import com.yeck.celerywebspeak.android.shell.ui.WebViewScreen

private const val PREFS_NAME = "app_prefs"
private const val KEY_SERVER_URL = "server_url"
private const val KEY_NOTIF_ASKED = "notif_permission_asked"

class MainActivity : ComponentActivity() {

    /**
     * 保活引导页覆盖层开关。引导页覆盖期间不改变 [Screen]，因此从 WebView 打开时
     * 下层 WebView 仍保持组合与存活，关闭后不会重载页面。
     */
    private var keepAliveGuideOpen by mutableStateOf(false)

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge: transparent status/navigation bars, content draws behind them
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Web content has dark header — use light (white) status bar icons
        WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightStatusBars = false

        setContent {
            AppTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var screen by remember { mutableStateOf<Screen>(Screen.CheckingPermission) }
                    var serverUrl by remember { mutableStateOf("") }
                    var resumeCount by remember { mutableIntStateOf(0) }

                    // Observe lifecycle to re-check permission when returning from settings
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                resumeCount++
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                        }
                    }

                    val permissionLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        if (granted) {
                            startKeepAlive()
                            requestNotificationPermissionIfNeeded()
                            screen = Screen.Setup
                        } else {
                            screen = Screen.PermissionDenied
                        }
                    }

                    LaunchedEffect(Unit) {
                        val hasPermission = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED

                        if (hasPermission) {
                            startKeepAlive()
                            requestNotificationPermissionIfNeeded()
                            screen = Screen.Setup
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }

                    // Re-check permission on resume (e.g. returning from settings)
                    LaunchedEffect(resumeCount) {
                        if (resumeCount > 0 && screen == Screen.PermissionDenied) {
                            val granted = ContextCompat.checkSelfPermission(
                                this@MainActivity, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) {
                                startKeepAlive()
                                requestNotificationPermissionIfNeeded()
                                screen = Screen.Setup
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when (screen) {
                            Screen.CheckingPermission -> {
                                PermissionCheckScreen()
                            }

                            Screen.PermissionDenied -> {
                                PermissionDeniedScreen(
                                    onGoToSettings = {
                                        val intent = Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", packageName, null)
                                        )
                                        startActivity(intent)
                                    }
                                )
                            }

                            Screen.Setup -> {
                                val savedUrl = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                    .getString(KEY_SERVER_URL, "") ?: ""
                                SetupScreen(
                                    savedUrl = savedUrl,
                                    onOpenKeepAliveGuide = { openKeepAliveGuide() }
                                ) { url ->
                                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                        .edit()
                                        .putString(KEY_SERVER_URL, url)
                                        .apply()
                                    serverUrl = url
                                    screen = Screen.WebView
                                }
                            }

                            Screen.WebView -> {
                                // WebView fills the entire screen (edge-to-edge),
                                // web app handles safe area via viewport-fit=cover
                                WebViewScreen(
                                    url = serverUrl,
                                    onExit = { exitApp() },
                                    onOpenKeepAliveSettings = { openKeepAliveGuide() }
                                )
                            }
                        }

                        // 引导页作为覆盖层显示：不改变 screen，WebView 保持组合与存活。
                        if (keepAliveGuideOpen) {
                            KeepAliveGuideScreen(onClose = { keepAliveGuideOpen = false })
                        }
                    }
                }
            }
        }
    }

    /** 打开保活引导覆盖层；Activity 已结束（无界面可显示）时安全忽略。 */
    private fun openKeepAliveGuide() {
        if (isFinishing || isDestroyed) return
        keepAliveGuideOpen = true
    }
}

private enum class Screen {
    CheckingPermission,
    PermissionDenied,
    Setup,
    WebView
}

/** 常驻保活:RECORD_AUDIO 已授予(前台可见)时启动,满足 microphone FGS 的 while-in-use 约束。 */
private fun ComponentActivity.startKeepAlive() {
    startForegroundService(Intent(this, KeepAliveService::class.java))
}

/** Android 13+:通知权限拒绝不影响 FGS 运行;每个安装只提示一次,不反复打扰。 */
private fun ComponentActivity.requestNotificationPermissionIfNeeded() {
    if (Build.VERSION.SDK_INT < 33) return
    if (ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    ) return
    val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_NOTIF_ASKED, false)) return
    prefs.edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
}

/** 退出 = 全关:Activity 结束同时停止保活服务,不留空转(任务仍在最近任务里)。 */
private fun ComponentActivity.exitApp() {
    // stopService 异步执行:先同步清掉渲染进程掉线提醒,保证主动退出也立即清理通知。
    RendererGoneNotifier.cancel(this)
    stopService(Intent(this, KeepAliveService::class.java))
    finish()
}

@androidx.compose.runtime.Composable
private fun PermissionCheckScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "正在检查麦克风权限",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@androidx.compose.runtime.Composable
private fun PermissionDeniedScreen(onGoToSettings: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "需要麦克风权限",
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "本应用需要录音权限才能正常使用语音功能。请在系统设置中授予麦克风权限。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onGoToSettings) {
            Text("前往设置")
        }
    }
}
