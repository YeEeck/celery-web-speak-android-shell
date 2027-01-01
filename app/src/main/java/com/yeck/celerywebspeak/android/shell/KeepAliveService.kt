package com.yeck.celerywebspeak.android.shell

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.yeck.celerywebspeak.android.shell.keepalive.AndroidVoiceSessionResources
import com.yeck.celerywebspeak.android.shell.keepalive.KeepAliveNotifications
import com.yeck.celerywebspeak.android.shell.keepalive.VoiceSessionKeepAliveCoordinator

/**
 * 常驻保活前台服务:App 任务存在期间保持进程存活,让 WebView 内的
 * LiveKit 语音会话在切后台/息屏时继续(双向,能听能说)。
 *
 * 类型:mediaPlayback + microphone。Android 14+ 要求 microphone 类型才能后台采集;
 * 小米在 Android 13 上已按同样规则执行(仅传 mediaPlayback 会被系统静音后台麦克风),
 * 因此 API 29+ 一律带上两个类型位。
 *
 * 生命周期语义(与产品决定一致):
 * - 划掉最近任务(onTaskRemoved)→ 全关:stopForeground + stopSelf
 * - 进程被系统杀死 → 不自动重启(NOT_STICKY;WebView 已随 Activity 销毁,复活无保活对象)
 * - 小米会无视 NOT_STICKY 在划掉后复活一次服务进程 → 无任务时立即 stopSelf,不留空转
 *
 * 两级保活:常驻服务本身是基础层(不持锁、不激活媒体会话);Web 端上报语音
 * 会话活跃后,由 [VoiceSessionKeepAliveCoordinator] 驱动强保活层(持锁、
 * 激活 MediaSession、切换 MediaStyle 通知)。任何异常/退出路径都归位到基础层。
 */
class KeepAliveService : Service() {

    private lateinit var voiceResources: AndroidVoiceSessionResources
    private lateinit var voiceCoordinator: VoiceSessionKeepAliveCoordinator

    override fun onCreate() {
        super.onCreate()
        KeepAliveNotifications.createChannel(this)
        voiceResources = AndroidVoiceSessionResources(this)
        voiceCoordinator = VoiceSessionKeepAliveCoordinator(voiceResources)
        runningInstance = this
    }

    override fun onDestroy() {
        // 服务销毁是锁泄漏防线的最后一环:无条件归位强保活,再释放媒体会话。
        voiceCoordinator.shutdown()
        voiceResources.release()
        // 服务停止即全关:一并清掉渲染进程掉线提醒(与常驻通知 ID 1 无关)。
        RendererGoneNotifier.cancel(this)
        if (runningInstance === this) {
            runningInstance = null
        }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 无任务 = 没有 Activity/WebView,保活没有对象(冷启动时任务先于 onCreate 存在,
        // 正常路径不会走到这里)。小米划掉任务后会复活一次服务进程,靠这个守卫结束它。
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        if (activityManager.appTasks.isEmpty()) {
            // 无保活对象:归位并退出(小米划掉任务后可能复活服务)。
            voiceCoordinator.shutdown()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 划掉任务 = 全关:先释放强保活资源,再移除通知并停止服务。
        voiceCoordinator.shutdown()
        RendererGoneNotifier.cancel(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * 语音会话强保活状态归位入口:渲染进程丢失、WebView 顶层页面重载或销毁时调用。
     * 无条件释放 WakeLock / WifiLock、停用 MediaSession 并将通知恢复为常规轻提示。
     * 幂等;不会拉起服务。
     */
    private fun resetVoiceSessionState() {
        voiceCoordinator.reset()
    }

    /**
     * 语音会话状态入口(来自 Web 端 celeryShell 旧版两参桥接,已调度到主线程)。
     */
    private fun setVoiceSessionState(active: Boolean, label: String) {
        voiceCoordinator.voiceSessionChanged(active, label)
    }

    /**
     * 语音会话详情入口(来自 Web 端 celeryShell 三参桥接,已调度到主线程)。
     */
    private fun setVoiceSessionDetails(active: Boolean, title: String, subtitle: String) {
        voiceCoordinator.voiceSessionChanged(active, title, subtitle)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // 类型参数用本地常量(值镜像 ServiceInfo.FOREGROUND_SERVICE_TYPE_*),
    // lint 无法识别为合法 IntDef 值,此处有意压制。
    @SuppressLint("WrongConstant")
    private fun startAsForeground() {
        // 用适配器保存的当前通知:语音活跃期间重复 onStartCommand 也不会把
        // MediaStyle 通知降级回基础层通知。
        val notification = voiceResources.foregroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                TYPE_MEDIA_PLAYBACK or TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = KeepAliveNotifications.NOTIFICATION_ID

        // ServiceInfo.FOREGROUND_SERVICE_TYPE_* 的常量值;本地定义以避开
        // lint NewApi(minSdk 26 < 常量引入版本),值保持不变。
        private const val TYPE_MEDIA_PLAYBACK = 1 shl 1
        private const val TYPE_MICROPHONE = 1 shl 7

        /** 当前进程内运行中的服务实例;服务创建时登记、销毁时清空。 */
        @Volatile
        private var runningInstance: KeepAliveService? = null

        /**
         * 通知正在运行的保活服务归位语音会话强保活状态。
         * 服务未运行时直接忽略(不拉起服务、不抛异常),可安全重复调用。
         * 调用点为 WebViewClient 回调与服务生命周期回调,均为主线程;从其他线程调用前需先切主线程。
         */
        fun resetVoiceSession() {
            runningInstance?.resetVoiceSessionState()
        }

        /**
         * 语音会话状态上报入口(兼容旧版两参桥接)。WebView 桥接已调度到主线程后调用。
         * 服务未运行时忽略(不拉起服务、不抛异常);基础层由 MainActivity 在前台启动。
         */
        fun setVoiceSessionState(active: Boolean, label: String) {
            runningInstance?.setVoiceSessionState(active, label)
        }

        /**
         * 语音会话详情上报入口(新版三参桥接)。WebView 桥接已调度到主线程后调用。
         * 服务未运行时忽略(不拉起服务、不抛异常);基础层由 MainActivity 在前台启动。
         */
        fun setVoiceSessionDetails(active: Boolean, title: String, subtitle: String) {
            runningInstance?.setVoiceSessionDetails(active, title, subtitle)
        }
    }
}
