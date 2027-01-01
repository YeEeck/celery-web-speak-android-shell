package com.yeck.celerywebspeak.android.shell.keepalive

/**
 * 语音会话强保活的资源接缝。
 *
 * 协调器只通过这里触碰系统资源;Android 侧实现是
 * [AndroidVoiceSessionResources],JVM 单测使用内存假实现。
 * Android 实现须保证:
 * - 获取/释放均幂等,未持有时释放是安全的空操作;
 * - [activateMediaSession] 在已激活时只更新元数据,不重复创建会话;
 * - 两个通知方法只更新常驻保活通知(ID 1 / 渠道 keepalive),不碰掉线提醒。
 */
internal interface VoiceSessionKeepAliveResources {
    fun acquireWakeLock()

    fun releaseWakeLock()

    fun acquireWifiLock()

    fun releaseWifiLock()

    fun activateMediaSession(title: String, subtitle: String)

    fun deactivateMediaSession()

    fun showVoiceNotification(title: String, subtitle: String)

    fun showBaseNotification()
}
