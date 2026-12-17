package de.klangraum.sued.ui

import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.KlangraumActions
import kotlinx.coroutines.flow.StateFlow

/**
 * The single provider the UI binds to. The app shell (WS5b SessionBus) implements it and
 * registers exactly one process-wide instance via [UiHostRegistry.install] before the first
 * activity exists (e.g. from `Application.onCreate`).
 *
 * The UI reads only [uiState] and calls only [actions]; it has no other app-shell dependency.
 */
interface UiHost {
    /** Single UI-facing state. The UI never mutates it. */
    val uiState: StateFlow<AppUiState>

    /** All UI and tile entry points (the frozen contract). */
    val actions: KlangraumActions
}

/**
 * Process-wide access point for the [UiHost].
 *
 * Writer: the app shell, once per process. Reader: [de.klangraum.sued.MainActivity] and the
 * tile services. Instrumented tests install a fake host before launching the activity.
 */
object UiHostRegistry {

    @Volatile
    private var installed: UiHost? = null

    /** Installs [host] and returns the previously installed host (null on the first install). */
    fun install(host: UiHost): UiHost? {
        val previous = installed
        installed = host
        return previous
    }

    /** The installed host, or null if the app shell has not registered one. */
    val host: UiHost?
        get() = installed
}
