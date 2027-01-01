package com.yeck.celerywebspeak.android.shell.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yeck.celerywebspeak.android.shell.KeepAliveService
import com.yeck.celerywebspeak.android.shell.RendererGoneNotifier
import kotlinx.coroutines.delay

/** Matches the web app's --rail dark color so the system-bars inset area blends in. */
private val RailColor = Color(0xFF1E1F22)

/** 用主线程 Handler 按 token 调度桥接回调，token 供 reset/release 时整批取消。 */
private class HandlerBridgeMainThreadQueue(
    private val handler: Handler
) : BridgeMainThreadQueue {
    override fun post(token: Any, runnable: () -> Unit) {
        handler.postAtTime(runnable, token, SystemClock.uptimeMillis())
    }

    override fun cancel(token: Any) {
        handler.removeCallbacksAndMessages(token)
    }
}

/**
 * Marker injected into the WebView so the web app can detect that it is
 * running inside the Android shell and report itself as the "android" client.
 * Exposed via addJavascriptInterface so it exists before any page script
 * runs, avoiding the injection races that evaluateJavascript is subject to.
 */
private class CeleryShellBridge(
    private val context: Context,
    private val onOpenKeepAliveSettings: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbacks = CeleryShellBridgeCallbacks(
        HandlerBridgeMainThreadQueue(mainHandler)
    )

    @JavascriptInterface
    fun platform(): String = "android"

    @JavascriptInterface
    fun version(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /**
     * Web 端上报语音会话活跃状态与展示标签,驱动壳端两级保活。
     * 调用来自 WebView 的桥接线程:先调度到主线程再触碰保活服务;
     * label 允许为空/null(由协调器回退默认文案)。
     */
    @JavascriptInterface
    fun setVoiceSessionState(active: Boolean, label: String?) {
        val safeLabel = label.orEmpty()
        callbacks.post {
            KeepAliveService.setVoiceSessionState(active, safeLabel)
        }
    }

    /**
     * Web 端上报语音会话活跃状态、标题与副标题,驱动壳端两级保活与卡片文案。
     * 与两参 [setVoiceSessionState] 并存以兼容旧版 Web;title/subtitle 允许为空/null,
     * 由协调器分别回退默认文案。
     */
    @JavascriptInterface
    fun setVoiceSessionDetails(active: Boolean, title: String?, subtitle: String?) {
        val safeTitle = title.orEmpty()
        val safeSubtitle = subtitle.orEmpty()
        callbacks.post {
            KeepAliveService.setVoiceSessionDetails(active, safeTitle, safeSubtitle)
        }
    }

    /**
     * Web 设置页按需唤起壳端保活引导页。
     * 调用来自 WebView 的桥接线程:先调度到主线程,再交给 Activity 判断是否仍可展示;
     * 引导页覆盖在 WebView 之上,不销毁或重载页面。
     */
    @JavascriptInterface
    fun openKeepAliveSettings() {
        callbacks.post {
            onOpenKeepAliveSettings()
        }
    }

    /** 顶层页面重载或渲染进程崩溃：旧页面已经排队的桥接回调立即失效。 */
    fun resetCallbacks() {
        callbacks.reset()
    }

    /** WebView 销毁：废弃排队回调，旧页面此后的调用也不再生效。 */
    fun release() {
        callbacks.release()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewScreen(
    url: String,
    onExit: () -> Unit,
    onOpenKeepAliveSettings: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var lastBackPressTime by remember { mutableLongStateOf(0L) }
    var webViewKey by remember { mutableStateOf(0) }
    val bridgeByWebView = remember { mutableMapOf<WebView, CeleryShellBridge>() }
    val imeBottom = WindowInsets.ime.getBottom(density)

    // When keyboard starts appearing, scroll focused input into view concurrently
    // with the keyboard animation (50ms is just enough for the first layout frame).
    LaunchedEffect(imeBottom) {
        if (imeBottom > 0) {
            delay(50)
            webView?.evaluateJavascript(
                """(function(){
                    var el=document.activeElement;
                    if(el&&(el.tagName==='INPUT'||el.tagName==='TEXTAREA'||el.isContentEditable)){
                        el.scrollIntoView({block:'center',behavior:'smooth'});
                    }
                })()""".trimIndent(),
                null
            )
        }
    }

    BackHandler {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackPressTime < 2000) {
                onExit()
            } else {
                lastBackPressTime = now
                Toast.makeText(context, "再按一次退出", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RailColor)
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
    ) {
        key(webViewKey) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        // 渲染进程在不可见时不降级,降低后台切到高内存应用时被 LMKD 单独回收的概率。
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        // Keep Chromium's percentage-height viewport tied to the AndroidView bounds.
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        // Same dark base as the inset area — no white flash while loading
                        setBackgroundColor(RailColor.toArgb())
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.setSupportZoom(false)
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true

                        val bridge = CeleryShellBridge(ctx, onOpenKeepAliveSettings)
                        addJavascriptInterface(bridge, "celeryShell")
                        bridgeByWebView[this] = bridge

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest
                            ): Boolean {
                                val requestUrl = request.url
                                val baseUrl = Uri.parse(url)
                                return if (requestUrl.host != baseUrl.host) {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, requestUrl)
                                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        ctx.startActivity(intent)
                                    } catch (_: Exception) {}
                                    true
                                } else {
                                    false
                                }
                            }

                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: Bitmap?
                            ) {
                                super.onPageStarted(view, url, favicon)
                                // 顶层主框架页面加载/重载会销毁旧页面的语音会话,先归位强保活状态。
                                // SPA 的 pushState/hash 路由与 iframe 加载不触发 onPageStarted,
                                // 因此正常站内导航不会误释放语音期间的锁。
                                view?.let { bridgeByWebView[it]?.resetCallbacks() }
                                KeepAliveService.resetVoiceSession()
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                // Strip Chromium's default blue tap highlight globally. No
                                // !important — yield to any highlight color the app sets
                                // itself. The id guard keeps it idempotent across repeated
                                // onPageFinished calls (iframes/redirects); the <style>
                                // persists through SPA route changes and is re-injected on
                                // full reloads.
                                view?.evaluateJavascript(
                                    """(function(){
                                        if(!document.getElementById('celery-no-tap-highlight')){
                                            var s=document.createElement('style');
                                            s.id='celery-no-tap-highlight';
                                            s.textContent='*{-webkit-tap-highlight-color:transparent;}';
                                            (document.head||document.documentElement).appendChild(s);
                                        }
                                    })()""".trimIndent(),
                                    null
                                )
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: RenderProcessGoneDetail
                            ): Boolean {
                                // 渲染进程已被系统回收:先归位语音强保活状态,并触发 WebView 重建(新 WebView 会重新加载页面)。
                                bridgeByWebView[view]?.resetCallbacks()
                                KeepAliveService.resetVoiceSession()
                                webViewKey++
                                when {
                                    // 前台可见(含 onPause 但尚未 onStop)时弹短 Toast。
                                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) -> {
                                        Toast.makeText(ctx, "连接已重载，请检查语音状态", Toast.LENGTH_SHORT).show()
                                    }
                                    // CREATED = Activity 已 onStop,处于后台;销毁中/未初始化则不提醒。
                                    lifecycleOwner.lifecycle.currentState == Lifecycle.State.CREATED -> {
                                        RendererGoneNotifier.show(ctx)
                                    }
                                }
                                return true
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) {
                                request.grant(request.resources)
                            }
                        }

                        loadUrl(url)
                        webView = this
                    }
                },
                onRelease = { wv ->
                    bridgeByWebView.remove(wv)?.release()
                    CookieManager.getInstance().flush()
                    wv.stopLoading()
                    wv.destroy()
                    webView = null
                    // WebView 销毁(含渲染进程丢失后的重建)后页面已不存在,归位强保活状态。
                    KeepAliveService.resetVoiceSession()
                }
            )
        }
    }
}
