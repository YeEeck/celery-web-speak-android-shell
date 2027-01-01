package com.yeck.celerywebspeak.android.shell.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * celeryShell 桥接回调代际门控的高层行为测试。
 *
 * 用内存主线程队列驱动“桥接线程投递 -> 主线程执行”的顺序，验证页面重载/崩溃/
 * 销毁后旧页面已投递的回调不会重持保活锁，且新页面回调仍可正常执行。
 */
class CeleryShellBridgeCallbacksTest {

    @Test
    fun `posted callbacks run on the main queue before any reset`() {
        val queue = FakeQueue()
        val callbacks = CeleryShellBridgeCallbacks(queue)
        val events = mutableListOf<String>()

        callbacks.post { events += "voice" }
        assertEquals(emptyList<String>(), events)
        queue.runAll()

        assertEquals(listOf("voice"), events)
    }

    @Test
    fun `reset drops callbacks already queued by the old page`() {
        val queue = FakeQueue()
        val callbacks = CeleryShellBridgeCallbacks(queue)
        var calls = 0

        callbacks.post { calls++ }
        callbacks.reset()
        queue.runAll()

        assertEquals(0, calls)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `a stale callback that survives cancellation is still rejected by generation`() {
        val queue = FakeQueue(ignoreCancel = true)
        val callbacks = CeleryShellBridgeCallbacks(queue)
        var calls = 0

        callbacks.post { calls++ }
        callbacks.reset()
        queue.runAll()

        assertEquals(0, calls)
    }

    @Test
    fun `new callbacks posted after a reset are accepted`() {
        val queue = FakeQueue()
        val callbacks = CeleryShellBridgeCallbacks(queue)
        val events = mutableListOf<String>()

        callbacks.post { events += "old" }
        callbacks.reset()
        callbacks.post { events += "new" }
        queue.runAll()

        assertEquals(listOf("new"), events)
    }

    @Test
    fun `reset only invalidates callbacks queued before it`() {
        val queue = FakeQueue()
        val callbacks = CeleryShellBridgeCallbacks(queue)
        val events = mutableListOf<String>()

        callbacks.post { events += "old-voice" }
        callbacks.reset()
        callbacks.post { events += "new-voice" }
        callbacks.post { events += "new-open-settings" }
        queue.runAll()

        assertEquals(listOf("new-voice", "new-open-settings"), events)
    }

    @Test
    fun `release drops queued callbacks and permanently disables the bridge`() {
        val queue = FakeQueue()
        val callbacks = CeleryShellBridgeCallbacks(queue)
        var calls = 0

        callbacks.post { calls++ }
        callbacks.release()
        callbacks.post { calls++ }
        queue.runAll()

        assertEquals(0, calls)
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `release still rejects an already queued callback when cancellation is ignored`() {
        val queue = FakeQueue(ignoreCancel = true)
        val callbacks = CeleryShellBridgeCallbacks(queue)
        var calls = 0

        callbacks.post { calls++ }
        callbacks.release()
        queue.runAll()

        assertEquals(0, calls)
    }

    private class FakeQueue(
        private val ignoreCancel: Boolean = false
    ) : BridgeMainThreadQueue {
        val pending = mutableListOf<Pair<Any, () -> Unit>>()

        override fun post(token: Any, runnable: () -> Unit) {
            pending += token to runnable
        }

        override fun cancel(token: Any) {
            if (ignoreCancel) return
            pending.removeAll { (queuedToken, _) -> queuedToken === token }
        }

        fun runAll() {
            val tasks = pending.toList()
            pending.clear()
            tasks.forEach { (_, runnable) -> runnable() }
        }
    }
}
