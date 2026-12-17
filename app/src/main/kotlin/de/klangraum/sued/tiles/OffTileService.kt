package de.klangraum.sued.tiles

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.AppViewModel
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.ui.UiHost
import de.klangraum.sued.ui.UiHostRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "0/10 · Aus S" quick-settings tile (WS5b).
 *
 * A single tap always calls [de.klangraum.sued.app.KlangraumActions.switchOff]
 * — never a toggle. OFF is idempotent in the controller. The label is constant
 * and never shows the current level.
 *
 * Honest state: the tile state and the state description reflect whether the
 * off action can reach a device and whether ambient sound is currently on.
 * The description is deliberately level-free (connection/simulator status,
 * plus an open restore when present) and is also exposed as the QS subtitle so
 * it is visible, not only available to accessibility services.
 *
 * Refresh: this is a non-active tile (no META_DATA_ACTIVE_TILE), so the system
 * binds it whenever QS is visible. onStartListening renders the current state
 * and every later AppViewModel emission calls updateTile(). The static
 * requestListeningState API is only honoured for active tiles and is therefore
 * intentionally not used here.
 */
class OffTileService : TileService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
    private var listeningJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val host = currentHost()
        listeningJob?.cancel()
        listeningJob = serviceScope.launch {
            host.uiState.collect { state -> render(state) }
        }
        render(host.uiState.value)
    }

    override fun onStopListening() {
        listeningJob?.cancel()
        listeningJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        currentHost().actions.switchOff()
    }

    private fun currentHost(): UiHost =
        UiHostRegistry.host ?: AppViewModel.getInstance(applicationContext)

    private fun render(state: AppUiState) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_off_label)
        tile.state = when {
            state.connection != ConnectionState.CONNECTED -> Tile.STATE_UNAVAILABLE
            state.intentLevel > 0 -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        val description = if (state.restoreOpen) {
            getString(R.string.confirm_restore_open)
        } else {
            connectionDescription(state)
        }
        tile.stateDescription = description
        tile.subtitle = description
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_off)
        tile.updateTile()
    }

    /** Non-level status: connection state, prefixed while the simulator is selected. */
    private fun connectionDescription(state: AppUiState): String {
        val status = getString(
            when (state.connection) {
                ConnectionState.NO_DEVICE -> R.string.status_no_device
                ConnectionState.NEEDS_PERMISSION -> R.string.status_needs_permission
                ConnectionState.CONNECTING -> R.string.status_connecting
                ConnectionState.CONNECTED -> R.string.status_connected
                ConnectionState.DISCONNECTED -> R.string.status_disconnected
                ConnectionState.OFFLINE -> R.string.status_offline
                ConnectionState.UNSUPPORTED -> R.string.status_unsupported
                ConnectionState.ERROR -> R.string.status_error
            },
        )
        return if (state.isSimulator) {
            getString(R.string.status_sim_prefix) + " · " + status
        } else {
            status
        }
    }

    override fun onDestroy() {
        listeningJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
