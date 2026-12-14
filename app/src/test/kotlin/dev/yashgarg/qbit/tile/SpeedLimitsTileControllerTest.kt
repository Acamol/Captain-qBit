package dev.yashgarg.qbit.tile

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeedLimitsTileControllerTest {
    private val first = TileServer(1, "First")
    private val second = TileServer(2, "Second")

    @Test
    fun `reads and toggles the server mode and follows external changes`() = runTest {
        val servers = MutableStateFlow<TileServer?>(first)
        val connection = FakeConnection()
        val controller =
            SpeedLimitsTileController(backgroundScope, servers, { connection }, { throw it }, 100)
        runCurrent()
        assertEquals(SpeedLimitsTileState.Available(first, false), controller.state.value)

        controller.toggle()
        controller.toggle()
        runCurrent()
        assertEquals(1, connection.toggles)
        assertEquals(SpeedLimitsTileState.Available(first, true), controller.state.value)

        connection.enabled = false
        advanceTimeBy(100)
        runCurrent()
        assertEquals(SpeedLimitsTileState.Available(first, false), controller.state.value)
    }

    @Test
    fun `switching servers closes the old connection and targets the new one`() = runTest {
        val servers = MutableStateFlow<TileServer?>(first)
        val firstConnection = FakeConnection()
        val secondConnection = FakeConnection(enabled = true)
        val controller =
            SpeedLimitsTileController(
                backgroundScope,
                servers,
                { if (it == first) firstConnection else secondConnection },
                { throw it },
                100,
            )
        runCurrent()
        servers.value = second
        runCurrent()
        assertTrue(firstConnection.closed)
        assertEquals(SpeedLimitsTileState.Available(second, true), controller.state.value)
        controller.toggle()
        runCurrent()
        assertEquals(0, firstConnection.toggles)
        assertEquals(1, secondConnection.toggles)
        servers.value = null
        runCurrent()
        assertTrue(secondConnection.closed)
        assertEquals(SpeedLimitsTileState.NoServer, controller.state.value)
    }

    @Test
    fun `failed toggle is not retried and state is refreshed after reconnect`() = runTest {
        val servers = MutableStateFlow<TileServer?>(first)
        val connection = FakeConnection()
        val errors = mutableListOf<Exception>()
        val controller =
            SpeedLimitsTileController(backgroundScope, servers, { connection }, errors::add, 100)
        runCurrent()
        connection.failToggle = true
        controller.toggle()
        runCurrent()
        assertEquals(SpeedLimitsTileState.Offline(first), controller.state.value)
        assertEquals(1, connection.toggles)
        assertEquals(1, errors.size)
        controller.toggle()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, connection.toggles)
        assertEquals(SpeedLimitsTileState.Available(first, false), controller.state.value)
        assertFalse(connection.enabled)
    }

    private class FakeConnection(var enabled: Boolean = false) : SpeedLimitsConnection {
        var closed = false
        var failToggle = false
        var toggles = 0

        override suspend fun readMode(): Boolean = enabled

        override suspend fun toggle() {
            toggles++
            if (failToggle) error("Toggle failed")
            enabled = !enabled
        }

        override fun close() {
            closed = true
        }
    }
}
