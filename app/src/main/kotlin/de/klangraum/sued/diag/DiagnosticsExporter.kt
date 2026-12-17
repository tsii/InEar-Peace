package de.klangraum.sued.diag

import de.klangraum.sued.core.EqBand
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Builds the human- and machine-readable diagnostics document on demand.
 *
 * The exporter is a pure formatter over [DiagnosticsSnapshot]. It never sees
 * device labels, MAC addresses, serials, keys, raw payloads, or audio because
 * those values do not exist in the snapshot model (redaction by construction,
 * not output filtering). See FORMAT.md for the format specification.
 */
class DiagnosticsExporter {

    fun export(snapshot: DiagnosticsSnapshot): String {
        val b = StringBuilder()
        b.append("Klangraum Süd — Diagnostics Export\n")
        b.append("format=").append(FORMAT_NAME).append('\n')
        b.append("formatVersion=").append(snapshot.formatVersion).append('\n')
        b.append("appVersion=").append(snapshot.appVersion ?: "unknown").append('\n')
        b.append("generatedUtc=").append(utc(snapshot.generatedAtUtcMs)).append('\n')
        b.append("transport=").append(snapshot.transport.name).append('\n')
        b.append("transportLabel=").append(snapshot.transport.label).append('\n')
        b.append("firmware=").append(snapshot.firmware ?: "unknown").append('\n')
        b.append("capabilities=").append(formatCapabilities(snapshot.capabilities)).append('\n')
        b.append("deviceLabels=")
            .append(if (snapshot.deviceLabelSupplied) "discarded" else "not-collected")
            .append('\n')

        b.append("\n[timeline]\n")
        if (snapshot.timeline.isEmpty()) {
            b.append("none\n")
        } else {
            snapshot.timeline.forEach { entry ->
                b.append(utc(entry.utcEpochMs))
                b.append(" event=").append(entry.type.name)
                entry.fields?.let { b.append(' ').append(formatFields(it)) }
                entry.error?.let { b.append(" error=").append(it.name) }
                entry.confirmedAtUtcMs?.let { b.append(" confirmedUtc=").append(utc(it)) }
                b.append('\n')
            }
        }

        b.append("\n[target-vs-actual]\n")
        if (snapshot.targetActual.isEmpty()) {
            b.append("none\n")
        } else {
            snapshot.targetActual.forEachIndexed { index, record ->
                b.append("record=").append(index + 1)
                b.append(" targetUtc=").append(utc(record.targetAtUtcMs))
                b.append(" confirmedUtc=")
                    .append(record.confirmedAtUtcMs?.let(::utc) ?: "?")
                b.append(" latencyMs=")
                    .append(record.confirmationLatencyMs?.toString() ?: "?")
                b.append('\n')
                appendFieldComparison(b, "mode", record.target.mode?.name, record.actual?.mode?.name)
                appendFieldComparison(
                    b,
                    "attenuation",
                    record.target.attenuation?.toString(),
                    record.actual?.attenuation?.toString(),
                )
                EqBand.entries.forEach { band ->
                    appendFieldComparison(
                        b,
                        "eq." + band.name,
                        record.target.eq[band]?.toString(),
                        record.actual?.eq?.get(band)?.toString(),
                    )
                }
            }
        }

        b.append("\n[errors]\n")
        if (snapshot.errors.isEmpty()) {
            b.append("none\n")
        } else {
            snapshot.errors.forEach { error ->
                b.append(utc(error.utcEpochMs))
                b.append(" category=").append(error.category.name)
                b.append('\n')
            }
        }

        b.append("\n[confirmations]\n")
        if (snapshot.confirmationTimesUtcMs.isEmpty()) {
            b.append("none\n")
        } else {
            snapshot.confirmationTimesUtcMs.forEach { b.append(utc(it)).append('\n') }
        }

        b.append("\n[redaction]\n")
        b.append("deviceLabels=")
            .append(if (snapshot.deviceLabelSupplied) "discarded" else "not-collected")
            .append('\n')
        b.append(
            "statement=No MAC addresses, device names, serial numbers, keys, " +
                "raw payloads, or audio are stored in this document.\n",
        )
        b.append("\nend=").append(FORMAT_NAME).append('\n')
        return b.toString()
    }

    private fun formatCapabilities(capabilities: DiagCapabilities?): String =
        if (capabilities == null) {
            "unknown"
        } else {
            "awarenessControl:" + capabilities.awarenessControl +
                ",eqControl:" + capabilities.eqControl +
                ",eqAffectsAmbientKnown:" + capabilities.eqAffectsAmbientKnown
        }

    private fun formatFields(fields: FieldValues): String {
        val parts = mutableListOf<String>()
        parts += "mode=" + (fields.mode?.name ?: "?")
        parts += "attenuation=" + (fields.attenuation?.toString() ?: "?")
        EqBand.entries.forEach { band ->
            parts += "eq." + band.name + "=" + (fields.eq[band]?.toString() ?: "?")
        }
        return parts.joinToString(" ")
    }

    private fun appendFieldComparison(
        b: StringBuilder,
        name: String,
        target: String?,
        actual: String?,
    ) {
        b.append("  ").append(name)
        b.append(" target=").append(target ?: "?")
        b.append(" actual=").append(actual ?: "?")
        b.append('\n')
    }

    companion object {
        const val FORMAT_VERSION = 1
        const val FORMAT_NAME = "klangraum-diag-v1"

        /** UTC ISO-8601 timestamp with seconds/milliseconds as needed. */
        fun utc(epochMs: Long): String =
            DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(epochMs))
    }
}