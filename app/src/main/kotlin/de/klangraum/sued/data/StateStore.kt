package de.klangraum.sued.data

import android.content.Context
import android.content.SharedPreferences
import de.klangraum.sued.app.SimFault
import de.klangraum.sued.core.DurableState
import de.klangraum.sued.core.EqBand

/**
 * SharedPreferences-backed app state (WS5b).
 *
 * Storage rules:
 *  - The selected device is persisted only as a SHA-256 identity hash
 *    ([KEY_SELECTED_DEVICE_HASH]); the raw Bluetooth MAC address is never
 *    written here. The bonded-device registry resolves the hash back to the
 *    user's own paired device at runtime.
 *  - The durable controller snapshot may contain the transport's logical
 *    device id. App-private storage of the user's own paired-device identity is
 *    acceptable for function; diagnostics exports must never contain it (or a
 *    MAC/name/serial) — see AppViewModel.exportDiagnostics.
 *  - Simulator state lives in a separate SharedPreferences namespace
 *    ([PREFS_SIM]) so simulated values can never leak into live mode.
 */
class StateStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_STATE, Context.MODE_PRIVATE)

    private val simPrefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_SIM, Context.MODE_PRIVATE)

    var eqConsentGranted: Boolean
        get() = prefs.getBoolean(KEY_EQ_CONSENT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_EQ_CONSENT, value).apply()
        }

    /** SHA-256 of the selected bonded device address; never the raw address. */
    var selectedDeviceHash: String?
        get() = prefs.getString(KEY_SELECTED_DEVICE_HASH, null)
        set(value) {
            prefs.edit().putString(KEY_SELECTED_DEVICE_HASH, value).apply()
        }

    var customEq: Map<EqBand, Int>
        get() = mapOf(
            EqBand.BASS to prefs.getInt(KEY_CUSTOM_BASS, 0),
            EqBand.MID to prefs.getInt(KEY_CUSTOM_MID, 0),
            EqBand.TREBLE to prefs.getInt(KEY_CUSTOM_TREBLE, 0),
        )
        set(value) {
            prefs.edit()
                .putInt(KEY_CUSTOM_BASS, value[EqBand.BASS] ?: 0)
                .putInt(KEY_CUSTOM_MID, value[EqBand.MID] ?: 0)
                .putInt(KEY_CUSTOM_TREBLE, value[EqBand.TREBLE] ?: 0)
                .apply()
        }

    /** Durable controller snapshot (deviceId + restore baseline + last app write). */
    fun loadDurable(): DurableState? =
        DurableCodec.decode(prefs.getString(KEY_DURABLE_SNAPSHOT, null))

    fun saveDurable(state: DurableState?) {
        prefs.edit().apply {
            if (state == null) {
                remove(KEY_DURABLE_SNAPSHOT)
            } else {
                putString(KEY_DURABLE_SNAPSHOT, DurableCodec.encode(state))
            }
        }.apply()
    }

    /**
     * Simulator-scoped durable controller snapshot. Lives only in the separate
     * [PREFS_SIM] namespace so simulated restores can never leak into the
     * real-device namespace (and vice versa).
     */
    fun loadSimDurable(): DurableState? =
        DurableCodec.decode(simPrefs.getString(KEY_SIM_DURABLE_SNAPSHOT, null))

    fun saveSimDurable(state: DurableState?) {
        simPrefs.edit().apply {
            if (state == null) {
                remove(KEY_SIM_DURABLE_SNAPSHOT)
            } else {
                putString(KEY_SIM_DURABLE_SNAPSHOT, DurableCodec.encode(state))
            }
        }.apply()
    }

    /** Simulator selection — only ever set by a conscious diagnostics action. */
    var simulatorEnabled: Boolean
        get() = simPrefs.getBoolean(KEY_SIM_ENABLED, false)
        set(value) {
            simPrefs.edit().putBoolean(KEY_SIM_ENABLED, value).apply()
        }

    var simFaultConfig: Set<SimFault>
        get() {
            val names = simPrefs.getStringSet(KEY_SIM_FAULTS, emptySet()) ?: emptySet()
            return names.mapNotNullTo(linkedSetOf()) { name ->
                runCatching { SimFault.valueOf(name) }.getOrNull()
            }
        }
        set(value) {
            simPrefs.edit()
                .putStringSet(KEY_SIM_FAULTS, value.mapTo(linkedSetOf()) { it.name })
                .apply()
        }

    companion object {
        const val PREFS_STATE = "klangraum_state"
        const val PREFS_SIM = "klangraum_sim"

        private const val KEY_EQ_CONSENT = "eq_consent_granted"
        private const val KEY_SELECTED_DEVICE_HASH = "selected_device_identity_sha256"
        private const val KEY_DURABLE_SNAPSHOT = "durable_controller_snapshot_json"
        private const val KEY_CUSTOM_BASS = "custom_eq_bass"
        private const val KEY_CUSTOM_MID = "custom_eq_mid"
        private const val KEY_CUSTOM_TREBLE = "custom_eq_treble"
        private const val KEY_SIM_ENABLED = "simulator_enabled"
        private const val KEY_SIM_FAULTS = "simulator_fault_config"
        private const val KEY_SIM_DURABLE_SNAPSHOT = "sim_durable_controller_snapshot_json"
    }
}