package com.yeck.celerywebspeak.android.shell.keepalive

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat

/**
 * [VoiceSessionKeepAliveResources] 的 Android 适配器。
 *
 * 只做薄薄一层系统调用:PARTIAL_WAKE_LOCK、WifiLock、MediaSessionCompat
 * 与常驻通知。是否该持有这些资源由 [VoiceSessionKeepAliveCoordinator] 决定;
 * 各方法自身幂等,便于协调器在异常/退出路径上无条件归位。
 */
internal class AndroidVoiceSessionResources(
    context: Context
) : VoiceSessionKeepAliveResources {
    private val appContext = context.applicationContext

    // 非引用计数:重复 acquire 不会叠加,一次 release 即彻底释放。
    private val wakeLock: PowerManager.WakeLock =
        (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            .apply { setReferenceCounted(false) }

    private val wifiLock: WifiManager.WifiLock =
        (appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(wifiLockMode(), WIFI_LOCK_TAG)
            .apply { setReferenceCounted(false) }

    // 仅用于状态展示:不注册 Callback、不请求音频焦点,不打断音乐/视频混播。
    private val mediaSession = MediaSessionCompat(appContext, MEDIA_SESSION_TAG)

    // 当前常驻通知内容,供 Service.startForeground 使用(重复 onStartCommand 时不降级)。
    private var currentNotification: Notification = KeepAliveNotifications.base(appContext)

    fun foregroundNotification(): Notification = currentNotification

    // 语音会话时长不可预知,不使用超时;所有异常/退出路径由协调器无条件释放。
    @SuppressLint("WakelockTimeout")
    override fun acquireWakeLock() {
        if (!wakeLock.isHeld) wakeLock.acquire()
    }

    override fun releaseWakeLock() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    override fun acquireWifiLock() {
        if (!wifiLock.isHeld) wifiLock.acquire()
    }

    override fun releaseWifiLock() {
        if (wifiLock.isHeld) wifiLock.release()
    }

    override fun activateMediaSession(title: String, subtitle: String) {
        val artwork = KeepAliveNotifications.artworkBitmap(appContext)
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
            // 声明不定长实时流,供支持的系统/ROM 隐藏无意义的 00:00 进度条。
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1L)
        if (artwork != null) {
            metadataBuilder
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
        }
        mediaSession.setMetadata(metadataBuilder.build())
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(
                    PlaybackStateCompat.STATE_PLAYING,
                    PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
                    1f
                )
                .build()
        )
        mediaSession.setActive(true)
    }

    override fun deactivateMediaSession() {
        if (mediaSession.isActive) {
            mediaSession.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(
                        PlaybackStateCompat.STATE_NONE,
                        PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
                        0f
                    )
                    .build()
            )
            mediaSession.setActive(false)
        }
    }

    override fun showVoiceNotification(title: String, subtitle: String) {
        val notification = KeepAliveNotifications.voiceActive(
            appContext,
            title,
            subtitle,
            mediaSession.sessionToken
        )
        currentNotification = notification
        KeepAliveNotifications.show(appContext, notification)
    }

    override fun showBaseNotification() {
        val notification = KeepAliveNotifications.base(appContext)
        currentNotification = notification
        KeepAliveNotifications.show(appContext, notification)
    }

    /** 服务销毁时释放 MediaSessionCompat 持有的系统连接。 */
    fun release() {
        mediaSession.release()
    }

    // HIGH_PERF 在 API 29 被标记弃用,但 API 26-28 仍必须使用它。
    @Suppress("DEPRECATION")
    private fun wifiLockMode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // API 29+ 低延迟;API 26-28 只能降级为 HIGH_PERF。
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }

    private companion object {
        const val WAKE_LOCK_TAG = "celery:voice"
        const val WIFI_LOCK_TAG = "celery:voice"
        const val MEDIA_SESSION_TAG = "celery-voice"
    }
}
