package de.klangraum.sued.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.ui.components.AppHeader
import de.klangraum.sued.ui.components.CustomEqDraft
import de.klangraum.sued.ui.components.DeviceLabel
import de.klangraum.sued.ui.components.EqConsentDialog
import de.klangraum.sued.ui.components.EqConsentGate
import de.klangraum.sued.ui.components.HintRow
import de.klangraum.sued.ui.components.LevelControls
import de.klangraum.sued.ui.components.PRESETS
import de.klangraum.sued.ui.components.PresetRow
import de.klangraum.sued.ui.components.RestoreOpenBanner
import de.klangraum.sued.ui.components.SectionCard
import de.klangraum.sued.ui.components.StatusLine
import de.klangraum.sued.ui.components.applyPresetViaContract
import de.klangraum.sued.ui.components.connectedStatusText
import de.klangraum.sued.ui.components.offButtonEnabled
import de.klangraum.sued.ui.components.rememberEqConsentGate

/**
 * Main screen (shown while CONNECTED): device + requested-vs-confirmed status, the level
 * controls, EQ presets with purpose explanations, the resettable custom EQ draft, the
 * honest Geräte-EQ hint, the info area and the tile help section.
 */
@Composable
fun MainScreen(
    state: AppUiState,
    actions: KlangraumActions,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gate = rememberEqConsentGate(actions)
    EqConsentDialog(gate = gate, eqAffectsAmbientKnown = state.capabilities.eqAffectsAmbientKnown)
    var customEqOpen by rememberSaveable { mutableStateOf(false) }
    var tileHelpOpen by rememberSaveable { mutableStateOf(false) }

    val (statusText, statusLevel) = connectedStatusText(state)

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
            DeviceLabel(label = state.deviceLabel)
            StatusLine(text = statusText, level = statusLevel)
            if (state.restoreOpen) RestoreOpenBanner(onRetry = actions::retryRestore)

            SectionCard(title = stringResource(R.string.level_card_title)) {
                LevelControls(
                    level = state.requestedLevel ?: state.intentLevel,
                    restoreOpen = state.restoreOpen,
                    offEnabled = offButtonEnabled(state),
                    onLevel = actions::setLevel,
                    onOff = actions::switchOff,
                )
            }

            if (state.capabilities.eqControl) {
                EqSection(
                    state = state,
                    gate = gate,
                    actions = actions,
                    customEqOpen = customEqOpen,
                    onToggleCustomEq = { customEqOpen = !customEqOpen },
                )
            } else {
                Text(
                    stringResource(R.string.eq_unsupported_text),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("txtEqUnsupported"),
                )
            }

            InfoSection(
                tileHelpOpen = tileHelpOpen,
                onToggleTileHelp = { tileHelpOpen = !tileHelpOpen },
                onRequestAddTiles = actions::requestAddTiles,
            )
        }
    }
}

/** "EQ-Vorlagen" when the ambient effect is evidenced, otherwise honestly "Geräte-EQ" + hint. */
@Composable
private fun EqSection(
    state: AppUiState,
    gate: EqConsentGate,
    actions: KlangraumActions,
    customEqOpen: Boolean,
    onToggleCustomEq: () -> Unit,
) {
    val affectsAmbientKnown = state.capabilities.eqAffectsAmbientKnown
    SectionCard(
        title = stringResource(if (affectsAmbientKnown) R.string.eq_title_known else R.string.eq_title_device),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!affectsAmbientKnown) HintRow(stringResource(R.string.eq_hint_unknown))
            for (preset in PRESETS) {
                PresetRow(
                    profile = preset,
                    selected = state.preselectedProfile == preset,
                    onClick = { gate.run(state.eqConsentGranted) { actions.applyPresetViaContract(preset) } },
                )
            }
            OutlinedButton(
                onClick = onToggleCustomEq,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btnCustomEq"),
            ) {
                Icon(Icons.Filled.Dashboard, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.eq_custom_button), style = MaterialTheme.typography.titleMedium)
            }
            if (customEqOpen) {
                Text(stringResource(R.string.eq_custom_note), style = MaterialTheme.typography.bodyMedium)
                CustomEqDraft(
                    values = state.customEq,
                    onChange = actions::setCustomEq,
                    onReset = actions::resetCustomEq,
                )
                OutlinedButton(
                    onClick = {
                        gate.run(state.eqConsentGranted) { actions.applyCustomEq() }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btnApplyCustomEq"),
                ) {
                    Text(
                        stringResource(R.string.custom_eq_apply),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}

/** Info area: what the level means, the volume promise, and the tile help (binding `btnTileHelp`). */
@Composable
private fun InfoSection(
    tileHelpOpen: Boolean,
    onToggleTileHelp: () -> Unit,
    onRequestAddTiles: () -> Unit,
) {
    SectionCard(title = stringResource(R.string.info_title)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.info_levels_text), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.info_volume_text), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onToggleTileHelp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btnTileHelp"),
            ) {
                Icon(Icons.Filled.Dashboard, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.tile_help_button),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            if (tileHelpOpen) {
                Text(
                    stringResource(R.string.tile_help_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("txtTileHelp"),
                )
                Text(stringResource(R.string.tile_help_steps), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    onClick = onRequestAddTiles,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btnAddTiles"),
                ) {
                    Icon(Icons.Filled.Dashboard, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.tile_add_button),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}
