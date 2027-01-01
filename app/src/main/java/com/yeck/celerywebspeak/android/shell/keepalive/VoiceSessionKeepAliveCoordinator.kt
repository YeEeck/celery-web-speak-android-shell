package com.yeck.celerywebspeak.android.shell.keepalive

/**
 * 语音会话强保活协调器(纯 Kotlin/JVM,不依赖 Android)。
 *
 * 两级保活的高层状态机:
 * - 基础层:没有语音会话,不持有任何锁、不激活媒体会话;
 * - 强保活层:语音会话活跃期间持有 WakeLock / WifiLock、激活 MediaSession
 *   并展示带标签的 MediaStyle 常驻通知。
 *
 * 调用方只需要知道两个入口:
 * - [voiceSessionChanged]: Web 端上报的语音会话状态。重复相同的
 *   (active, title, subtitle) 不产生任何资源操作;
 * - [reset]: 渲染进程丢失、页面重载/销毁、划掉任务、服务销毁等异常或
 *   退出路径的归位入口。它无条件释放锁并停用媒体会话,可重复调用,
 *   且不会(也无法)拉起服务。
 * - [shutdown]: 服务自身即将停止(划掉任务、主动退出、销毁)时的收尾:
 *   同样无条件释放,但不更新通知,由服务负责移除通知。
 */
internal class VoiceSessionKeepAliveCoordinator(
    private val resources: VoiceSessionKeepAliveResources
) {
    /** 当前强保活展示状态;null 表示处于基础层。 */
    private var activeState: ActiveVoiceState? = null

    fun voiceSessionChanged(
        active: Boolean,
        title: String,
        subtitle: String = DEFAULT_VOICE_SUBTITLE
    ) {
        if (!active) {
            // 基础层重复上报 active=false:幂等,不产生任何副作用。
            if (activeState != null) {
                leaveStrongKeepAlive()
            }
            return
        }

        val nextState = ActiveVoiceState(
            title = title.trim().ifEmpty { DEFAULT_VOICE_LABEL },
            subtitle = subtitle.trim().ifEmpty { DEFAULT_VOICE_SUBTITLE }
        )
        val currentState = activeState
        when {
            currentState == nextState -> Unit
            currentState == null -> enterStrongKeepAlive(nextState)
            else -> updateActiveState(nextState)
        }
    }

    fun reset() {
        val wasActive = activeState != null
        fallBackToBase(showBaseNotification = wasActive)
    }

    /**
     * 服务停止路径的收尾:释放全部强保活资源,但不更新通知。
     * 服务随后会 stopForeground(STOP_FOREGROUND_REMOVE)/stopSelf 移除通知,
     * 避免结束过程中再发一次基础通知。
     */
    fun shutdown() {
        activeState = null
        releaseResourcesBestEffort()
    }

    private fun enterStrongKeepAlive(state: ActiveVoiceState) {
        try {
            resources.acquireWakeLock()
            resources.acquireWifiLock()
            resources.activateMediaSession(state.title, state.subtitle)
            resources.showVoiceNotification(state.title, state.subtitle)
            activeState = state
        } catch (_: Exception) {
            // 获取/展示中途失败:回滚到基础层,不能留下半套锁或活跃媒体会话。
            fallBackToBase()
        }
    }

    private fun leaveStrongKeepAlive() {
        fallBackToBase()
    }

    /**
     * 归位到基础层:清除强保活状态、逐项释放已持有资源,并按需恢复常规通知。
     * reset() 在没有强保活时不需要重发基础通知,故由调用方决定 [showBaseNotification]。
     */
    private fun fallBackToBase(showBaseNotification: Boolean = true) {
        activeState = null
        releaseResourcesBestEffort()
        if (showBaseNotification) {
            runCatching { resources.showBaseNotification() }
        }
    }

    private fun updateActiveState(state: ActiveVoiceState) {
        try {
            resources.activateMediaSession(state.title, state.subtitle)
            resources.showVoiceNotification(state.title, state.subtitle)
            activeState = state
        } catch (_: Exception) {
            // 语音仍在进行:保留锁与旧状态,不因通知/元数据刷新失败而误判为掉线。
        }
    }

    /** 每个资源独立兜底,保证一个释放失败不会阻断其余资源的释放。 */
    private fun releaseResourcesBestEffort() {
        runCatching { resources.releaseWakeLock() }
        runCatching { resources.releaseWifiLock() }
        runCatching { resources.deactivateMediaSession() }
    }

    private data class ActiveVoiceState(
        val title: String,
        val subtitle: String
    )

    companion object {
        /** 标题为空(或仅空白)时的默认通知文案。 */
        const val DEFAULT_VOICE_LABEL = "语音通话中"

        /** 副标题为空(或仅空白)或来自旧版两参桥接时的默认通知文案。 */
        const val DEFAULT_VOICE_SUBTITLE = "正在语音中"
    }
}
