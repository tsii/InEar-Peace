package de.klangraum.sued.data

import android.content.Context
import de.klangraum.sued.sim.SimEqState
import de.klangraum.sued.sim.SimMode
import de.klangraum.sued.sim.SimSettings
import de.klangraum.sued.sim.SimSettingsStore

/**
 * WS5b implementation of the WS5c [SimSettingsStore] seam.
 *
 * Simulated headphone settings live in the separate `klangraum_sim`
 * SharedPreferences namespace, never in the live-mode state namespace.
 */
class SharedPreferencesSimSettingsStore(context: Context) : SimSettingsStore {

    private val prefs = context.applicationContext
        .getSharedPreferences(StateStore.PREFS_SIM, Context.MODE_PRIVATE)

    override fun load(): SimSettings? {
        if (!prefs.contains(KEY_MODE)) return null
        val mode = prefs.getString(KEY_MODE, null)
            ?.let { runCatching { SimMode.valueOf(it) }.getOrNull() }
            ?: return null
        return SimSettings(
            mode = mode,
            attenuation = prefs.getInt(KEY_ATTENUATION, 0),
            eq = SimEqState(
                bass = prefs.getInt(KEY_EQ_BASS, 0),
                mid = prefs.getInt(KEY_EQ_MID, 0),
                treble = prefs.getInt(KEY_EQ_TREBLE, 0),
            ),
        )
    }

    override fun save(settings: SimSettings) {
        prefs.edit()
            .putString(KEY_MODE, settings.mode.name)
            .putInt(KEY_ATTENUATION, settings.attenuation)
            .putInt(KEY_EQ_BASS, settings.eq.bass)
            .putInt(KEY_EQ_MID, settings.eq.mid)
            .putInt(KEY_EQ_TREBLE, settings.eq.treble)
            .apply()
    }

    private companion object {
        const val KEY_MODE = "sim_device_mode"
        const val KEY_ATTENUATION = "sim_device_attenuation"
        const val KEY_EQ_BASS = "sim_device_eq_bass"
        const val KEY_EQ_MID = "sim_device_eq_mid"
        const val KEY_EQ_TREBLE = "sim_device_eq_treble"
    }
}