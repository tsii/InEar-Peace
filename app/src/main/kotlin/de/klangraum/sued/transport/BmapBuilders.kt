package de.klangraum.sued.transport

/** Addresses used by the live path (r01 §5; r02 §2–§4; BmapConnection.kt:L12-42). */
object BmapAddresses {
    val VERSION = BmapAddress(0, 1)
    val PRODUCT_ID = BmapAddress(0, 3)
    val PRODUCT_NAME = BmapAddress(1, 2)
    val DEVICE_INFO = BmapAddress(4, 5)
    val EQ = BmapAddress(1, 7)
    val NOTIFY_BY_FBLOCK = BmapAddress(9, 2)
    val CURRENT_MODE = BmapAddress(31, 3)
    val MODE_CONFIG = BmapAddress(31, 6)
    val GET_ALL_MODES = BmapAddress(31, 1)
    val AUDIO_SETTINGS = BmapAddress(31, 10)
}

/** Request builders. Device id and port are always 0 (r02 §1.1). */
object BmapRequests {
    fun get(address: BmapAddress, payload: ByteArray = ByteArray(0)): BmapFrame =
        BmapFrame(address.fblock, address.function, BmapOperator.GET, payload)

    fun setGet(address: BmapAddress, payload: ByteArray): BmapFrame =
        BmapFrame(address.fblock, address.function, BmapOperator.SETGET, payload)

    fun start(address: BmapAddress, payload: ByteArray = ByteArray(0)): BmapFrame =
        BmapFrame(address.fblock, address.function, BmapOperator.START, payload)
}

/**
 * `[31.10]` AudioModesSettingsConfig builders (r02 §3.4).
 *
 * Payload: `[cnc, autoCNC, spatial, wind, anc]`. The autoCNC byte is ALWAYS 0
 * on writes: the device may report 1, but a write of 1 is rejected with
 * Runtime error 8 on edith [E] (PROTOCOL.md:L190-191; Parsers.kt:L201-208).
 * `spatial`, `wind` and `anc` must be written back as read; edith rejects a
 * changed wind byte [E] (r02 §6 item 3).
 */
object BmapAudioSettingsBuilder {
    const val MIN_CNC = 0
    const val MAX_CNC = 10

    fun build(cnc: Int, spatial: Int, wind: Int, anc: Int): ByteArray {
        require(cnc in MIN_CNC..MAX_CNC) { "cnc out of 0..10: $cnc" }
        require(spatial in 0..2) { "spatial out of range: $spatial" }
        require(wind in 0..1) { "wind out of range: $wind" }
        require(anc in 0..1) { "anc out of range: $anc" }
        return byteArrayOf(
            cnc.toByte(),
            0, // autoCNC: write 0 only (Runtime error 8 otherwise)
            spatial.toByte(),
            wind.toByte(),
            anc.toByte(),
        )
    }
}

/**
 * `[31.6]` ModeConfig SETGET payload (40 bytes) for the app-owned awareness
 * slot on firmware where `GET`/`SETGET [31.10]` answer FuncNotSupp
 * (verified on 4.9.30+g0ad5612).
 *
 * `[0]` index, `[1..2]` prompt (0), `[3..34]` name (32 bytes, null-padded),
 * `[35]` cnc 0..10, `[36]` autoCNC (0), `[37]` spatial (0), `[38]` wind (0),
 * `[39]` ancToggle (1).
 */
object BmapModeConfigBuilder {
    /** Name of the app-owned awareness slot (visible in the Bose app). */
    const val SLOT_NAME = "Klangraum"
    const val MAX_NAME_BYTES = 32

    fun build(slot: Int, cnc: Int, name: String = SLOT_NAME): ByteArray {
        require(slot in 0..0xFF) { "slot out of range: $slot" }
        require(cnc in BmapAudioSettingsBuilder.MIN_CNC..BmapAudioSettingsBuilder.MAX_CNC) {
            "cnc out of range: $cnc"
        }
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        require(nameBytes.size <= MAX_NAME_BYTES) { "mode name too long: ${nameBytes.size}" }
        val payload = ByteArray(40)
        payload[0] = slot.toByte()
        nameBytes.copyInto(payload, 3)
        payload[35] = cnc.toByte()
        payload[36] = 0 // autoCNC: only 0 is accepted
        payload[37] = 0 // spatial: off
        payload[38] = 0 // wind block: off
        payload[39] = 1 // anc toggle
        return payload
    }
}

/**
 * `[1.7]` EQ builders (r02 §4.3). One SETGET per band: `[VALUE, BAND_ID]`.
 * Values are signed int8 two's complement; band ids: 0=Bass, 1=Mid, 2=Treble.
 */
object BmapEqBuilder {
    const val BAND_BASS = 0
    const val BAND_MID = 1
    const val BAND_TREBLE = 2

    fun build(value: Int, bandId: Int): ByteArray {
        require(value in -128..127) { "EQ value not int8: $value" }
        require(bandId in 0..0xFF) { "bandId out of byte range: $bandId" }
        return byteArrayOf(value.toByte(), bandId.toByte())
    }
}

/** `[31.3]` START payload: `[modeIndex, voicePrompt]`, voicePrompt 0 = silent. */
object BmapModeBuilder {
    const val MODE_QUIET = 0
    const val MODE_AWARE = 1

    fun buildStartPayload(modeIndex: Int, voicePrompt: Int = 0): ByteArray {
        require(modeIndex in 0..0xFF) { "mode index out of byte range: $modeIndex" }
        require(voicePrompt in 0..1) { "voicePrompt must be 0 or 1" }
        return byteArrayOf(modeIndex.toByte(), voicePrompt.toByte())
    }
}

/**
 * `[9.2]` NotificationByFblock builder (r02 §1.2; PROTOCOL.md:L227-256 [E]).
 *
 * Payload: `[NotificationBitmask][4-byte big-endian fblock bitset]`, bit index
 * = fblock id (big-endian integer value 2^i). `NotificationBitmask`: 0 =
 * Overwrite, 1 = Enable, 2 = Disable (Parsers.kt NotificationBitmask).
 *
 * The live path subscribes fblocks {1, 2, 5, 31} with Enable:
 * bits 1, 2, 5 land in the LOW mask byte (0x02|0x04|0x20 = 0x26); bit 31 is
 * the top bit of the 32-bit big-endian mask (0x80 in the FIRST mask byte).
 * Hence the mask is `80 00 00 26`, not `00 00 00 26`: fblock 31 is the high
 * bit, while 0x26 is only the low byte. The full payload is `01 80 00 00 26`.
 */
object BmapNotificationBuilder {
    const val MODE_OVERWRITE = 0
    const val MODE_ENABLE = 1
    const val MODE_DISABLE = 2

    /** Fblocks used by the live path: Settings, Status, AudioManagement, AudioModes. */
    val LIVE_FBLOCKS = listOf(1, 2, 5, 31)

    fun build(blocks: List<Int>, mode: Int = MODE_ENABLE): ByteArray {
        require(mode in MODE_OVERWRITE..MODE_DISABLE) { "invalid notification mode: $mode" }
        var mask = 0L
        for (block in blocks) {
            require(block in 0..31) { "fblock out of 0..31: $block" }
            mask = mask or (1L shl block)
        }
        return byteArrayOf(
            mode.toByte(),
            ((mask ushr 24) and 0xFF).toByte(),
            ((mask ushr 16) and 0xFF).toByte(),
            ((mask ushr 8) and 0xFF).toByte(),
            (mask and 0xFF).toByte(),
        )
    }

    /** Mask as a 32-bit value for [blocks] (bit index = fblock id). */
    fun maskOf(blocks: List<Int>): Long {
        var mask = 0L
        for (block in blocks) {
            require(block in 0..31) { "fblock out of 0..31: $block" }
            mask = mask or (1L shl block)
        }
        return mask
    }
}