package de.klangraum.sued.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.klangraum.sued.R
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.ConnectionState

/** How a status line is classified; decides icon AND colour (the text alone already carries it). */
enum class StatusLevel { OK, PENDING, WARNING, ERROR }

/** Visible level text: 0 is the separate logical state "Aus", never shown as a level number. */
@Composable
fun levelDisplay(level: Int): String =
    if (level <= 0) stringResource(R.string.level_off) else level.toString()

/** TalkBack description of a level position (slider state / big number). */
@Composable
fun levelStateDescription(level: Int, restoreOpen: Boolean = false): String = when {
    level <= 0 && restoreOpen -> stringResource(R.string.confirm_restore_open)
    level <= 0 -> stringResource(R.string.level_off_state_description)
    else -> stringResource(R.string.level_state_description, level)
}

@StringRes
fun connectionStatusRes(connection: ConnectionState): Int = when (connection) {
    ConnectionState.NO_DEVICE -> R.string.status_no_device
    ConnectionState.NEEDS_PERMISSION -> R.string.status_needs_permission
    ConnectionState.CONNECTING -> R.string.status_connecting
    ConnectionState.CONNECTED -> R.string.status_connected
    ConnectionState.DISCONNECTED -> R.string.status_disconnected
    ConnectionState.OFFLINE -> R.string.status_offline
    ConnectionState.UNSUPPORTED -> R.string.status_unsupported
    ConnectionState.ERROR -> R.string.status_error
}

/** Icon/colour class of a connection status; the text itself already carries the meaning. */
fun connectionStatusLevel(connection: ConnectionState): StatusLevel = when (connection) {
    ConnectionState.NO_DEVICE -> StatusLevel.WARNING
    ConnectionState.NEEDS_PERMISSION -> StatusLevel.ERROR
    ConnectionState.CONNECTING -> StatusLevel.PENDING
    ConnectionState.CONNECTED -> StatusLevel.OK
    ConnectionState.DISCONNECTED -> StatusLevel.WARNING
    ConnectionState.OFFLINE -> StatusLevel.ERROR
    ConnectionState.UNSUPPORTED -> StatusLevel.ERROR
    ConnectionState.ERROR -> StatusLevel.ERROR
}

/** Connection status text, prefixed with "Simulation" while the simulator is selected. */
@Composable
fun connectionStatusText(state: AppUiState): String {
    val status = stringResource(connectionStatusRes(state.connection))
    return if (state.isSimulator) {
        stringResource(R.string.status_sim_prefix) + " · " + status
    } else {
        status
    }
}

/**
 * Status text for the connected main view: "Verbunden · <requested-vs-confirmed state>".
 * Requested and confirmed levels are always spelled out, never implied by colour.
 */
@Composable
fun connectedStatusText(state: AppUiState): Pair<String, StatusLevel> {
    val prefix = connectionStatusText(state)
    val intent = state.intentLevel
    val requested = state.requestedLevel
    val confirmed = state.confirmedLevel
    val detail: Pair<String, StatusLevel> = when {
        state.restoreOpen ->
            stringResource(R.string.confirm_restore_open) to StatusLevel.ERROR

        requested != null ->
            if (requested <= 0) {
                stringResource(R.string.confirm_pending_off) to StatusLevel.PENDING
            } else {
                stringResource(R.string.confirm_pending_level, requested) to StatusLevel.PENDING
            }

        confirmed == null ->
            if (intent <= 0) {
                stringResource(R.string.confirm_unknown_off) to StatusLevel.WARNING
            } else {
                stringResource(R.string.confirm_unknown_level, intent) to StatusLevel.WARNING
            }

        confirmed == intent ->
            if (intent <= 0) {
                stringResource(R.string.confirm_confirmed_off) to StatusLevel.OK
            } else {
                stringResource(R.string.confirm_confirmed_level, intent) to StatusLevel.OK
            }

        else ->
            if (intent <= 0) {
                stringResource(R.string.confirm_mismatch_off, confirmed) to StatusLevel.WARNING
            } else {
                stringResource(R.string.confirm_mismatch_level, intent, confirmed) to StatusLevel.WARNING
            }
    }
    return prefix + " · " + detail.first to detail.second
}

/** Error cause text; honest when nothing is recorded. */
@Composable
fun errorCauseText(errorCause: String?): String =
    if (errorCause == null) stringResource(R.string.error_cause_none) else stringResource(R.string.error_cause, errorCause)

/**
 * Off is never a toggle: the button stays visible and is enabled unless the device is confirmed
 * off with nothing pending and no open restore (then a second off would be a no-op).
 */
fun offButtonEnabled(state: AppUiState): Boolean =
    state.intentLevel != 0 || state.requestedLevel != null || state.confirmedLevel != 0 || state.restoreOpen

/**
 * The one status line of a screen (binding tag `txtStatus`): icon + text, so the status is
 * never conveyed by colour alone. Announced by TalkBack when it changes.
 */
@Composable
fun StatusLine(text: String, level: StatusLevel, modifier: Modifier = Modifier) {
    val color = when (level) {
        StatusLevel.OK -> MaterialTheme.colorScheme.primary
        StatusLevel.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
        StatusLevel.WARNING -> MaterialTheme.colorScheme.secondary
        StatusLevel.ERROR -> MaterialTheme.colorScheme.error
    }
    val icon = when (level) {
        StatusLevel.OK -> Icons.Filled.CheckCircle
        StatusLevel.PENDING -> Icons.Filled.HourglassEmpty
        StatusLevel.WARNING -> Icons.Filled.Info
        StatusLevel.ERROR -> Icons.Filled.ErrorOutline
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("txtStatus")
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Device label (binding tag `labelDeviceName`); honest when no device is selected. */
@Composable
fun DeviceLabel(label: String?, modifier: Modifier = Modifier) {
    val text = if (label == null) {
        stringResource(R.string.device_none)
    } else {
        stringResource(R.string.device_label, label)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier
            .padding(vertical = 4.dp)
            .testTag("labelDeviceName"),
    )
}
