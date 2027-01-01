package com.yeck.celerywebspeak.android.shell

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 渲染进程丢失时的后台掉线提醒。
 *
 * 使用独立于常驻保活服务的通知渠道与通知 ID,不会覆盖或取消常驻通知;
 * 通知可滑动清除,点击后返回 MainActivity。
 * Android 13+ 未授予通知权限时静默跳过,不影响 WebView 重建。
 */
object RendererGoneNotifier {
    // 与 KeepAliveService 的 "keepalive"/1 分开,保证两条通知互不覆盖。
    private const val CHANNEL_ID = "renderer_gone"
    private const val NOTIFICATION_ID = 2
    // 与常驻通知的 PendingIntent requestCode 0 分开,互不更新对方的附加信息。
    private const val REQUEST_CODE = 2

    fun show(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        NotificationManagerCompat.from(context).apply {
            createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "页面重载提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "WebView 渲染进程被系统回收时提醒"
                }
            )

            val contentIntent = PendingIntent.getActivity(
                context,
                REQUEST_CODE,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("语音连接已重载")
                .setContentText("页面已自动重新加载，请返回应用检查语音状态")
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setOngoing(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            notify(NOTIFICATION_ID, notification)
        }
    }

    /**
     * 清除掉线提醒(ID 2),可重复调用。
     * 只操作本通知,不触碰常驻保活通知(ID 1 / 渠道 keepalive)。
     * 清理按 best-effort 处理:通知权限被拒等情况下系统可能拒绝,不能阻断退出流程。
     */
    fun cancel(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (_: SecurityException) {
            // 清理失败不影响服务停止与应用退出。
        }
    }
}
