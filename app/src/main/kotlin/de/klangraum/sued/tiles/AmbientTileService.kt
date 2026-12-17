package de.klangraum.sued.tiles

import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.InsetDrawable
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.TypedValue
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.AppViewModel
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.ui.UiHost
import de.klangraum.sued.ui.UiHostRegistry
import de.klangraum.sued.ui.dialog.AmbientDialogContent
import de.klangraum.sued.ui.theme.DarkColors
import de.klangraum.sued.ui.theme.LightColors
import de.klangraum.sued.ui.theme.KlangraumTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** A dialog-scoped, real [ViewModelStoreOwner]; cleared when the dialog goes away. */
private class DialogViewModelStoreOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore = ViewModelStore()
}

/**
 * "Umgebung S" quick-settings tile (WS5b).
 *
 * - onStartListening synchronizes from the process-wide AppViewModel, so the
 *   tile works after process start without MainActivity.
 * - Unlocked tap opens the WS5a [AmbientDialogContent] in a dialog; locked tap
 *   does nothing (no dialog, no activation).
 * - onStopListening cancels the state collector.
 *
 * Lifecycle fix: the dialog is an [androidx.activity.ComponentDialog], not a
 * plain [android.app.Dialog]. ComponentDialog owns a real dialog-scoped
 * LifecycleRegistry (ON_CREATE/ON_RESUME/ON_DESTROY driven by the actual
 * dialog window) and installs the ViewTree lifecycle + saved-state owners that
 * Compose requires on the decor view. It does not install a
 * ViewModelStoreOwner, so a real [ViewModelStore] owned by this dialog is set
 * on the decor view as well. No fake lifecycle is involved.
 *
 * Refresh: this is a non-active tile (no META_DATA_ACTIVE_TILE), so the system
 * binds it whenever QS is visible. onStartListening renders the current state
 * and every later AppViewModel emission calls updateTile(). The static
 * requestListeningState API is only honoured for active tiles and is therefore
 * intentionally not used here.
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

    /**
     * Re-colours the dialog window background to the Compose theme's surface colour, keeping the
     * theme drawable's insets and `?android:attr.dialogCornerRadius`. The XML theme is light-only
     * (no night variant), so in night mode the window background would otherwise show as a light
     * hairline around the content's dark Surface. No-op where the theme defines no corner radius.
     */
    private fun matchWindowBackgroundToTheme(dialog: Dialog) {
        val window = dialog.window ?: return
        val radiusValue = TypedValue()
        if (!theme.resolveAttribute(android.R.attr.dialogCornerRadius, radiusValue, true)) return
        val padding = Rect()
        window.decorView.background?.getPadding(padding)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val shape = GradientDrawable().apply {
            cornerRadius = TypedValue.complexToDimension(radiusValue.data, resources.displayMetrics)
            setColor((if (night) DarkColors.surface else LightColors.surface).toArgb())
        }
        window.setBackgroundDrawable(
            InsetDrawable(shape, padding.left, padding.top, padding.right, padding.bottom),
        )
    }

    private fun createDialog(host: UiHost): Dialog {
        val dialog = ComponentDialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val viewModelStoreOwner = DialogViewModelStoreOwner()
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
        // ComponentDialog.setContentView installs the real lifecycle and
        // saved-state owners on the decor view; add the ViewModelStore owner.
        dialog.setContentView(composeView)
        matchWindowBackgroundToTheme(dialog)
        dialog.window?.decorView?.let { decorView ->
            decorView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)
        }
        dialog.setOnDismissListener {
            composeView.disposeComposition()
            viewModelStoreOwner.viewModelStore.clear()
        }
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
