package com.yeck.celerywebspeak.android.shell

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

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
 */
class KeepAliveService : Service() {

    override fun onCreate() {
        super.onCreate()
        runningInstance = this
        createChannel()
    }

    override fun onDestroy() {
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
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * 语音会话强保活状态归位入口:渲染进程丢失、WebView 顶层页面重载或销毁时调用。
     * 阶段一只有基础常驻层,这里暂为空实现;Ticket 02 会在这里释放 WakeLock / WifiLock、
     * 停用 MediaSession 并将通知恢复为常规轻提示。实现必须幂等。
     */
    private fun resetVoiceSessionState() {
        // Ticket 02:释放强保活资源。
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // 类型参数用本地常量(值镜像 ServiceInfo.FOREGROUND_SERVICE_TYPE_*),
    // lint 无法识别为合法 IntDef 值,此处有意压制。
    @SuppressLint("WrongConstant")
    private fun startAsForeground() {
        val notification = buildNotification()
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

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "语音保活",
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("语音保活运行中")
            .setContentText("切到后台或息屏时保持语音连接")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "keepalive"
        private const val NOTIFICATION_ID = 1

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
    }
}
