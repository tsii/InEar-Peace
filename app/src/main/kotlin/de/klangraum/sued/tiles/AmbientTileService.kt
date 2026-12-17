package de.klangraum.sued.tiles

import android.app.Dialog
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Window
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.AppViewModel
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.ui.UiHost
import de.klangraum.sued.ui.UiHostRegistry
import de.klangraum.sued.ui.dialog.AmbientDialogContent
import de.klangraum.sued.ui.theme.KlangraumTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Umgebung S" quick-settings tile (WS5b).
 *
 * - onStartListening synchronizes from the process-wide AppViewModel, so the
 *   tile works after process start without MainActivity.
 * - Unlocked tap opens the WS5a [AmbientDialogContent] in a dialog; locked tap
 *   does nothing (no dialog, no activation).
 * - onStopListening cancels the state collector.
 */
class AmbientTileService : TileService() {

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
        if (isLocked) return
        showDialog(createDialog(currentHost()))
    }

    private fun currentHost(): UiHost =
        UiHostRegistry.host ?: AppViewModel.getInstance(applicationContext)

    private fun createDialog(host: UiHost): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val state by host.uiState.collectAsState()
                KlangraumTheme {
                    AmbientDialogContent(
                        state = state,
                        actions = host.actions,
                        onDismiss = { dialog.dismiss() },
                    )
                }
            }
        }
        dialog.setContentView(composeView)
        dialog.setOnDismissListener { composeView.disposeComposition() }
        return dialog
    }

    private fun render(state: AppUiState) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_ambient_label)
        tile.state = if (
            state.connection == ConnectionState.CONNECTED &&
            state.intentLevel > 0
        ) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_ambient)
        tile.updateTile()
    }

    override fun onDestroy() {
        listeningJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}