package de.klangraum.sued.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import de.klangraum.sued.R
import de.klangraum.sued.tiles.AmbientTileService
import de.klangraum.sued.tiles.OffTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Process entry point (WS5b).
 *
 * - Installs the single AppViewModel as WS5a's [de.klangraum.sued.ui.UiHost]
 *   before the first activity exists (MainActivity and both tiles share it).
 * - Owns the runtime permission launcher. The view model only emits a
 *   [PermissionRequest] after a conscious action with a concrete cause; this
 *   class shows the system prompt and returns the result to the view model.
 *   It never prompts on its own.
 */
class KlangraumApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val permissionLaunchers =
        mutableMapOf<ComponentActivity, ActivityResultLauncher<String>>()

    @Volatile
    private var resumedActivity: ComponentActivity? = null

    /** True while a two-tile system add request is in flight (one at a time). */
    @Volatile
    private var tileAddInFlight = false

    private val lifecycleCallbacks = object : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            val component = activity as? ComponentActivity ?: return
            val launcher = component.registerForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                AppViewModel.getInstance(this@KlangraumApplication)
                    .onPermissionResult(granted)
            }
            permissionLaunchers[component] = launcher
        }

        override fun onActivityResumed(activity: Activity) {
            if (activity is ComponentActivity && permissionLaunchers.containsKey(activity)) {
                resumedActivity = activity
            }
        }

        override fun onActivityPaused(activity: Activity) {
            if (resumedActivity === activity) resumedActivity = null
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity is ComponentActivity) {
                permissionLaunchers.remove(activity)?.unregister()
                if (resumedActivity === activity) resumedActivity = null
            }
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        val viewModel = AppViewModel.getInstance(this)
        // WS4 live path: install the real BLE/GATT Bose adapter (bonded devices only;
        // harmless on devices without suitable targets — the registry surfaces a
        // concrete cause, never a fallback to the simulator).
        SessionBus.getInstance(this).devicePortSource =
            de.klangraum.sued.device.adapter.BoseAdapterFactory(applicationContext)
        registerActivityLifecycleCallbacks(lifecycleCallbacks)
        installTileAddLauncher()
        appScope.launch {
            viewModel.permissionRequests.collect { request ->
                val activity = resumedActivity ?: return@collect
                permissionLaunchers[activity]?.launch(request.permission)
            }
        }
    }

    // ------------------------------------------------- API-33+ add-tile flow

    /**
     * Installs the Activity-bound [TileAddLauncher] into [SessionBus]
     * (amendment 2026-12-17). The view model only ever asks; this class owns
     * the foreground activity and the system call.
     */
    private fun installTileAddLauncher() {
        SessionBus.getInstance(this).tileAddLauncher = TileAddLauncher { onResult ->
            requestTilesFromResumedActivity(onResult)
        }
    }

    /**
     * Requests both tiles sequentially: the system allows one request at a
     * time (error 1001 otherwise). A decline stops the flow immediately so the
     * user is never prompted twice for the same action.
     */
    @SuppressLint("NewApi")
    private fun requestTilesFromResumedActivity(
        onResult: (TileAddOutcome) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (tileAddInFlight) return true
        val activity = resumedActivity ?: return false
        val statusBar = activity.getSystemService(StatusBarManager::class.java) ?: return false
        val tiles = listOf(
            TileRequest(
                ComponentName(activity, AmbientTileService::class.java),
                getString(R.string.tile_ambient_label),
                R.drawable.ic_tile_ambient,
            ),
            TileRequest(
                ComponentName(activity, OffTileService::class.java),
                getString(R.string.tile_off_label),
                R.drawable.ic_tile_off,
            ),
        )
        tileAddInFlight = true
        requestTileAt(statusBar, activity, tiles, 0, emptyList(), onResult)
        return true
    }

    @SuppressLint("NewApi")
    private fun requestTileAt(
        statusBar: StatusBarManager,
        activity: ComponentActivity,
        tiles: List<TileRequest>,
        index: Int,
        results: List<Int>,
        onResult: (TileAddOutcome) -> Unit,
    ) {
        if (index >= tiles.size) {
            tileAddInFlight = false
            onResult(aggregateTileResults(results))
            return
        }
        val request = tiles[index]
        val icon = Icon.createWithResource(activity, request.iconRes)
        try {
            statusBar.requestAddTileService(
                request.component,
                request.label,
                icon,
                activity.mainExecutor,
            ) { code ->
                when (code) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> {
                        // Explicit decline: stop, never prompt for the second tile.
                        tileAddInFlight = false
                        onResult(TileAddOutcome.DECLINED)
                    }
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
                    -> requestTileAt(
                        statusBar,
                        activity,
                        tiles,
                        index + 1,
                        results + code,
                        onResult,
                    )
                    else -> {
                        // 1000–1005: honest manual instructions, no retry loop.
                        tileAddInFlight = false
                        onResult(TileAddOutcome.FAILED)
                    }
                }
            }
        } catch (_: Throwable) {
            tileAddInFlight = false
            onResult(TileAddOutcome.FAILED)
        }
    }

    private fun aggregateTileResults(results: List<Int>): TileAddOutcome = when {
        results.any { it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED } ->
            TileAddOutcome.DECLINED
        results.any {
            it != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED &&
                it != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
        } -> TileAddOutcome.FAILED
        results.any { it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED } ->
            TileAddOutcome.ADDED
        else -> TileAddOutcome.ALREADY_ADDED
    }

    private data class TileRequest(
        val component: ComponentName,
        val label: String,
        val iconRes: Int,
    )
}