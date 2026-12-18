package de.klangraum.sued.ui.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.ui.components.DeviceLabel
import de.klangraum.sued.ui.components.HintRow
import de.klangraum.sued.ui.components.LevelControls
import de.klangraum.sued.ui.components.PRESETS
import de.klangraum.sued.ui.components.RestoreOpenBanner
import de.klangraum.sued.ui.components.StatusLine
import de.klangraum.sued.ui.components.applyPresetViaContract
import de.klangraum.sued.ui.components.connectedStatusText
import de.klangraum.sued.ui.components.connectionStatusLevel
import de.klangraum.sued.ui.components.connectionStatusText
import de.klangraum.sued.ui.components.errorCauseText
import de.klangraum.sued.ui.components.offButtonEnabled
import de.klangraum.sued.ui.components.presetTexts

/**
 * Shared compact content of the "Umgebung S" tile dialog: level, slider, ±, presets, off.
 *
 * EQ actions are gated on in-app consent: without it the preset chips are disabled and an honest
 * hint is shown. This dialog never requests consent itself (it would be a dialog opened from the
 * tile window), and level, ± and off stay fully usable.
 *
 * Opening the dialog changes nothing: the component calls no action on composition, so the
 * app-controlled profile is kept exactly as it was (PANEL is not OPEN; the caller never calls
 * `onLauncherOpen`). Safe at narrow width and large font: single column, wrapping text,
 * 2×2 preset chips, scrollable. The caller (WS5b AmbientTileService) owns the dialog window
 * and [onDismiss]; it passes the same [AppUiState] and [KlangraumActions] as MainActivity.
 *
 * The content paints its own [Surface] in the theme's `surface`/`onSurface` roles. Without a
 * Surface `LocalContentColor` falls back to black, and the tile dialog window takes its
 * background from the light-only XML theme (no night variant), so in night mode the dark
 * scheme's text roles were drawn black/grey on a light window (visual acceptance V8: mixed
 * palette, illegible secondary text). The Surface makes palette and contrast theme-correct
 * in both themes independently of the host (which aligns its window background, see
 * AmbientTileService). The title shrinks instead of breaking mid-word.
 */
@Composable
fun AmbientDialogContent(
    state: AppUiState,
    actions: KlangraumActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Waves, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                DialogTitle(
                    text = stringResource(R.string.tile_ambient_name),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("btnCloseDialog")) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.dialog_close))
                }
            }
            // Own row: inside the title row it squeezed the title to a width at which
            // "Umgebung" no longer fit and was broken mid-word (V6 "Umgebu/ng S", V8 "Umg/ebun/g S").
            if (state.isSimulator) {
                SimulationMark()
            }

            DeviceLabel(label = state.deviceLabel)

            if (state.connection == ConnectionState.CONNECTED) {
                val (statusText, statusLevel) = connectedStatusText(state)
                StatusLine(text = statusText, level = statusLevel)
                if (state.restoreOpen) RestoreOpenBanner(onRetry = actions::retryRestore)
                LevelControls(
                    level = state.requestedLevel ?: state.intentLevel,
                    restoreOpen = state.restoreOpen,
                    offEnabled = offButtonEnabled(state),
                    onLevel = actions::setLevel,
                    onOff = actions::switchOff,
                    compact = true,
                )
                if (state.capabilities.eqControl) {
                    Text(
                        stringResource(
                            if (state.capabilities.eqAffectsAmbientKnown) R.string.eq_title_known else R.string.eq_title_device,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (!state.eqConsentGranted) {
                        HintRow(
                            text = stringResource(R.string.eq_consent_required_hint),
                            modifier = Modifier.testTag("txtEqConsentHint"),
                        )
                    }
                    for (pair in PRESETS.chunked(2)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (preset in pair) {
                                DialogPresetChip(
                                    profile = preset,
                                    selected = state.preselectedProfile == preset,
                                    enabled = state.eqConsentGranted,
                                    onClick = { actions.applyPresetViaContract(preset) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    if (!state.capabilities.eqAffectsAmbientKnown) {
                        Text(
                            stringResource(R.string.eq_hint_unknown),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.eq_unsupported_text),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("txtEqUnsupported"),
                    )
                }
            } else {
                StatusLine(
                    text = connectionStatusText(state),
                    level = connectionStatusLevel(state.connection),
                )
                Text(stringResource(R.string.dialog_not_connected), style = MaterialTheme.typography.bodyMedium)
                if (state.errorCause != null) {
                    Text(
                        text = errorCauseText(state.errorCause),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("txtErrorCause"),
                    )
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btnDismissDialog"),
                ) { Text(stringResource(R.string.dialog_close)) }
            }
        }
    }
}

/**
 * Dialog title on one line: it shrinks stepwise down to [DIALOG_TITLE_MIN_FONT_SIZE] (in sp, so
 * it still follows the system font scale) when the row is narrow. A word that does not fit a line
 * is otherwise broken mid-word by the text layout engine; if even the minimum does not fit, the
 * title ellipsizes at its end instead.
 */
@Composable
private fun DialogTitle(text: String, modifier: Modifier = Modifier) {
    val titleStyle = MaterialTheme.typography.titleLarge
    BasicText(
        text = text,
        style = titleStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(
            minFontSize = DIALOG_TITLE_MIN_FONT_SIZE,
            maxFontSize = titleStyle.fontSize,
            stepSize = 1.sp,
        ),
        modifier = modifier,
    )
}

private val DIALOG_TITLE_MIN_FONT_SIZE = 11.sp

/**
 * Preset chip of the tile dialog (mirrors `ui.components.PresetChip`). Without in-app EQ consent it is
 * disabled and its content description says why; tag and selection semantics are kept. Consent is never
 * requested from here: device-EQ use requires consent given in the app, and a dialog opened from the
 * tile window crashed with `WindowManager.BadTokenException` (external run rerun-v8, 05:02:43).
 */
@Composable
private fun DialogPresetChip(
    profile: EqProfile,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val texts = presetTexts(profile)
    val reason = stringResource(R.string.eq_consent_required_hint)
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = {
            Text(
                texts.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        },
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (enabled) Modifier else Modifier.semantics { contentDescription = reason })
            .testTag(texts.tag),
    )
}

/** Small visible "Simulation" mark inside the dialog header. */
@Composable
private fun SimulationMark() {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            stringResource(R.string.status_sim_prefix),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
