package dev.yashgarg.qbit

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupGateTest {
    @Test
    fun `waiters resume only after settings have loaded and been applied`() = runTest {
        val gate = StartupGate()
        val settings = CompletableDeferred<String>()
        var applied: String? = null
        val initializing = async {
            gate.initialize(load = { settings.await() }) {
                assertFalse(gate.ready.value)
                applied = it
            }
        }
        val waiter = async { gate.awaitReady() }
        runCurrent()
        assertFalse(gate.ready.value)
        assertFalse(waiter.isCompleted)

        settings.complete("saved")
        initializing.await()
        waiter.await()
        assertEquals("saved", applied)
        assertTrue(gate.ready.value)
    }

    @Test
    fun `failed startup never releases waiters`() = runTest {
        val gate = StartupGate()
        try {
            gate.initialize(load = { "saved" }) { error("cannot apply settings") }
            fail("Initialization should fail")
        } catch (_: IllegalStateException) {
            // Initialization failure must remain visible to the caller.
        }
        assertFalse(gate.ready.value)
    }
}
