package com.yeck.celerywebspeak.android.shell.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.yeck.celerywebspeak.android.shell.MainActivity

/**
 * 常驻保活通知(ID 1 / 渠道 keepalive)的构造与更新。
 *
 * 基础层与强保活层共用这一条通知:基础层是低存在感普通通知,语音会话
 * 期间切换为纯状态展示的 MediaStyle 通知。渠道 ID 与通知 ID 和
 * RendererGoneNotifier 的掉线提醒(ID 2 / renderer_gone)刻意分开,
 * 互不覆盖。
 */
internal object KeepAliveNotifications {
    const val CHANNEL_ID = "keepalive"
    const val NOTIFICATION_ID = 1

    fun createChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "语音保活",
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** 基础层低存在感通知。 */
    fun base(context: Context): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("语音保活运行中")
            .setContentText("切到后台或息屏时保持语音连接")
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .build()

    /**
     * 语音会话期间的纯状态 MediaStyle 通知。只展示标签,不添加任何操作按钮;
     * 关联活跃的 MediaSessionCompat 以获得系统媒体会话豁免与锁屏展示。
     */
    fun voiceActive(
        context: Context,
        label: String,
        mediaSessionToken: MediaSessionCompat.Token
    ): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(label)
            .setContentText("语音保活运行中")
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setStyle(MediaStyle().setMediaSession(mediaSessionToken))
            .build()

    fun show(context: Context, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Android 13+ 未授予 POST_NOTIFICATIONS 时系统可能拒绝普通通知;
            // 这里不提前跳过:活跃媒体会话关联的 MediaStyle 通知属于豁免范围,
            // 由系统决定是否展示,拒绝权限也不影响前台服务继续运行。
        }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
