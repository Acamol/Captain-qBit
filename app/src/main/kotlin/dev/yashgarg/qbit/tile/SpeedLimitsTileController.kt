package dev.yashgarg.qbit.tile

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal interface SpeedLimitsConnection {
    suspend fun readMode(): Boolean

    suspend fun toggle()

    fun close()
}

internal data class TileServer(val id: Int, val name: String)

internal sealed interface SpeedLimitsTileState {
    data object NoServer : SpeedLimitsTileState

    data class Loading(val server: TileServer) : SpeedLimitsTileState

    data class Available(val server: TileServer, val enabled: Boolean) : SpeedLimitsTileState

    data class Offline(val server: TileServer) : SpeedLimitsTileState
}

internal class SpeedLimitsTileController(
    private val scope: CoroutineScope,
    servers: Flow<TileServer?>,
    private val connect: suspend (TileServer) -> SpeedLimitsConnection,
    private val onError: (Exception) -> Unit,
    private val refreshIntervalMs: Long = 10_000,
) {
    private val _state = MutableStateFlow<SpeedLimitsTileState>(SpeedLimitsTileState.NoServer)
    val state: StateFlow<SpeedLimitsTileState> = _state.asStateFlow()
    private var actions: Channel<Unit>? = null

    init {
        scope.launch {
            servers.collectLatest { server ->
                if (server == null) {
                    _state.value = SpeedLimitsTileState.NoServer
                } else {
                    followServer(server)
                }
            }
        }
    }

    fun toggle() {
        val current = _state.value as? SpeedLimitsTileState.Available ?: return
        val channel = actions ?: return
        if (channel.trySend(Unit).isSuccess) {
            _state.value = SpeedLimitsTileState.Loading(current.server)
        }
    }

    private suspend fun followServer(server: TileServer) {
        val channel = Channel<Unit>(capacity = 1)
        actions = channel
        _state.value = SpeedLimitsTileState.Loading(server)
        try {
            while (true) {
                var connection: SpeedLimitsConnection? = null
                try {
                    connection = connect(server)
                    while (true) {
                        _state.value = SpeedLimitsTileState.Available(server, connection.readMode())
                        val action = withTimeoutOrNull(refreshIntervalMs) { channel.receive() }
                        if (action != null) connection.toggle()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                    while (channel.tryReceive().isSuccess) Unit
                    _state.value = SpeedLimitsTileState.Offline(server)
                } finally {
                    connection?.close()
                }
                delay(refreshIntervalMs)
            }
        } finally {
            channel.close()
            if (actions === channel) actions = null
        }
    }
}
