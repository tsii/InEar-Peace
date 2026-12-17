package de.klangraum.sued.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.app.SimFault
import de.klangraum.sued.ui.components.SectionCard
import de.klangraum.sued.ui.components.SubScreenHeader
import de.klangraum.sued.ui.components.connectionStatusText
import de.klangraum.sued.ui.components.errorCauseText
import de.klangraum.sued.ui.components.presetTexts

/**
 * Diagnostics area: full state + error cause, the simulator switch (only here, never default,
 * marked "Simulation"), fault injection (only while simulating) and the local export.
 */
@Composable
fun DiagnosticsScreen(
    state: AppUiState,
    actions: KlangraumActions,
    onBack: () -> Unit,
    showMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        SubScreenHeader(title = stringResource(R.string.diag_title), onBack = onBack)
        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = stringResource(R.string.diag_state_title)) {
                Text(
                    text = stateSummary(state),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("txtStatus"),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = errorCauseText(state.errorCause),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("txtErrorCause"),
                )
            }

            SectionCard(title = stringResource(R.string.diag_sim_title)) {
                Text(stringResource(R.string.diag_sim_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                SimulationSwitch(checked = state.isSimulator, onCheckedChange = actions::selectSimulator)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.diag_faults_title), style = MaterialTheme.typography.titleSmall)
                if (state.isSimulator) {
                    Text(stringResource(R.string.diag_faults_text), style = MaterialTheme.typography.bodySmall)
                    for (fault in SimFault.entries) {
                        OutlinedButton(
                            onClick = { actions.injectSimFault(fault) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("simFault_${fault.name}"),
                        ) { Text(faultLabel(fault), style = MaterialTheme.typography.titleMedium) }
                    }
                } else {
                    Text(
                        stringResource(R.string.diag_faults_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val context = LocalContext.current
            OutlinedButton(
                onClick = {
                    val path = actions.exportDiagnostics()
                    showMessage(
                        if (path != null) {
                            context.getString(R.string.diag_export_done, path)
                        } else {
                            context.getString(R.string.diag_export_failed)
                        },
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btnExportDiag"),
            ) {
                Icon(Icons.Filled.SaveAlt, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.diag_export), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** Whole-row switch target (48dp) labelled "Simulation"; the Switch itself carries no semantics. */
@Composable
private fun SimulationSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .testTag("simToggle")
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Science, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.status_sim_prefix), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.diag_sim_toggle), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun faultLabel(fault: SimFault): String = stringResource(
    when (fault) {
        SimFault.WRONG_MODEL -> R.string.sim_fault_wrong_model
        SimFault.NO_EQ -> R.string.sim_fault_no_eq
        SimFault.DISCONNECT -> R.string.sim_fault_disconnect
        SimFault.RECONNECT -> R.string.sim_fault_reconnect
        SimFault.PERSISTENT_SETTINGS -> R.string.sim_fault_persistent_settings
        SimFault.DELAYED_RESPONSE -> R.string.sim_fault_delayed_response
        SimFault.EXTERNAL_CHANGE -> R.string.sim_fault_external_change
        SimFault.FAILED_RESTORE -> R.string.sim_fault_failed_restore
    },
)

/** Plain-text dump of the UI state (never MAC/name/serial: only what AppUiState already holds). */
@Composable
private fun stateSummary(state: AppUiState): String {
    val yes = stringResource(R.string.yes)
    val no = stringResource(R.string.no)
    val unknown = stringResource(R.string.unknown)
    val off = stringResource(R.string.level_off)
    fun level(value: Int?): String = when {
        value == null -> unknown
        value <= 0 -> off
        else -> value.toString()
    }
    val profileName = presetTexts(state.preselectedProfile).name
    return listOf(
        stringResource(R.string.diag_connection, connectionStatusText(state)),
        stringResource(
            R.string.diag_device,
            state.deviceLabel ?: stringResource(R.string.device_none),
        ),
        stringResource(R.string.diag_simulator, if (state.isSimulator) yes else no),
        stringResource(
            R.string.diag_level,
            level(state.intentLevel),
            level(state.confirmedLevel),
            state.requestedLevel?.let { level(it) } ?: no,
        ),
        stringResource(R.string.diag_profile, profileName),
        stringResource(R.string.diag_restore_open, if (state.restoreOpen) yes else no),
        stringResource(R.string.diag_eq_consent, if (state.eqConsentGranted) yes else no),
        stringResource(
            R.string.diag_caps,
            if (state.capabilities.awarenessControl) yes else no,
            if (state.capabilities.eqControl) yes else no,
            if (state.capabilities.eqAffectsAmbientKnown) yes else unknown,
        ),
    ).joinToString("\n")
}
