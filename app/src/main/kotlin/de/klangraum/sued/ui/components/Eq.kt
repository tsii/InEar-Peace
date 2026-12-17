package de.klangraum.sued.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.KlangraumActions
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile
import kotlin.math.roundToInt

/**
 * Draft range of the custom 3-band EQ. The core contract defines no band range; RECHERCHE §b
 * (device EQ resolution) is still pending, so the UI uses a symmetric ±10 draft range that
 * covers every preset value (−3 … +2). Reported as an open question, not a device fact.
 */
const val CUSTOM_EQ_MIN = -10
const val CUSTOM_EQ_MAX = 10

/** The four app-controlled presets in display order. */
val PRESETS: List<EqProfile> = listOf(
    EqProfile.NEUTRAL,
    EqProfile.SPRACHE,
    EqProfile.WENIGER_DROEHNEN,
    EqProfile.SANFTE_HOEHEN,
)

/** Binding test tag of a preset button (APP-CONTRACT: presetDroehnen / presetHoehen in ASCII). */
fun presetTag(profile: EqProfile): String = when (profile) {
    EqProfile.NEUTRAL -> "presetNeutral"
    EqProfile.SPRACHE -> "presetSprache"
    EqProfile.WENIGER_DROEHNEN -> "presetDroehnen"
    EqProfile.SANFTE_HOEHEN -> "presetHoehen"
}

/** Preset selection through the frozen contract: Sprache via applySpeech, the rest via applyPreset. */
fun KlangraumActions.applyPresetViaContract(profile: EqProfile) {
    if (profile == EqProfile.SPRACHE) applySpeech() else applyPreset(profile)
}

/** Name, band values (bass / mid / treble) and purpose explanation of one preset. */
data class PresetTexts(val name: String, val bands: String, val purpose: String, val tag: String)

@Composable
fun presetTexts(profile: EqProfile): PresetTexts = when (profile) {
    EqProfile.NEUTRAL -> PresetTexts(
        name = stringResource(R.string.eq_preset_neutral_name),
        bands = stringResource(R.string.eq_preset_neutral_bands),
        purpose = stringResource(R.string.eq_preset_neutral_purpose),
        tag = presetTag(profile),
    )
    EqProfile.SPRACHE -> PresetTexts(
        name = stringResource(R.string.eq_preset_sprache_name),
        bands = stringResource(R.string.eq_preset_sprache_bands),
        purpose = stringResource(R.string.eq_preset_sprache_purpose),
        tag = presetTag(profile),
    )
    EqProfile.WENIGER_DROEHNEN -> PresetTexts(
        name = stringResource(R.string.eq_preset_droehnen_name),
        bands = stringResource(R.string.eq_preset_droehnen_bands),
        purpose = stringResource(R.string.eq_preset_droehnen_purpose),
        tag = presetTag(profile),
    )
    EqProfile.SANFTE_HOEHEN -> PresetTexts(
        name = stringResource(R.string.eq_preset_hoehen_name),
        bands = stringResource(R.string.eq_preset_hoehen_bands),
        purpose = stringResource(R.string.eq_preset_hoehen_purpose),
        tag = presetTag(profile),
    )
}

@Composable
fun bandName(band: EqBand): String = when (band) {
    EqBand.BASS -> stringResource(R.string.eq_band_bass)
    EqBand.MID -> stringResource(R.string.eq_band_mid)
    EqBand.TREBLE -> stringResource(R.string.eq_band_treble)
}

/** Signed band value with a typographic minus: −3, 0, +2. */
fun signedBand(value: Int): String = when {
    value < 0 -> "−${-value}"
    value > 0 -> "+$value"
    else -> "0"
}

/**
 * Consent gate for every action that may write the device EQ. The operation runs immediately
 * when consent is already granted; otherwise it is held and [EqConsentDialog] is shown.
 */
@Stable
class EqConsentGate(private val actions: KlangraumActions) {
    var pending by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun run(eqConsentGranted: Boolean, operation: () -> Unit) {
        if (eqConsentGranted) operation() else pending = operation
    }

    /** "Verstanden und erlauben": explicit consent first, then the held operation. */
    fun confirm() {
        actions.grantEqConsent()
        val operation = pending
        pending = null
        operation?.invoke()
    }

    fun dismiss() {
        pending = null
    }
}

@Composable
fun rememberEqConsentGate(actions: KlangraumActions): EqConsentGate = remember(actions) {
    EqConsentGate(actions)
}

/** EQ consent dialog (binding tag `btnEqConsent`); shows the honest Geräte-EQ hint when applicable. */
@Composable
fun EqConsentDialog(gate: EqConsentGate, eqAffectsAmbientKnown: Boolean) {
    if (gate.pending == null) return
    AlertDialog(
        onDismissRequest = gate::dismiss,
        icon = { Icon(Icons.Filled.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.eq_consent_title)) },
        text = {
            Column {
                Text(stringResource(R.string.eq_consent_text), style = MaterialTheme.typography.bodyMedium)
                if (!eqAffectsAmbientKnown) {
                    Spacer(Modifier.height(12.dp))
                    HintRow(stringResource(R.string.eq_consent_hint_unknown))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = gate::confirm,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btnEqConsent"),
            ) { Text(stringResource(R.string.eq_consent_confirm)) }
        },
        dismissButton = {
            TextButton(
                onClick = gate::dismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btnEqConsentDismiss"),
            ) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** Well-visible hint row (icon + text on a container colour). */
@Composable
fun HintRow(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Full preset row with purpose explanation and radio semantics (main screen). */
@Composable
fun PresetRow(profile: EqProfile, selected: Boolean, onClick: () -> Unit) {
    val texts = presetTexts(profile)
    val shape = MaterialTheme.shapes.medium
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .testTag(texts.tag),
    ) {
        Row(
            Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(12.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(texts.name, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        texts.bands,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(texts.purpose, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Compact preset chip (tile dialog); selection is carried by the chip's selected semantics. */
@Composable
fun PresetChip(
    profile: EqProfile,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val texts = presetTexts(profile)
    FilterChip(
        selected = selected,
        onClick = onClick,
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
            .testTag(texts.tag),
    )
}

/** Resettable custom 3-band EQ draft. Editing stores the draft only; nothing is activated. */
@Composable
fun CustomEqDraft(
    values: Map<EqBand, Int>,
    onChange: (EqBand, Int) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.eq_bands_order),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (band in EqBand.entries) {
            val value = values[band] ?: 0
            val name = bandName(band)
            val description = stringResource(R.string.eq_band_description, name)
            val valueText = signedBand(value)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(valueText, style = MaterialTheme.typography.labelLarge)
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(band, it.roundToInt()) },
                valueRange = CUSTOM_EQ_MIN.toFloat()..CUSTOM_EQ_MAX.toFloat(),
                steps = CUSTOM_EQ_MAX - CUSTOM_EQ_MIN - 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("sliderEq_${band.name}")
                    .semantics {
                        contentDescription = description
                        stateDescription = valueText
                    },
            )
        }
        TextButton(
            onClick = onReset,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("btnResetCustomEq"),
        ) { Text(stringResource(R.string.eq_custom_reset)) }
    }
}
