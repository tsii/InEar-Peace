package de.klangraum.sued.core

/**
 * Logical value model of the Klangraum Süd core layer.
 *
 * Pure JVM, transport-agnostic: no BMAP bytes, no Android types. The physical
 * mapping happens in a later adapter behind [DevicePort].
 */

/** Logical transparency levels (0 = off is a separate state, never level 0 of the slider). */
object Levels {
    const val MIN_ACTIVE = 1
    const val MAX_ACTIVE = 10
}

/** Device operating mode. */
enum class Mode { MUSIC, AWARENESS }

/** Customizable EQ bands (bass / mid / treble). */
enum class EqBand { BASS, MID, TREBLE }

/**
 * The four app-controlled EQ profiles (bass/mid/treble), per docs/SPEC-core.md.
 * `letter` is the short trace/UI symbol ("N", "S").
 */
enum class EqProfile(val bass: Int, val mid: Int, val treble: Int, val letter: String) {
    NEUTRAL(0, 0, 0, "N"),
    SPRACHE(-2, 2, 1, "S"),
    WENIGER_DROEHNEN(-3, 0, 0, "D"),
    SANFTE_HOEHEN(0, 0, -2, "H");

    val bands: Map<EqBand, Int> =
        mapOf(EqBand.BASS to bass, EqBand.MID to mid, EqBand.TREBLE to treble)

    companion object {
        /** Profile whose bands exactly match [bands], or null if unknown. */
        fun forBands(bands: Map<EqBand, Int>): EqProfile? = entries.firstOrNull { it.bands == bands }
    }
}

/** Classification of a device profile reading. */
enum class ProfileKind {
    /** Personal music state ("M"). */
    PERSONAL_MUSIC,

    /** Any foreign music state ("X"). */
    FOREIGN_MUSIC,

    /** App-applied awareness state ("nN" / "nS"). */
    AWARENESS,
}

/**
 * One confirmed reading of the device profile. [attenuation] is null while the
 * device is in music mode. [kind] is derived by the port/adapter (the device
 * knows whether the current music state is the user's personal one).
 */
data class DeviceReading(
    val deviceId: String,
    val mode: Mode,
    val attenuation: Int?,
    val eq: Map<EqBand, Int>,
    val kind: ProfileKind,
)

/**
 * One logical profile change at the device port. Fields are separable per
 * SPEC-core rule 10: null mode / null attenuation / empty eq mean "leave this
 * field unchanged", so a restore can revert mode/attenuation without touching
 * a foreign-controlled EQ.
 */
data class ProfileChange(
    val mode: Mode? = null,
    val attenuation: Int? = null,
    val eq: Map<EqBand, Int> = emptyMap(),
) {
    /** True if [reading] reflects every field this change writes. */
    fun matches(reading: DeviceReading): Boolean {
        if (mode != null && reading.mode != mode) return false
        if (attenuation != null && reading.attenuation != attenuation) return false
        if (eq.isNotEmpty() && reading.eq != eq) return false
        return true
    }
}

/**
 * Data that must survive process loss (COLD): device identity, the restore
 * snapshot of the current activation, the last app-applied profile change and
 * whether a foreign EQ change excluded the EQ from the restore.
 */
data class DurableState(
    val deviceId: String?,
    val snapshot: DeviceReading?,
    val lastAppWrite: ProfileChange?,
    val eqForeign: Boolean = false,
)
