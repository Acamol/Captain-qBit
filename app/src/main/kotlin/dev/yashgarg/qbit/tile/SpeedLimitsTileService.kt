package dev.yashgarg.qbit.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.datastore.core.DataStore
import dagger.hilt.android.AndroidEntryPoint
import dev.yashgarg.qbit.QbitApplication
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.data.daos.ConfigDao
import dev.yashgarg.qbit.data.manager.ClientManager
import dev.yashgarg.qbit.data.models.AppPreferences
import dev.yashgarg.qbit.data.models.activeServer
import dev.yashgarg.qbit.utils.LocalizedContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import qbittorrent.getSpeedLimitsMode
import qbittorrent.toggleSpeedLimitsMode

@AndroidEntryPoint
class SpeedLimitsTileService : TileService() {
    @Inject lateinit var clientManager: ClientManager
    @Inject lateinit var configDao: ConfigDao
    @Inject lateinit var prefsStore: DataStore<AppPreferences>

    private var listeningScope: CoroutineScope? = null
    private var controller: SpeedLimitsTileController? = null

    override fun onStartListening() {
        super.onStartListening()
        listeningScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listeningScope = scope
        scope.launch {
            (application as QbitApplication).startup.awaitReady()
            val servers =
                combine(configDao.getConfigs(), prefsStore.data) { configs, prefs ->
                        configs.activeServer(prefs.activeServerId)
                    }
                    .distinctUntilChanged()
            val tileController =
                SpeedLimitsTileController(
                    scope = scope,
                    servers =
                        servers.map { config ->
                            config?.let { TileServer(it.configId, it.serverName) }
                        },
                    connect = { server ->
                        val client =
                            clientManager.createClientForServer(server.id)
                                ?: error("Selected server is no longer available")
                        object : SpeedLimitsConnection {
                            override suspend fun readMode(): Boolean =
                                when (val mode = client.getSpeedLimitsMode()) {
                                    0 -> false
                                    1 -> true
                                    else -> error("Invalid speed limits mode: $mode")
                                }

                            override suspend fun toggle() = client.toggleSpeedLimitsMode()

                            override fun close() = client.close()
                        }
                    },
                    onError = { Log.w(TAG, "Failed to update speed limits tile", it) },
                )
            controller = tileController
            tileController.state.collect(::render)
        }
    }

    override fun onClick() {
        super.onClick()
        controller?.toggle()
    }

    override fun onStopListening() {
        controller = null
        listeningScope?.cancel()
        listeningScope = null
        super.onStopListening()
    }

    override fun onDestroy() {
        controller = null
        listeningScope?.cancel()
        listeningScope = null
        super.onDestroy()
    }

    private fun render(state: SpeedLimitsTileState) {
        val tile = qsTile ?: return
        val context = LocalizedContext.of(this)
        val tileName = context.getString(CommonR.string.alternate_speed_limits_label)
        tile.state =
            when (state) {
                is SpeedLimitsTileState.Available ->
                    if (state.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                else -> Tile.STATE_UNAVAILABLE
            }
        val status =
            when (state) {
                SpeedLimitsTileState.NoServer -> context.getString(CommonR.string.widget_no_server)
                is SpeedLimitsTileState.Loading ->
                    context.getString(CommonR.string.loading_ellipsis)
                is SpeedLimitsTileState.Offline ->
                    context.getString(CommonR.string.status_server_offline)
                is SpeedLimitsTileState.Available ->
                    context.getString(
                        if (state.enabled) CommonR.string.quick_settings_speed_limits_on
                        else CommonR.string.quick_settings_speed_limits_off,
                    )
            }
        val server =
            when (state) {
                SpeedLimitsTileState.NoServer -> null
                is SpeedLimitsTileState.Loading -> state.server.name
                is SpeedLimitsTileState.Offline -> state.server.name
                is SpeedLimitsTileState.Available -> state.server.name
            }
        tile.label = server?.takeIf { it.isNotBlank() } ?: tileName
        tile.contentDescription = listOfNotNull(tileName, server, status).joinToString(", ")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = status
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = status
        }
        tile.updateTile()
    }

    private companion object {
        const val TAG = "SpeedLimitsTile"
    }
}
