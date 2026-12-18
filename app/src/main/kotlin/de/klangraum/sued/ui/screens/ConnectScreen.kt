package de.klangraum.sued.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.ui.components.AppHeader
import de.klangraum.sued.ui.components.DeviceLabel
import de.klangraum.sued.ui.components.PrimaryAction
import de.klangraum.sued.ui.components.RestoreOpenBanner
import de.klangraum.sued.ui.components.SecondaryAction
import de.klangraum.sued.ui.components.StatusLine
import de.klangraum.sued.ui.components.connectionStatusLevel
import de.klangraum.sued.ui.components.connectionStatusText
import de.klangraum.sued.ui.components.errorCauseText

/**
 * Connect screen: the real-device path is primary ("Meine Bose verbinden"). Every other
 * connection state shows its concrete cause and an honest way forward; nothing inactive is
 * drawn. The simulator is never offered here.
 */
@Composable
fun ConnectScreen(
    state: AppUiState,
    actions: KlangraumActions,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        AppHeader(onOpenDiagnostics = onOpenDiagnostics)
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.headlineMedium)
            DeviceLabel(label = state.deviceLabel)
            StatusLine(
                text = connectionStatusText(state),
                level = connectionStatusLevel(state.connection),
            )
            when (state.connection) {
                ConnectionState.NO_DEVICE -> {
                    if (state.deviceCandidates.isNotEmpty()) {
                        Text(
                            stringResource(R.string.connect_choose_device),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        state.deviceCandidates.forEachIndexed { index, candidate ->
                            PrimaryAction(
                                text = candidate.label,
                                onClick = { actions.selectDevice(candidate.identityHash) },
                                tag = "btnDeviceCandidate_$index",
                            )
                        }
                    } else {
                        Text(stringResource(R.string.connect_intro), style = MaterialTheme.typography.bodyLarge)
                        PrimaryAction(
                            text = stringResource(R.string.connect_button),
                            onClick = actions::requestConnect,
                            tag = "btnConnect",
                        )
                    }
                }

                ConnectionState.NEEDS_PERMISSION -> {
                    Text(stringResource(R.string.connect_permission_text), style = MaterialTheme.typography.bodyLarge)
                    PrimaryAction(
                        text = stringResource(R.string.connect_permission_retry),
                        onClick = actions::requestConnect,
                        tag = "btnPermissionRetry",
                    )
                }

                ConnectionState.CONNECTING -> LinearProgressIndicator(Modifier.fillMaxWidth())

                ConnectionState.DISCONNECTED -> {
                    PrimaryAction(
                        text = stringResource(R.string.connect_button_reconnect),
                        onClick = actions::requestConnect,
                        tag = "btnConnect",
                    )
                    SecondaryAction(
                        text = stringResource(R.string.connect_check),
                        onClick = actions::checkConnection,
                        tag = "btnCheckConnection",
                    )
                }

                ConnectionState.OFFLINE -> {
                    Text(stringResource(R.string.connect_offline_text), style = MaterialTheme.typography.bodyLarge)
                    PrimaryAction(
                        text = stringResource(R.string.connect_button),
                        onClick = actions::requestConnect,
                        tag = "btnConnect",
                    )
                    SecondaryAction(
                        text = stringResource(R.string.connect_check),
                        onClick = actions::checkConnection,
                        tag = "btnCheckConnection",
                    )
                }

                ConnectionState.UNSUPPORTED -> {
                    Text(stringResource(R.string.connect_unsupported_text), style = MaterialTheme.typography.bodyLarge)
                    PrimaryAction(
                        text = stringResource(R.string.connect_button_other_device),
                        onClick = actions::requestConnect,
                        tag = "btnConnect",
                    )
                    SecondaryAction(
                        text = stringResource(R.string.connect_check),
                        onClick = actions::checkConnection,
                        tag = "btnCheckConnection",
                    )
                }

                ConnectionState.ERROR -> {
                    PrimaryAction(
                        text = stringResource(R.string.connect_button_reconnect),
                        onClick = actions::requestConnect,
                        tag = "btnConnect",
                    )
                    SecondaryAction(
                        text = stringResource(R.string.connect_check),
                        onClick = actions::checkConnection,
                        tag = "btnCheckConnection",
                    )
                }

                ConnectionState.CONNECTED -> Text(
                    stringResource(R.string.connect_connected_text),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            if (state.errorCause != null || state.connection == ConnectionState.ERROR) {
                Text(
                    text = errorCauseText(state.errorCause),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("txtErrorCause"),
                )
            }
            if (state.restoreOpen) RestoreOpenBanner(onRetry = actions::retryRestore)
        }
    }
}
