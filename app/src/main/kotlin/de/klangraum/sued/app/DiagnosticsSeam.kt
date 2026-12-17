package de.klangraum.sued.app

import android.content.Context

/**
 * WS5c integration seam for diagnostics export.
 *
 * Implementations must not include MAC addresses, device names, serials, keys,
 * or raw payloads. The app shell ships a minimal local fallback exporter until
 * WS5c registers its collector/exporter.
 */
fun interface DiagnosticsExporter {
    /** Export diagnostics for [state]; returns the file path or null. */
    fun export(context: Context, state: AppUiState): String?
}