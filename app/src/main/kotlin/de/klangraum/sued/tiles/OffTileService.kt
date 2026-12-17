package de.klangraum.sued.tiles

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.klangraum.sued.R
import de.klangraum.sued.app.AppViewModel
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
            host.uiState.collect { render() }
        }
        render()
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

    private fun render() {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_off_label)
        tile.state = Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_off)
        tile.updateTile()
    }

    override fun onDestroy() {
        listeningJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}