package com.yeck.celerywebspeak.android.shell.ui

/**
 * 桥接回调的主线程调度接缝：按 token 投递与取消可取消任务。
 * Android 侧由 Handler 适配，JVM 单测使用内存队列。
 */
internal interface BridgeMainThreadQueue {
    fun post(token: Any, runnable: () -> Unit)

    fun cancel(token: Any)
}

/**
 * celeryShell 桥接回调的代际门控。
 *
 * 桥接方法在 WebView 桥接线程收到调用后，需要投递到主线程才能触碰保活服务与导航。
 * 若页面在任务执行前发生顶层重载、渲染进程崩溃或 WebView 销毁，旧页面已投递的回调
 * 必须在主线程 reset 之后失效，否则会把已释放的 WakeLock / WifiLock / MediaSession
 * 重新拉起。每次 [reset] / [release] 递增代际并移除队列中同 token 的任务；任务执行时
 * 再校验捕获的代际，覆盖“取消与投递交错”的竞态。[release] 之后永久失效。
 */
internal class CeleryShellBridgeCallbacks(
    private val queue: BridgeMainThreadQueue
) {
    private val lock = Any()
    private val token = Any()
    private var generation = 0L
    private var released = false

    fun post(action: () -> Unit) {
        synchronized(lock) {
            if (released) return
            val postedGeneration = generation
            queue.post(token) {
                val stillValid = synchronized(lock) {
                    !released && generation == postedGeneration
                }
                if (stillValid) action()
            }
        }
    }

    /** 页面顶层重载或渲染进程崩溃：丢弃旧页面已经排队的回调。 */
    fun reset() {
        synchronized(lock) {
            generation++
            queue.cancel(token)
        }
    }

    /** WebView 销毁：丢弃排队回调并让此后所有投递永久失效。 */
    fun release() {
        synchronized(lock) {
            released = true
            generation++
            queue.cancel(token)
        }
    }
}
