package de.klangraum.sued.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.klangraum.sued.R
import kotlin.math.roundToInt

/**
 * The complete awareness control: big level display (`txtLevel`), off button (`btnOff`),
 * 11-position slider (`sliderLevel`), labelled scale and precise minus/plus buttons.
 *
 * The slider keeps a local drag draft and commits exactly one conscious [onLevel] call on
 * release (TalkBack's set-progress action also ends with a single commit). Off is never a
 * toggle: `btnOff` calls [onOff] only when [offEnabled] (the caller derives it from the state).
 */
@Composable
fun LevelControls(
    level: Int,
    restoreOpen: Boolean,
    offEnabled: Boolean,
    onLevel: (Int) -> Unit,
    onOff: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    var draft by remember { mutableStateOf<Float?>(null) }
    // An externally observed level change (e.g. OFF) invalidates the local drag
    // draft; otherwise the display would keep showing a dead draft value.
    LaunchedEffect(level) { draft = null }
    val shown = draft?.roundToInt() ?: level
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                LevelDisplay(
                    level = shown,
                    restoreOpen = restoreOpen,
                    style = if (compact) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge,
                )
                Text(
                    text = if (shown <= 0) stringResource(R.string.level_off_caption) else stringResource(R.string.level_of),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(16.dp))
            OffButton(enabled = offEnabled, onClick = onOff)
        }
        Spacer(Modifier.height(8.dp))
        LevelSlider(
            level = level,
            draft = draft,
            onDraft = { draft = it },
            onCommit = { committed ->
                draft = null
                onLevel(committed)
            },
        )
        ScaleLabels()
        Spacer(Modifier.height(8.dp))
        MinusPlusRow(level = level, onLevel = onLevel, compact = compact)
    }
}

/** Big number; 0 is shown as the separate state "Aus" (binding tag `txtLevel`). */
@Composable
private fun LevelDisplay(level: Int, restoreOpen: Boolean, style: TextStyle) {
    val description = levelStateDescription(level, restoreOpen)
    Text(
        text = levelDisplay(level),
        style = style,
        modifier = Modifier
            .testTag("txtLevel")
            .semantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
    )
}

/** Slider over 0..10 with 9 intermediate steps = 11 discrete positions; 0 is "Aus". */
@Composable
private fun LevelSlider(
    level: Int,
    draft: Float?,
    onDraft: (Float) -> Unit,
    onCommit: (Int) -> Unit,
) {
    val sliderDescription = stringResource(R.string.level_slider_description)
    val positionDescription = levelStateDescription(draft?.roundToInt() ?: level)
    Slider(
        value = draft ?: level.toFloat(),
        onValueChange = onDraft,
        onValueChangeFinished = {
            val dragged = draft
            if (dragged != null) onCommit(dragged.roundToInt())
        },
        valueRange = 0f..10f,
        steps = 9,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("sliderLevel")
            .semantics {
                contentDescription = sliderDescription
                stateDescription = positionDescription
            },
    )
}

/**
 * 11 tick labels ("Aus", 1 … 10) plus the "wenig … viel" reading aid. A tick label shrinks within
 * [SCALE_LABEL_MIN_FONT_SIZE]..11 sp instead of ellipsizing: the 11 equal cells of the narrow tile
 * dialog cannot hold "Aus" at the nominal size once the system font scale is large.
 */
@Composable
private fun ScaleLabels() {
    val off = stringResource(R.string.level_off)
    val tickStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Row(Modifier.fillMaxWidth()) {
        for (position in 0..10) {
            BasicText(
                text = if (position == 0) off else position.toString(),
                style = tickStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = SCALE_LABEL_MIN_FONT_SIZE,
                    maxFontSize = tickStyle.fontSize,
                ),
                modifier = Modifier.weight(1f),
            )
        }
    }
    Row(Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.level_scale_min),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(R.string.level_scale_max),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Direct off; always visible, disabled only when the device is already confirmed off and idle. */
@Composable
private fun OffButton(enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("btnOff"),
    ) {
        Icon(Icons.Filled.PowerSettingsNew, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.level_off))
    }
}

/** Precise ±1 steps; disabled at the ends of the scale (0 and 10). */
@Composable
private fun MinusPlusRow(level: Int, onLevel: (Int) -> Unit, compact: Boolean) {
    val minusDescription = if (level - 1 <= 0) {
        stringResource(R.string.level_minus_off)
    } else {
        stringResource(R.string.level_minus_to, level - 1)
    }
    val plusDescription = stringResource(R.string.level_plus_to, level + 1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { onLevel(level - 1) },
            enabled = level > 0,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("btnMinus")
                // TalkBack reads the resulting step ("Stufe senken auf 5" / "Ausschalten").
                .semantics { contentDescription = minusDescription },
        ) {
            Icon(Icons.Filled.Remove, contentDescription = null)
            if (!compact) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.level_minus))
            }
        }
        OutlinedButton(
            onClick = { onLevel(level + 1) },
            enabled = level < 10,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("btnPlus")
                .semantics { contentDescription = plusDescription },
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            if (!compact) {
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.level_plus))
            }
        }
    }
}

/** Lower bound of the auto-sized slider tick labels (in sp, so it follows the system font scale). */
private val SCALE_LABEL_MIN_FONT_SIZE = 7.sp
