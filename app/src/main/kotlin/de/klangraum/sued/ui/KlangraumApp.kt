package de.klangraum.sued.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.ui.components.SimulationBanner
import de.klangraum.sued.ui.screens.ConnectScreen
import de.klangraum.sued.ui.screens.DiagnosticsScreen
import de.klangraum.sued.ui.screens.MainScreen
import kotlinx.coroutines.launch

/** Screens the user can be on; `AUTO` follows the connection state. */
private enum class Destination { AUTO, DIAGNOSTICS }

/**
 * Root composable. Routing is state-driven: CONNECTED shows the main screen, every other
 * connection state the connect screen; the diagnostics area is reachable from both and is
 * left with the back button. The transient [AppUiState.message] is shown once as a snackbar.
 */
@Composable
fun KlangraumApp(state: AppUiState, actions: KlangraumActions) {
    var destination by rememberSaveable { mutableStateOf(Destination.AUTO) }
    BackHandler(enabled = destination == Destination.DIAGNOSTICS) {
        destination = Destination.AUTO
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val ok = stringResource(R.string.ok)

    val message = state.message
    LaunchedEffect(message) {
        if (message != null) {
            snackbarHostState.showSnackbar(
                message = message,
                actionLabel = ok,
                duration = SnackbarDuration.Long,
            )
            actions.dismissMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .align(Alignment.TopCenter),
            ) {
                if (state.isSimulator) SimulationBanner()
                when {
                    destination == Destination.DIAGNOSTICS -> DiagnosticsScreen(
                        state = state,
                        actions = actions,
                        onBack = { destination = Destination.AUTO },
                        showMessage = { text -> scope.launch { snackbarHostState.showSnackbar(text) } },
                    )

                    state.connection == ConnectionState.CONNECTED -> MainScreen(
                        state = state,
                        actions = actions,
                        onOpenDiagnostics = { destination = Destination.DIAGNOSTICS },
                    )

                    else -> ConnectScreen(
                        state = state,
                        actions = actions,
                        onOpenDiagnostics = { destination = Destination.DIAGNOSTICS },
                    )
                }
            }
        }
    }
}

/** Honest fallback if the app shell registered no [UiHost]: no controls, no fake behaviour. */
@Composable
fun MissingHostScreen() {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.missing_host_text), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
