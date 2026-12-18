package de.klangraum.sued.transport

/** Parsed `[31.10]` audio settings: `[cnc, autoCNC, spatial, wind, anc]` (r02 §3.4). */
data class BmapAudioSettings(
    val cnc: Int,
    val autoCnc: Boolean,
    val spatial: Int,
    val wind: Int,
    val anc: Int,
)

/** One `[1.7]` EQ group: `[min, max, current, bandId]`, all signed int8 (r02 §2). */
data class BmapEqBand(
    val bandId: Int,
    val min: Int,
    val max: Int,
    val current: Int,
)

/** `[0.3]` product id payload: 2-byte big-endian id + optional variant (r02 §5.2). */
data class BmapProductId(
    val productId: Int,
    val variant: Int?,
)

/**
 * Parsed `[31.6]` ModeConfig STATUS (48 bytes) for one AudioModes slot
 * (pybmap parse_mode_config_48; verified against firmware 4.9.30):
 * `[0]` index, `[3]` editable, `[4]` configured, `[6..37]` name (32 bytes,
 * null-padded), `[42]` cncLevel 0..10, `[43]` autoCNC, `[44]` spatial,
 * `[46]` windBlock, `[47]` ancToggle.
 */
data class BmapModeConfig(
    val index: Int,
    val editable: Boolean,
    val configured: Boolean,
    val name: String,
    val cnc: Int,
    val autoCnc: Boolean,
    val spatial: Int,
    val windBlock: Boolean,
    val ancToggle: Boolean,
)

/**
 * Payload parsers for the live path. Pure functions; all multi-byte integers
 * are big-endian (r02 §1.1). Sources are cited per parser.
 */
object BmapParsers {
    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF

    /** Signed int8 two's complement (r02 §2 rule 3; parsers.py:L80). */
    private fun ByteArray.s(index: Int): Int = this[index].toInt()

    private fun ByteArray.ascii(): String? =
        runCatching { String(this, Charsets.US_ASCII) }.getOrNull()

    /** `[0.1]` BMAP version STATUS payload, e.g. B01 `"1.2.0"` (r01 §2.4). */
    fun version(payload: ByteArray): String? =
        payload.ascii()?.trimEnd('\u0000')?.takeIf { it.isNotBlank() }

    /**
     * `[1.2]` product name: first byte is a flag, the name follows
     * (Parsers.kt:L36; capture `"1.2": "00466172676f"` = flag 0 + "Fargo").
     * The name is user-writable, so the identity gate treats it as a required
     * non-empty field, not as a model constant (BmapConnection.kt:L241 setName).
     */
    fun productName(payload: ByteArray): String? {
        if (payload.size <= 1) return null
        return runCatching {
            String(payload, 1, payload.size - 1, Charsets.UTF_8).trimEnd('\u0000')
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /**
     * `[0.3]` product id: bytes 0-1 big-endian, byte 2 variant
     * (r02 §5.2; capture `"0.3": "408201"` for wolverine 0x4082 variant 1).
     * edith is 0x4062 [E] (catalog.py:L66; qc_ultra2_earbuds.py:L22).
     */
    fun productId(payload: ByteArray): BmapProductId? {
        if (payload.size < 2) return null
        val id = (payload.u(0) shl 8) or payload.u(1)
        val variant = if (payload.size >= 3) payload.u(2) else null
        return BmapProductId(id, variant)
    }

    /**
     * `[4.5]` device info product id: `[mac(6), flags, b7, b8, ...]`.
     * flags bit 2 = isBoseProduct; bytes 7-8 are the big-endian product id
     * (Parsers.kt:L245-274; r02 §5.2 item 1).
     */
    fun productIdFromDeviceInfo(payload: ByteArray): Int? {
        if (payload.size < 9) return null
        val flags = payload.u(6)
        val isBose = (flags ushr 2) and 1 == 1
        if (!isBose) return null
        return (payload.u(7) shl 8) or payload.u(8)
    }

    /**
     * `[31.3]` current mode index. `0xff` = no mode active (buds in case) and
     * is treated as unknown, never as a slot (r01 §9; PROTOCOL.md:L222-224).
     * Returns null for an empty payload or 0xff.
     */
    fun modeIndex(payload: ByteArray): Int? {
        if (payload.isEmpty()) return null
        val value = payload.u(0)
        return if (value == 0xFF) null else value
    }

    /** `[31.10]` 5-byte live settings register (r02 §3.4; Parsers.kt:L201-208). */
    fun audioSettings(payload: ByteArray): BmapAudioSettings? {
        if (payload.size < 5) return null
        return BmapAudioSettings(
            cnc = payload.u(0),
            autoCnc = payload.u(1) != 0,
            spatial = payload.u(2),
            wind = payload.u(3),
            anc = payload.u(4),
        )
    }

    /**
     * `[31.6]` ModeConfig STATUS (48 bytes; pybmap parse_mode_config_48).
     * Returns null for short payloads or an out-of-range cnc level.
     */
    fun modeConfig(payload: ByteArray): BmapModeConfig? {
        if (payload.size < 48) return null
        val cnc = payload.u(42)
        if (cnc > BmapAudioSettingsBuilder.MAX_CNC) return null
        return BmapModeConfig(
            index = payload.u(0),
            editable = payload.u(3) != 0,
            configured = payload.u(4) != 0,
            name = String(payload, 6, 32, Charsets.UTF_8).trimEnd('\u0000'),
            cnc = cnc,
            autoCnc = payload.u(43) != 0,
            spatial = payload.u(44),
            windBlock = payload.u(46) != 0,
            ancToggle = payload.u(47) != 0,
        )
    }

    /**
     * `[1.7]` EQ groups `[min, max, current, bandId]` (r02 §2; Parsers.kt:L40-55).
     *
     * - values are signed int8 two's complement;
     * - bands are keyed by `bandId`, NOT by group order (r02 §2 rule 2);
     * - no band-count field: groups repeat until fewer than 4 bytes remain
     *   (r02 §2 rule 5);
     * - per-group min/max are protocol data: reject min > max or
     *   current outside [min,max] (r02 §2 rule 8). Returns null if any
     *   complete group is invalid; trailing partial bytes are ignored.
     */
    fun eqBands(payload: ByteArray): List<BmapEqBand>? {
        val bands = mutableListOf<BmapEqBand>()
        var i = 0
        while (i + 3 < payload.size) {
            val min = payload.s(i)
            val max = payload.s(i + 1)
            val current = payload.s(i + 2)
            val bandId = payload.u(i + 3)
            if (min > max || current < min || current > max) return null
            bands.add(BmapEqBand(bandId = bandId, min = min, max = max, current = current))
            i += 4
        }
        return bands
    }

    /**
     * `[9.2]` NotificationByFblock mask (r02 §1.2; PROTOCOL.md:L227-256).
     * Accepts the 4-byte echoed bitset, or the 5-byte `[mode][bitset]` form.
     * Returns the big-endian 32-bit mask (bit index = fblock id).
     */
    fun notificationMask(payload: ByteArray): Long? {
        val offset = when {
            payload.size >= 5 && payload.u(0) in 0..2 -> 1
            payload.size >= 4 -> 0
            else -> return null
        }
        var mask = 0L
        for (i in 0 until 4) {
            mask = (mask shl 8) or payload.u(offset + i).toLong()
        }
        return mask
    }
}