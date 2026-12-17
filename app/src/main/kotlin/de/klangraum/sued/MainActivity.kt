package de.klangraum.sued

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.klangraum.sued.ui.KlangraumApp
import de.klangraum.sued.ui.MissingHostScreen
import de.klangraum.sued.ui.UiHostRegistry
import de.klangraum.sued.ui.theme.KlangraumTheme

/**
 * Launcher entry point. Binds the Compose UI to the frozen contract through [UiHostRegistry]
 * (the app shell installs one [de.klangraum.sued.ui.UiHost] per process).
 *
 * Launcher-open detection — `onLauncherOpen()` exactly once per conscious launcher call:
 *  * `onCreate(savedInstanceState == null)` → conscious open (a fresh instance exists only
 *    because something launched the activity; the manifest declares MAIN/LAUNCHER as the sole
 *    entry point and the tile services show dialogs instead of starting the activity).
 *  * `onNewIntent` → conscious open on a living instance (warm launcher tap). Delivered only
 *    when the activity is `singleTop`/`singleTask`; with the default `standard` launch mode the
 *    system just resumes the activity and the tap is indistinguishable from a resume.
 *  * Not a launcher call: rotation and process-loss restores (`savedInstanceState != null`),
 *    permission-dialog return (onResume/onRequestPermissionsResult only), resume from recents
 *    or after the quick-settings panel closes (no intent is delivered).
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val host = UiHostRegistry.host
        if (savedInstanceState == null) {
            host?.actions?.onLauncherOpen()
        }
        setContent {
            KlangraumTheme {
                if (host != null) {
                    val state by host.uiState.collectAsStateWithLifecycle()
                    KlangraumApp(state = state, actions = host.actions)
                } else {
                    MissingHostScreen()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        UiHostRegistry.host?.actions?.onLauncherOpen()
    }
}
