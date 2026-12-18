package de.klangraum.sued.app

import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile

/** Connection state as shown by the UI (status is never communicated by color alone). */
enum class ConnectionState {
    /** No target device selected/known yet. */
    NO_DEVICE,

    /** BLUETOOTH_CONNECT not granted (concrete cause + retry shown). */
    NEEDS_PERMISSION,

    /** Connection attempt in progress. */
    CONNECTING,

    /** Control channel confirmed by harmless identity + status read. */
    CONNECTED,

    /** Target device selected, currently not connected. */
    DISCONNECTED,

    /** Bluetooth unavailable on the phone. */
    OFFLINE,

    /** Wrong model / insufficient identity — no setting changes allowed. */
    UNSUPPORTED,

    /** Connection or protocol error (cause recorded). */
    ERROR,
}

/** Capabilities of the connected device, taken from the harmless status query. */
data class DeviceCapabilities(
    val awarenessControl: Boolean = false,
    val eqControl: Boolean = false,
    /** Whether EVIDENCE exists that the device EQ affects the ambient path. If false,
     *  the UI must label the control honestly as "Geräte-EQ" with a visible hint. */
    val eqAffectsAmbientKnown: Boolean = false,
)

/** Simulator fault cases, reproducible from the diagnostics area (client brief §5). */
enum class SimFault {
    WRONG_MODEL,
    NO_EQ,
    DISCONNECT,
    RECONNECT,
    PERSISTENT_SETTINGS,
    DELAYED_RESPONSE,
    EXTERNAL_CHANGE,
    FAILED_RESTORE,
}

/** One bonded candidate device offered for the conscious device selection. */
data class DeviceCandidate(
    val identityHash: String,
    val label: String,
    /** Metadata matches the QC Ultra Earbuds 2nd gen; the WS4 identity query stays authoritative. */
    val matchesModel: Boolean,
)

/** Single UI-facing state. One source of truth for MainActivity, tile dialog, and tiles. */
data class AppUiState(
    val connection: ConnectionState = ConnectionState.NO_DEVICE,
    val deviceLabel: String? = null,
    /** Bonded candidates when no target was auto-selected (multiple matching devices). */
    val deviceCandidates: List<DeviceCandidate> = emptyList(),
    val isSimulator: Boolean = false,
    val capabilities: DeviceCapabilities = DeviceCapabilities(),
    val eqConsentGranted: Boolean = false,
    /** User intent 0..10; 0 = "Aus · Musik wie zuvor" (separate logical state). */
    val intentLevel: Int = 0,
    /** Preselected app-controlled EQ profile (Neutral after every conscious launcher open). */
    val preselectedProfile: EqProfile = EqProfile.NEUTRAL,
    /** User's custom 3-band EQ draft (stored, never auto-activated). */
    val customEq: Map<EqBand, Int> = mapOf(EqBand.BASS to 0, EqBand.MID to 0, EqBand.TREBLE to 0),
    /** Requested level not yet confirmed by read-back (null = none pending). */
    val requestedLevel: Int? = null,
    /** Level confirmed by reading the device back (null = unknown, e.g. after disconnect). */
    val confirmedLevel: Int? = null,
    /** True while a restore is open ("Aus · Rückkehr offen" + "Erneut versuchen"). */
    val restoreOpen: Boolean = false,
    /** Transient message shown once (info/error). */
    val message: String? = null,
    /** Concrete error cause for the diagnostics area (never MAC/name/serial). */
    val errorCause: String? = null,
)

/**
 * All UI and tile entry points.
 *
 * The six functions with client-mandated EXACT signatures — [onLauncherOpen], [setLevel],
 * [switchOff], [onDeviceSessionStarted], [applySpeech], [retryRestore] — are part of the
 * regular event path (no test hooks, no extra parameters, block bodies). Every caller
 * (MainActivity, tile dialog, both TileServices) goes through this interface.
 */
interface KlangraumActions {
    /** Conscious launcher call: exactly once per open; app-controlled EQ profile → Neutral. */
    fun onLauncherOpen()

    /** Conscious level selection 0..10 (slider, ± buttons; 0 = the off path). */
    fun setLevel(level: Int)

    /** Preset "Sprache". */
    fun applySpeech()

    /** Direct off (off tile single tap, off button, dialog off, slider 0). */
    fun switchOff()

    /** Manual retry of an open restore. */
    fun retryRestore()

    /** Called when a device session starts (real or simulated); regular path. */
    fun onDeviceSessionStarted()

    /** Preset selection: Neutral / Weniger Dröhnen / Sanfte Höhen (Sprache via [applySpeech]). */
    fun applyPreset(profile: EqProfile)

    /** Custom EQ draft editing (never auto-activated). */
    fun setCustomEq(band: EqBand, value: Int)

    /** Reset the custom EQ draft to 0/0/0. */
    fun resetCustomEq()

    /**
     * Consciously activate the stored custom EQ draft on the device (amendment
     * 2026-12-17). Uses the same consent-gated EQ write path as presets; the
     * draft is never activated automatically and [resetCustomEq] stays
     * draft-only. No-op without an active session or EQ consent.
     */
    fun applyCustomEq()

    /**
     * User-action entry point for adding both Quick Settings tiles (amendment
     * 2026-12-17). On API 33+ this asks the system via
     * StatusBarManager.requestAddTileService from the foreground activity; on
     * older systems, decline or error it surfaces the honest manual
     * edit-view instructions instead. Never re-prompts on its own.
     */
    fun requestAddTiles()

    /** "Meine Bose verbinden": conscious connect incl. permission flow. */
    fun requestConnect()

    /** Conscious selection of a bonded candidate from the device list; connects to it. */
    fun selectDevice(identityHash: String)

    /** "Verbindung prüfen": read-only diagnostic, no profile change. */
    fun checkConnection()

    /** Explicit consent that the device EQ may be written (required before any EQ write). */
    fun grantEqConsent()

    /** Simulator selection — only from the diagnostics area, never default, clearly marked. */
    fun selectSimulator(enabled: Boolean)

    /** Fault injection into the simulator (diagnostics area only). */
    fun injectSimFault(fault: SimFault)

    /** Local diagnostics export on explicit user action; returns the file path or null. */
    fun exportDiagnostics(): String?

    /** Dismiss the transient [AppUiState.message]. */
    fun dismissMessage()
}
