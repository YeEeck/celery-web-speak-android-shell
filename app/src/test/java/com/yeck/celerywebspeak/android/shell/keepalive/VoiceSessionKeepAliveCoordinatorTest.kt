package com.yeck.celerywebspeak.android.shell.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话强保活协调器的高层接缝测试。
 *
 * 只在资源接缝([VoiceSessionKeepAliveResources])上观察协调器发出的动作,
 * 不模拟 Doze、LMKD、MediaSession 系统行为等 Android OS 行为。
 * 渲染进程丢失、页面重载/销毁在壳端走 [VoiceSessionKeepAliveCoordinator.reset];
 * 划掉任务、主动退出、服务销毁走 [VoiceSessionKeepAliveCoordinator.shutdown]。
 * 两条归位路径都必须无条件释放全部锁并停用媒体会话。
 */
class VoiceSessionKeepAliveCoordinatorTest {

    @Test
    fun `no voice event stays at base layer without locks or media session`() {
        val f = Fixture()

        assertFalse(f.resources.wakeLockHeld)
        assertFalse(f.resources.wifiLockHeld)
        assertFalse(f.resources.mediaSessionActive)
        assertEquals(NotificationState.Base, f.resources.notification)
        assertEquals(emptyList<String>(), f.resources.calls)
    }

    @Test
    fun `entering voice holds both locks, activates media session and shows title and subtitle`() {
        val f = Fixture()

        f.enter("大厅", "测试服 · 正在语音频道中")

        assertTrue(f.resources.wakeLockHeld)
        assertTrue(f.resources.wifiLockHeld)
        assertTrue(f.resources.mediaSessionActive)
        assertEquals("大厅", f.resources.mediaSessionTitle)
        assertEquals("测试服 · 正在语音频道中", f.resources.mediaSessionSubtitle)
        assertEquals(
            NotificationState.Voice("大厅", "测试服 · 正在语音频道中"),
            f.resources.notification
        )
    }

    @Test
    fun `two-arg legacy voice event defaults subtitle to 正在语音中`() {
        val f = Fixture()

        f.enterLegacy("语音频道")

        assertEquals("语音频道", f.resources.mediaSessionTitle)
        assertEquals("正在语音中", f.resources.mediaSessionSubtitle)
        assertEquals(NotificationState.Voice("语音频道", "正在语音中"), f.resources.notification)
    }

    @Test
    fun `leaving voice releases the acquired locks, deactivates media session and restores base notification`() {
        val f = Fixture()
        f.enter("语音频道", "测试服 · 正在语音频道中")

        f.leave()

        assertBaseLayer(f.resources)
        assertEquals(1, f.resources.calls.count { it == "acquireWakeLock" })
        assertEquals(1, f.resources.calls.count { it == "releaseWakeLock" })
        assertEquals(1, f.resources.calls.count { it == "acquireWifiLock" })
        assertEquals(1, f.resources.calls.count { it == "releaseWifiLock" })
        assertEquals(1, f.resources.calls.count { it == "deactivateMediaSession" })
    }

    @Test
    fun `repeated identical voice events are idempotent`() {
        val f = Fixture()
        f.enter("大厅", "测试服 · 正在语音频道中")
        val callsAfterEnter = f.resources.calls.toList()

        f.enter("大厅", "测试服 · 正在语音频道中")

        assertEquals(callsAfterEnter, f.resources.calls)
        assertTrue(f.resources.wakeLockHeld)

        f.leave()
        val callsAfterLeave = f.resources.calls.toList()
        f.leave()
        f.leave()

        assertEquals(callsAfterLeave, f.resources.calls)
        assertBaseLayer(f.resources)
    }

    @Test
    fun `empty or blank title falls back to 语音通话中 and empty or blank subtitle falls back to 正在语音中`() {
        listOf("", "   ").forEach { blank ->
            val f = Fixture()

            f.enter(blank, blank)

            assertEquals("语音通话中", f.resources.mediaSessionTitle)
            assertEquals("正在语音中", f.resources.mediaSessionSubtitle)
            assertEquals(NotificationState.Voice("语音通话中", "正在语音中"), f.resources.notification)
        }
    }

    @Test
    fun `changing the title while active only refreshes copy and keeps lock ownership`() {
        val f = Fixture()
        f.enter("频道A", "测试服 · 正在语音频道中")

        f.enter("频道B", "测试服 · 正在语音频道中")

        assertTrue(f.resources.wakeLockHeld)
        assertTrue(f.resources.wifiLockHeld)
        assertTrue(f.resources.mediaSessionActive)
        assertEquals("频道B", f.resources.mediaSessionTitle)
        assertEquals("测试服 · 正在语音频道中", f.resources.mediaSessionSubtitle)
        assertEquals(NotificationState.Voice("频道B", "测试服 · 正在语音频道中"), f.resources.notification)
        assertEquals(1, f.resources.calls.count { it == "acquireWakeLock" })
        assertEquals(1, f.resources.calls.count { it == "acquireWifiLock" })
        assertTrue(f.resources.calls.none { it.startsWith("release") })
    }

    @Test
    fun `changing only the subtitle while active refreshes copy without re-acquiring locks`() {
        val f = Fixture()
        f.enter("大厅", "测试服 · 正在连接语音频道")
        val callsBefore = f.resources.calls.toList()

        f.enter("大厅", "测试服 · 正在语音频道中")

        assertEquals(
            callsBefore + listOf(
                "activateMediaSession:大厅|测试服 · 正在语音频道中",
                "showVoiceNotification:大厅|测试服 · 正在语音频道中"
            ),
            f.resources.calls
        )
        assertEquals("大厅", f.resources.mediaSessionTitle)
        assertEquals("测试服 · 正在语音频道中", f.resources.mediaSessionSubtitle)
        assertEquals(NotificationState.Voice("大厅", "测试服 · 正在语音频道中"), f.resources.notification)
        assertEquals(1, f.resources.calls.count { it == "acquireWakeLock" })
        assertEquals(1, f.resources.calls.count { it == "acquireWifiLock" })
        assertTrue(f.resources.calls.none { it.startsWith("release") })
    }

    @Test
    fun `clearing title or subtitle while active falls back to defaults without releasing locks`() {
        val f = Fixture()
        f.enter("频道A", "测试服 · 正在语音频道中")

        f.enter("", "   ")

        assertTrue(f.resources.wakeLockHeld)
        assertTrue(f.resources.wifiLockHeld)
        assertEquals(NotificationState.Voice("语音通话中", "正在语音中"), f.resources.notification)
        assertEquals("语音通话中", f.resources.mediaSessionTitle)
        assertEquals("正在语音中", f.resources.mediaSessionSubtitle)
    }

    @Test
    fun `reset on renderer gone or page reload or destroy restores base layer without lock leak`() {
        listOf("renderProcessGone", "webViewTopLevelReloadOrDestroy").forEach { path ->
            val f = Fixture()
            f.enter("语音频道", "测试服 · 正在语音频道中")

            f.coordinator.reset()

            assertBaseLayer(f.resources, path)
            val acquireCountAfterFirstReset = f.resources.calls.count { it.startsWith("acquire") }
            f.coordinator.reset()
            assertBaseLayer(f.resources, path)
            assertEquals(
                path,
                acquireCountAfterFirstReset,
                f.resources.calls.count { it.startsWith("acquire") }
            )
        }
    }

    @Test
    fun `shutdown on task removal, exit or service destroy releases locks without touching notification`() {
        listOf(
            "taskRemoved",
            "activeExit",
            "serviceDestroyed",
            "noTaskServiceRevive"
        ).forEach { path ->
            val f = Fixture()
            f.enter("语音频道", "测试服 · 正在语音频道中")

            f.coordinator.shutdown()

            assertLocksReleasedAndMediaInactive(f.resources, path)
            // 结束过程中不再发基础通知:通知由服务 stopForeground/stopSelf 移除。
            assertTrue(path, f.resources.notification is NotificationState.Voice)
            assertTrue(path, f.resources.calls.none { it == "showBaseNotification" })
            val acquireCountAfterFirstShutdown = f.resources.calls.count { it.startsWith("acquire") }
            f.coordinator.shutdown()
            assertLocksReleasedAndMediaInactive(f.resources, path)
            assertEquals(
                path,
                acquireCountAfterFirstShutdown,
                f.resources.calls.count { it.startsWith("acquire") }
            )
        }
    }

    @Test
    fun `reset and shutdown without any voice event never acquire locks or switch notification`() {
        val f = Fixture()

        f.coordinator.reset()
        f.coordinator.shutdown()

        assertLocksReleasedAndMediaInactive(f.resources)
        assertTrue(f.resources.calls.none { it.startsWith("acquire") })
        assertTrue(f.resources.calls.none { it == "showBaseNotification" })
    }

    @Test
    fun `failure while entering voice rolls back every acquired resource`() {
        val failurePoints = listOf(
            "acquireWakeLock",
            "acquireWifiLock",
            "activateMediaSession",
            "showVoiceNotification"
        )
        failurePoints.forEach { failurePoint ->
            val f = Fixture()
            f.resources.failOn = failurePoint

            f.enter("语音频道", "测试服 · 正在语音频道中")

            assertBaseLayer(f.resources, failurePoint)
        }
    }

    @Test
    fun `voice can be entered again after a failed entry`() {
        val f = Fixture()
        f.resources.failOn = "activateMediaSession"
        f.enter("语音频道", "测试服 · 正在语音频道中")
        assertBaseLayer(f.resources)

        f.resources.failOn = null
        f.enter("语音频道", "测试服 · 正在语音频道中")

        assertTrue(f.resources.wakeLockHeld)
        assertTrue(f.resources.wifiLockHeld)
        assertTrue(f.resources.mediaSessionActive)
        assertEquals(NotificationState.Voice("语音频道", "测试服 · 正在语音频道中"), f.resources.notification)
    }

    private fun assertBaseLayer(resources: FakeResources, message: String? = null) {
        assertLocksReleasedAndMediaInactive(resources, message)
        assertEquals(
            prefix(message) + "base notification must be restored",
            NotificationState.Base,
            resources.notification
        )
    }

    private fun assertLocksReleasedAndMediaInactive(resources: FakeResources, message: String? = null) {
        val contextPrefix = prefix(message)
        assertFalse(contextPrefix + "wake lock must be released", resources.wakeLockHeld)
        assertFalse(contextPrefix + "wifi lock must be released", resources.wifiLockHeld)
        assertFalse(contextPrefix + "media session must be inactive", resources.mediaSessionActive)
    }

    private fun prefix(message: String?): String =
        if (message == null) "" else "$message: "

    private class Fixture {
        val resources = FakeResources()
        val coordinator = VoiceSessionKeepAliveCoordinator(resources)

        fun enter(title: String, subtitle: String) {
            coordinator.voiceSessionChanged(true, title, subtitle)
        }

        fun enterLegacy(label: String) {
            coordinator.voiceSessionChanged(true, label)
        }

        fun leave() {
            coordinator.voiceSessionChanged(false, "", "")
        }
    }

    /**
     * 资源接缝的内存假实现:只记录协调器要求的动作与结果,不模拟任何
     * Android 系统机制。初始状态对应服务已启动、处于基础层。
     */
    private class FakeResources : VoiceSessionKeepAliveResources {
        var wakeLockHeld = false
            private set
        var wifiLockHeld = false
            private set
        var mediaSessionActive = false
            private set
        var mediaSessionTitle: String? = null
            private set
        var mediaSessionSubtitle: String? = null
            private set
        var notification: NotificationState = NotificationState.Base
            private set

        val calls = mutableListOf<String>()

        /** 让指定动作抛异常,用来验证进入失败时不会泄漏已获取的资源。 */
        var failOn: String? = null

        override fun acquireWakeLock() {
            record("acquireWakeLock")
            maybeFail("acquireWakeLock")
            wakeLockHeld = true
        }

        override fun releaseWakeLock() {
            record("releaseWakeLock")
            wakeLockHeld = false
        }

        override fun acquireWifiLock() {
            record("acquireWifiLock")
            maybeFail("acquireWifiLock")
            wifiLockHeld = true
        }

        override fun releaseWifiLock() {
            record("releaseWifiLock")
            wifiLockHeld = false
        }

        override fun activateMediaSession(title: String, subtitle: String) {
            record("activateMediaSession:$title|$subtitle")
            maybeFail("activateMediaSession")
            mediaSessionActive = true
            mediaSessionTitle = title
            mediaSessionSubtitle = subtitle
        }

        override fun deactivateMediaSession() {
            record("deactivateMediaSession")
            mediaSessionActive = false
            mediaSessionTitle = null
            mediaSessionSubtitle = null
        }

        override fun showVoiceNotification(title: String, subtitle: String) {
            record("showVoiceNotification:$title|$subtitle")
            maybeFail("showVoiceNotification")
            notification = NotificationState.Voice(title, subtitle)
        }

        override fun showBaseNotification() {
            record("showBaseNotification")
            notification = NotificationState.Base
        }

        private fun record(action: String) {
            calls += action
        }

        private fun maybeFail(action: String) {
            if (failOn == action) throw IllegalStateException("$action failed")
        }
    }

    private sealed interface NotificationState {
        data object Base : NotificationState
        data class Voice(val title: String, val subtitle: String) : NotificationState
    }
}
