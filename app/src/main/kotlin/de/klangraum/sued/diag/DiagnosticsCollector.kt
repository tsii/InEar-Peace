package de.klangraum.sued.diag

import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange

/** Fixed transport labels; arbitrary transport strings are not accepted. */
enum class TransportLabel(val label: String) {
    SIMULATION("Simulation"),
    BLUETOOTH_LE("Bluetooth LE"),
    BLUETOOTH_CLASSIC("Bluetooth Classic"),
    UNKNOWN("Unknown"),
}

/** Error categories used in the export; no free-text error payloads exist. */
enum class ErrorCategory {
    UNSUPPORTED_MODEL,
    EQ_UNSUPPORTED,
    NOT_CONNECTED,
    DISCONNECTED,
    READ_FAILED,
    WRITE_FAILED,
    TIMEOUT,
    STALE_RESPONSE,
    DUPLICATE_EVENT,
    EXTERNAL_CHANGE,
    PROTOCOL_ERROR,
    UNKNOWN,
}

/** Timeline event kinds; labels are generated from this enum at export. */
enum class TimelineEventType {
    SESSION_STARTED,
    CONNECTED,
    DISCONNECTED,
    CAPABILITIES,
    TARGET_SET,
    WRITE_ACKNOWLEDGED,
    WRITE_FAILED,
    READ_CONFIRMED,
    CONFIRMATION,
    EXTERNAL_CHANGE,
    ERROR,
    NOTE,
}

/** Non-identifying device capabilities. */
data class DiagCapabilities(
    val awarenessControl: Boolean,
    val eqControl: Boolean,
    val eqAffectsAmbientKnown: Boolean,
)

/**
 * Non-identifying per-field values. This is the only value payload in the
 * diagnostics model: no device id, label, MAC, serial, key, or raw bytes.
 */
data class FieldValues(
    val mode: Mode?,
    val attenuation: Int?,
    val eq: Map<EqBand, Int>,
)

/** One timeline entry; all timestamps are UTC epoch milliseconds. */
data class TimelineEntry(
    val utcEpochMs: Long,
    val type: TimelineEventType,
    val fields: FieldValues? = null,
    val error: ErrorCategory? = null,
    val confirmedAtUtcMs: Long? = null,
)

/**
 * Soll/Ist record: [target] is what the app requested; [actual] stays null
 * until a read-back confirms it. The two are never merged.
 */
data class TargetActualRecord(
    val target: FieldValues,
    val targetAtUtcMs: Long,
    val actual: FieldValues? = null,
    val confirmedAtUtcMs: Long? = null,
) {
    val confirmationLatencyMs: Long?
        get() = if (actual != null && confirmedAtUtcMs != null) {
            confirmedAtUtcMs - targetAtUtcMs
        } else {
            null
        }
}

/** One categorized error occurrence. */
data class ErrorRecord(
    val utcEpochMs: Long,
    val category: ErrorCategory,
)

/**
 * Immutable, exportable diagnostics snapshot.
 *
 * Redaction is enforced by construction: there is no field for a MAC address,
 * device name, serial number, key, raw payload, or audio. A caller may hand a
 * device label to [DiagnosticsCollector.recordDeviceLabel]; only the fact that
 * a label was supplied is retained, never its content.
 */
data class DiagnosticsSnapshot(
    val formatVersion: Int,
    val generatedAtUtcMs: Long,
    val appVersion: String?,
    val transport: TransportLabel,
    val firmware: String?,
    val capabilities: DiagCapabilities?,
    val timeline: List<TimelineEntry>,
    val targetActual: List<TargetActualRecord>,
    val errors: List<ErrorRecord>,
    val confirmationTimesUtcMs: List<Long>,
    val deviceLabelSupplied: Boolean,
)

/** Injectable UTC clock for deterministic tests. */
fun interface DiagClock {
    fun nowEpochMs(): Long

    companion object {
        val SYSTEM = DiagClock { System.currentTimeMillis() }
    }
}

/**
 * Collects the diagnostics timeline and Soll/Ist records for one export.
 *
 * Only anonymized inputs are retained. The collector has no raw-payload,
 * device-name, MAC, serial, or key input; device labels are deliberately
 * discarded at the API boundary.
 */
class DiagnosticsCollector(
    private val clock: DiagClock = DiagClock.SYSTEM,
) {
    private var appVersion: String? = null
    private var transport: TransportLabel = TransportLabel.UNKNOWN
    private var firmware: String? = null
    private var capabilities: DiagCapabilities? = null
    private var deviceLabelSupplied = false

    private val timeline = mutableListOf<TimelineEntry>()
    private val targetActual = mutableListOf<TargetActualRecord>()
    private val errors = mutableListOf<ErrorRecord>()
    private val confirmationTimes = mutableListOf<Long>()

    /** Starts a session with fixed, non-identifying metadata. */
    fun beginSession(
        transport: TransportLabel,
        firmware: String? = null,
        capabilities: DiagCapabilities? = null,
        appVersion: String? = null,
    ) {
        this.transport = transport
        this.firmware = firmware?.takeIf { it.isNotBlank() }
        this.capabilities = capabilities
        this.appVersion = appVersion?.takeIf { it.isNotBlank() }
        timeline += TimelineEntry(clock.nowEpochMs(), TimelineEventType.SESSION_STARTED)
    }

    fun setAppVersion(appVersion: String?) {
        this.appVersion = appVersion?.takeIf { it.isNotBlank() }
    }

    fun setTransport(transport: TransportLabel) {
        this.transport = transport
    }

    fun setFirmware(firmware: String?) {
        this.firmware = firmware?.takeIf { it.isNotBlank() }
    }

    fun setCapabilities(capabilities: DiagCapabilities?) {
        this.capabilities = capabilities
        timeline += TimelineEntry(
            clock.nowEpochMs(),
            TimelineEventType.CAPABILITIES,
        )
    }

    /**
     * Accepts a device label only to discard it. No label content is stored or
     * exported; this method exists so callers cannot accidentally route a
     * label into the diagnostics model.
     */
    fun recordDeviceLabel(@Suppress("UNUSED_PARAMETER") rawLabel: String) {
        deviceLabelSupplied = true
    }

    fun recordConnected() {
        timeline += TimelineEntry(clock.nowEpochMs(), TimelineEventType.CONNECTED)
    }

    fun recordDisconnected() {
        timeline += TimelineEntry(clock.nowEpochMs(), TimelineEventType.DISCONNECTED)
    }

    /** Records the Soll side of a write; the Ist side stays unconfirmed. */
    fun recordTarget(change: ProfileChange) {
        recordTarget(change.mode, change.attenuation, change.eq)
    }

    fun recordTarget(mode: Mode?, attenuation: Int?, eq: Map<EqBand, Int>) {
        val target = FieldValues(mode, attenuation, eq.toMap())
        val now = clock.nowEpochMs()
        targetActual += TargetActualRecord(target = target, targetAtUtcMs = now)
        timeline += TimelineEntry(now, TimelineEventType.TARGET_SET, fields = target)
    }

    /**
     * Records the Ist side from a device reading. Only mode/attenuation/EQ are
     * copied; [DeviceReading.deviceId] is deliberately ignored.
     */
    fun recordActual(
        reading: DeviceReading,
        confirmedAtUtcMs: Long = clock.nowEpochMs(),
    ) {
        recordActual(
            fields = FieldValues(
                mode = reading.mode,
                attenuation = reading.attenuation,
                eq = reading.eq.toMap(),
            ),
            confirmedAtUtcMs = confirmedAtUtcMs,
        )
    }

    /** Records the Ist side and completes the oldest unconfirmed Soll record. */
    fun recordActual(
        fields: FieldValues,
        confirmedAtUtcMs: Long = clock.nowEpochMs(),
    ) {
        val index = targetActual.indexOfLast { it.actual == null }
        if (index >= 0) {
            val open = targetActual[index]
            targetActual[index] = open.copy(
                actual = fields,
                confirmedAtUtcMs = confirmedAtUtcMs,
            )
        }
        confirmationTimes += confirmedAtUtcMs
        timeline += TimelineEntry(
            utcEpochMs = clock.nowEpochMs(),
            type = TimelineEventType.READ_CONFIRMED,
            fields = fields,
            confirmedAtUtcMs = confirmedAtUtcMs,
        )
    }

    /** Records a write acknowledgement; success is not an Ist confirmation. */
    fun recordWriteAcknowledged(success: Boolean, errorCategory: ErrorCategory? = null) {
        if (success) {
            timeline += TimelineEntry(
                clock.nowEpochMs(),
                TimelineEventType.WRITE_ACKNOWLEDGED,
            )
        } else {
            val category = errorCategory ?: ErrorCategory.WRITE_FAILED
            timeline += TimelineEntry(
                clock.nowEpochMs(),
                TimelineEventType.WRITE_FAILED,
                error = category,
            )
            recordError(category)
        }
    }

    fun recordConfirmation(confirmedAtUtcMs: Long = clock.nowEpochMs()) {
        confirmationTimes += confirmedAtUtcMs
        timeline += TimelineEntry(
            clock.nowEpochMs(),
            TimelineEventType.CONFIRMATION,
            confirmedAtUtcMs = confirmedAtUtcMs,
        )
    }

    fun recordExternalChange(fields: FieldValues) {
        timeline += TimelineEntry(
            clock.nowEpochMs(),
            TimelineEventType.EXTERNAL_CHANGE,
            fields = fields,
        )
    }

    fun recordError(category: ErrorCategory) {
        val now = clock.nowEpochMs()
        errors += ErrorRecord(now, category)
        timeline += TimelineEntry(now, TimelineEventType.ERROR, error = category)
    }

    fun recordNote() {
        timeline += TimelineEntry(clock.nowEpochMs(), TimelineEventType.NOTE)
    }

    /** Immutable snapshot for the exporter; generated at call time (UTC). */
    fun snapshot(): DiagnosticsSnapshot = DiagnosticsSnapshot(
        formatVersion = DiagnosticsExporter.FORMAT_VERSION,
        generatedAtUtcMs = clock.nowEpochMs(),
        appVersion = appVersion,
        transport = transport,
        firmware = firmware,
        capabilities = capabilities,
        timeline = timeline.toList(),
        targetActual = targetActual.toList(),
        errors = errors.toList(),
        confirmationTimesUtcMs = confirmationTimes.toList(),
        deviceLabelSupplied = deviceLabelSupplied,
    )

    companion object {
        /** Maps a simulator error to the diagnostics error category. */
        fun categoryFor(code: de.klangraum.sued.sim.SimErrorCode): ErrorCategory = when (code) {
            de.klangraum.sued.sim.SimErrorCode.WRONG_MODEL -> ErrorCategory.UNSUPPORTED_MODEL
            de.klangraum.sued.sim.SimErrorCode.EQ_UNSUPPORTED -> ErrorCategory.EQ_UNSUPPORTED
            de.klangraum.sued.sim.SimErrorCode.NOT_CONNECTED -> ErrorCategory.NOT_CONNECTED
            de.klangraum.sued.sim.SimErrorCode.WRITE_REJECTED -> ErrorCategory.WRITE_FAILED
        }
    }
}