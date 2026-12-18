package de.klangraum.sued.device.adapter

import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind
import de.klangraum.sued.app.DeviceCapabilities
import de.klangraum.sued.transport.BmapAddress
import de.klangraum.sued.transport.BmapAddresses
import de.klangraum.sued.transport.BmapAudioSettings
import de.klangraum.sued.transport.BmapAudioSettingsBuilder
import de.klangraum.sued.transport.BmapEqBand
import de.klangraum.sued.transport.BmapEqBuilder
import de.klangraum.sued.transport.BmapErrorCode
import de.klangraum.sued.transport.BmapFrame
import de.klangraum.sued.transport.BmapLink
import de.klangraum.sued.transport.BmapModeConfig
import de.klangraum.sued.transport.BmapModeConfigBuilder
import de.klangraum.sued.transport.BmapModeBuilder
import de.klangraum.sued.transport.BmapNotificationBuilder
import de.klangraum.sued.transport.BmapOperator
import de.klangraum.sued.transport.BmapParsers
import de.klangraum.sued.transport.BmapReply
import de.klangraum.sued.transport.BmapRequests
import de.klangraum.sued.transport.BmapTiming
import de.klangraum.sued.transport.ByteChannel
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Identity evidence read before any write (r01 §5). */
data class BoseIdentity(
    val version: String,
    val productName: String,
    val productId: Int,
    val variant: Int?,
)

/** Model policy for the identity gate. */
data class IdentityPolicy(
    val expectedProductId: Int = EDITH_PRODUCT_ID,
    val requireProductName: Boolean = true,
) {
    companion object {
        /** edith = QC Ultra Earbuds 2nd gen (r02 §5.1; catalog.py:L66). */
        const val EDITH_PRODUCT_ID = 0x4062
    }
}

sealed interface ProbeResult {
    data class Success(
        val identity: BoseIdentity,
        val capabilities: DeviceCapabilities,
    ) : ProbeResult

    /** Wrong model or insufficient identity: never write settings. */
    data class Unsupported(val cause: String) : ProbeResult

    /** Transport/link failure before identity could be established. */
    data class Unavailable(val cause: String) : ProbeResult
}

/**
 * [DevicePort] implementation for the edith BMAP live path.
 *
 * The adapter is a blocking translator; WS5b calls it off the UI thread.
 *
 * Identity gate (r01 §5): [connect]/[probe] first read `[0.1]`, `[1.2]` and
 * `[0.3]` (product id 0x4062) plus the harmless mode/audio/EQ status. No write
 * — not even the notification subscription — is issued before the gate
 * passes. A wrong model, a wrong channel (error 20) or incomplete identity
 * leaves the device untouched.
 *
 * Read path: one [requestRead] performs GET [31.3] + GET [31.10] + GET [1.7]
 * and returns a complete [DeviceReading] or null. No partial answer is
 * reported.
 *
 * Write path (binding):
 *  - activation: START [31.3] `[1,0]` unless already aware, then read-modify-
 *    write SETGET [31.10] with `cnc = level`, autoCNC always 0 and
 *    spatial/wind/anc written back as freshly read (edith rejects wind
 *    changes, r02 §6);
 *  - restore: mode back via START [31.3] (baseline mode index), [31.10] RMW
 *    back to the baseline cnc, then per-band SETGET [1.7] back;
 *  - every SETGET/START is correlated by address/operator and then confirmed
 *    by a read-back. A GATT/link ACK alone is never a confirmed state.
 *    On timeout the read-back decides; on an ERROR answer the failure is
 *    never upgraded to success (l08/l10).
 *
 * Classification (binding rule): a reading is AWARENESS when it matches the
 * app's own last-applied write, PERSONAL_MUSIC when it matches the saved
 * baseline snapshot, FOREIGN_MUSIC otherwise. This is how "M/X/nN" works
 * without device magic.
 */
class BoseAdapter(
    private val deviceId: String,
    private val channel: ByteChannel,
    private val timing: BmapTiming = BmapTiming(),
    private val identityPolicy: IdentityPolicy = IdentityPolicy(),
) : DevicePort {

    private val stateLock = Any()

    /**
     * Serializes complete read/write operations. A read must not interleave
     * with another operation's read-modify-write sequence (l12); the core
     * controller is single-threaded, so re-entrant callbacks are safe.
     */
    private val operationLock = ReentrantLock()

    @Volatile
    private var callback: DevicePort.Callback? = null

    @Volatile
    private var link: BmapLink? = null

    @Volatile
    private var connected = false

    /** True for the whole read-modify-write/confirm chain of one write. */
    @Volatile
    private var writeInProgress = false

    @Volatile
    private var generation = 0

    @Volatile
    private var identity: BoseIdentity? = null

    @Volatile
    private var capabilities: DeviceCapabilities = DeviceCapabilities()

    /** Identity established by the last successful probe, or null. */
    val currentIdentity: BoseIdentity?
        get() = identity

    /** Capabilities from the harmless identity/status query. */
    val currentCapabilities: DeviceCapabilities
        get() = capabilities

    @Volatile
    var lastFailure: String? = null
        private set

    /** True when the last failure is an UNSUPPORTED-equivalent identity result. */
    @Volatile
    var unsupported: Boolean = false
        private set

    /** Saved baseline snapshot used for classification and restore. */
    @Volatile
    var baselineSnapshot: DeviceReading? = null
        private set

    /** The app's own last confirmed write, used for classification. */
    @Volatile
    var lastAppliedChange: ProfileChange? = null
        private set

    private var baselineModeIndex: Int? = null
    private var baselineAudio: BmapAudioSettings? = null

    /**
     * True while an activation/restore epoch owns the baseline. Prevents a
     * read after a failed/partial write from adopting the damaged state as
     * the new personal baseline (l08/l12).
     */
    private var baselineLocked = false
    private var lastModeIndex: Int? = null
    private var lastAudio: BmapAudioSettings? = null
    private var lastEq: Map<Int, BmapEqBand>? = null

    /**
     * Live audio control strategy. REGISTER uses `[31.10]`
     * AudioModesSettingsConfig (reference firmware). SLOT uses a configurable
     * `[31.6]` mode slot switched in via START `[31.3]` — firmware 4.9.30
     * answers `[31.10]` with FuncNotSupp.
     */
    private enum class AudioControl { REGISTER, SLOT }

    private var audioControl = AudioControl.REGISTER

    /** Our editable mode slot (index) in SLOT strategy. */
    private var awarenessSlot: Int? = null

    /** Last `[31.6]` dump: mode index -> config. */
    private var modeConfigs: Map<Int, BmapModeConfig> = emptyMap()

    /** True once GET [31.10] answered FuncNotSupp. */
    private var registerAudioUnsupported = false

    // ------------------------------------------------------------------ lifecycle

    override fun setCallback(callback: DevicePort.Callback) {
        this.callback = callback
    }

    override fun connect() {
        if (connected) return
        try {
            when (val result = probe()) {
                is ProbeResult.Success -> {
                    val activeLink = link
                    if (activeLink == null || !channel.isConnected) {
                        fail("Control channel unavailable after identity probe")
                        callback?.onDisconnected()
                        return
                    }
                    if (!subscribe(activeLink)) {
                        closeInternal()
                        callback?.onDisconnected()
                        return
                    }
                    connected = true
                    callback?.onConnected(deviceId)
                }
                is ProbeResult.Unsupported -> {
                    unsupported = true
                    lastFailure = result.cause
                    closeInternal()
                    callback?.onDisconnected()
                }
                is ProbeResult.Unavailable -> {
                    lastFailure = result.cause
                    closeInternal()
                    callback?.onDisconnected()
                }
            }
        } catch (error: Exception) {
            lastFailure = "Connect failed: ${error.message ?: "unknown"}"
            closeInternal()
            callback?.onDisconnected()
        }
    }

    override fun disconnect() {
        connected = false
        closeInternal()
        callback?.onDisconnected()
    }

    override fun createGeneration(): Int {
        generation += 1
        return generation
    }

    /**
     * Harmless identity/status query for [BoseAdapterFactory].
     *
     * Opens the channel, reads identity and capability registers, and leaves
     * the channel open on success so the following [connect] does not need a
     * second GATT connection. No setting is written.
     */
    fun probe(): ProbeResult {
        val existingIdentity = identity
        if (existingIdentity != null && channel.isConnected) {
            return ProbeResult.Success(existingIdentity, capabilities)
        }
        val activeLink = try {
            ensureLink()
        } catch (error: Exception) {
            lastFailure = "Connect failed: ${error.message ?: "unknown"}"
            return ProbeResult.Unavailable(lastFailure!!)
        }

        val versionFrame = readFrame(activeLink, BmapAddresses.VERSION)
        val version = when (versionFrame) {
            is ReadOutcome.Ok -> BmapParsers.version(versionFrame.frame.payload)
            is ReadOutcome.Error -> return unsupportedResult(versionFrame.code, "version [0.1]")
            ReadOutcome.Timeout -> return unavailableResult("No answer to GET [0.1]")
            is ReadOutcome.LinkLost -> return unavailableResult(versionFrame.cause)
        }
        if (version == null) return unsupportedResult(null, "malformed version [0.1]")

        val nameFrame = readFrame(activeLink, BmapAddresses.PRODUCT_NAME)
        val productName = when (nameFrame) {
            is ReadOutcome.Ok -> BmapParsers.productName(nameFrame.frame.payload)
            is ReadOutcome.Error -> return unsupportedResult(nameFrame.code, "product name [1.2]")
            ReadOutcome.Timeout -> return unavailableResult("No answer to GET [1.2]")
            is ReadOutcome.LinkLost -> return unavailableResult(nameFrame.cause)
        }
        if (identityPolicy.requireProductName && productName == null) {
            return unsupportedResult(null, "insufficient identity: empty product name [1.2]")
        }

        val idFrame = readFrame(activeLink, BmapAddresses.PRODUCT_ID)
        val productId = when (idFrame) {
            is ReadOutcome.Ok -> BmapParsers.productId(idFrame.frame.payload)
            is ReadOutcome.Error -> return unsupportedResult(idFrame.code, "product id [0.3]")
            ReadOutcome.Timeout -> return unavailableResult("No answer to GET [0.3]")
            is ReadOutcome.LinkLost -> return unavailableResult(idFrame.cause)
        }
        if (productId == null) {
            return unsupportedResult(null, "insufficient identity: malformed product id [0.3]")
        }
        if (productId.productId != identityPolicy.expectedProductId) {
            return unsupportedResult(
                null,
                "unsupported model 0x%04x (expected edith 0x%04x)".format(
                    productId.productId,
                    identityPolicy.expectedProductId,
                ),
            )
        }

        val identity = BoseIdentity(
            version = version,
            productName = productName.orEmpty(),
            productId = productId.productId,
            variant = productId.variant,
        )

        // Harmless capability reads. No writes; values are only cached.
        val modeFrame = readFrame(activeLink, BmapAddresses.CURRENT_MODE)
        val modeReadable = modeFrame is ReadOutcome.Ok
        if (modeFrame is ReadOutcome.Ok) {
            lastModeIndex = BmapParsers.modeIndex(modeFrame.frame.payload)
        }
        var audio = readRegisterAudio(activeLink)
        if (audio == null && registerAudioUnsupported) {
            // Firmware 4.9.30 rejects [31.10] with FuncNotSupp. Fall back to
            // the mode-config slot strategy: the GetAll [31.1] dump lists the
            // editable [31.6] slots, SETGET [31.6] sets the live cnc level.
            val configs = readAllModeConfigs(activeLink)
            val slot = configs?.let(::pickAwarenessSlot)
            if (configs != null && slot != null) {
                audioControl = AudioControl.SLOT
                awarenessSlot = slot
                val modeIndex = lastModeIndex
                audio = ((modeIndex?.let { configs[it] }) ?: configs[slot])?.toAudioSettings()
            }
        }
        if (audio != null) lastAudio = audio
        val eqFrame = readFrame(activeLink, BmapAddresses.EQ)
        val eq = (eqFrame as? ReadOutcome.Ok)
            ?.let { parseEqMap(it.frame.payload) }
        if (eq != null) lastEq = eq

        val caps = DeviceCapabilities(
            awarenessControl = modeReadable && audio != null,
            eqControl = eq != null,
            // r02 §8 item 6: no source proves the device EQ affects the
            // ambient path; the UI must label this honestly.
            eqAffectsAmbientKnown = false,
        )

        this.identity = identity
        this.capabilities = caps
        this.unsupported = false
        this.lastFailure = null
        return ProbeResult.Success(identity, caps)
    }

    /** Closes the channel without delivering a callback (factory failure path). */
    fun close() {
        connected = false
        closeInternal()
        identity = null
    }

    // ------------------------------------------------------------------ reads

    override fun requestRead(requestId: Long, generation: Int) {
        operationLock.withLock {
            val reading = try {
                if (connected) {
                    val activeLink = link
                    if (activeLink == null) {
                        null
                    } else {
                        readFullSnapshot(activeLink, captureBaseline = true)
                    }
                } else {
                    null
                }
            } catch (error: Exception) {
                lastFailure = "Read failed: ${error.message ?: "unknown"}"
                null
            }
            callback?.onReadResult(requestId, generation, reading)
        }
    }

    /**
     * Reads a complete profile: mode [31.3], audio [31.10], EQ [1.7].
     * Returns null if any part is missing/invalid — never a partial answer.
     */
    private fun readFullSnapshot(activeLink: BmapLink, captureBaseline: Boolean): DeviceReading? {
        val modeIndex = readModeIndex(activeLink) ?: return null
        val audio = readAudioSettings(activeLink) ?: return null
        val eq = readEqBands(activeLink) ?: return null
        lastModeIndex = modeIndex
        lastAudio = audio
        lastEq = eq

        val mode = if (isAwarenessMode(modeIndex)) Mode.AWARENESS else Mode.MUSIC
        val attenuation = if (mode == Mode.AWARENESS) audio.cnc else null
        val coreEq = coreEq(eq)

        // A read may adopt a new baseline only outside a write epoch. A
        // read racing an in-flight write must never replace the baseline the
        // restore will use (l12), and a failed/partial write must not turn
        // its damaged state into the personal baseline (l08). A music-mode
        // reading is the exception: it proves the app state is no longer
        // active, so the next activation may start from a fresh baseline.
        // In SLOT strategy an AWARENESS reading is always the app's own slot
        // state (e.g. left behind by a previous session). It must never
        // become the personal baseline — otherwise a RECOVERY restore would
        // "restore" into the slot again and never reach a music mode.
        val baselineEligible = audioControl != AudioControl.SLOT || mode == Mode.MUSIC
        val mayAdoptBaseline = !baselineLocked || mode == Mode.MUSIC
        if (captureBaseline && baselineEligible &&
            (baselineSnapshot == null ||
                (mayAdoptBaseline && !writeInProgress && lastAppliedChange == null))
        ) {
            baselineSnapshot = DeviceReading(
                deviceId = deviceId,
                mode = mode,
                attenuation = attenuation,
                eq = coreEq,
                kind = ProfileKind.PERSONAL_MUSIC,
            )
            baselineModeIndex = modeIndex
            baselineAudio = audio
            baselineLocked = false
        }

        val physical = DeviceReading(
            deviceId = deviceId,
            mode = mode,
            attenuation = attenuation,
            eq = coreEq,
            kind = ProfileKind.FOREIGN_MUSIC,
        )
        return physical.copy(kind = classify(physical))
    }

    /** True when [modeIndex] is the app's awareness mode on this firmware. */
    private fun isAwarenessMode(modeIndex: Int): Boolean =
        modeIndex == if (audioControl == AudioControl.SLOT) awarenessSlot else BmapModeBuilder.MODE_AWARE

    private fun classify(reading: DeviceReading): ProfileKind {
        val last = lastAppliedChange
        if (last != null && last.matches(reading)) return ProfileKind.AWARENESS
        val baseline = baselineSnapshot
        if (baseline != null && samePhysical(baseline, reading)) {
            return ProfileKind.PERSONAL_MUSIC
        }
        return ProfileKind.FOREIGN_MUSIC
    }

    private fun samePhysical(a: DeviceReading, b: DeviceReading): Boolean =
        a.mode == b.mode && a.attenuation == b.attenuation && a.eq == b.eq

    private fun coreEq(eq: Map<Int, BmapEqBand>): Map<EqBand, Int> = mapOf(
        EqBand.BASS to eq.getValue(BmapEqBuilder.BAND_BASS).current,
        EqBand.MID to eq.getValue(BmapEqBuilder.BAND_MID).current,
        EqBand.TREBLE to eq.getValue(BmapEqBuilder.BAND_TREBLE).current,
    )

    // ------------------------------------------------------------------ writes

    override fun requestWrite(requestId: Long, generation: Int, change: ProfileChange) {
        operationLock.withLock {
            val success = try {
                performWrite(change)
            } catch (error: Exception) {
                lastFailure = "Write failed: ${error.message ?: "unknown"}"
                false
            }
            callback?.onWriteResult(requestId, generation, change, success)
        }
    }

    private fun performWrite(change: ProfileChange): Boolean {
        val activeLink = link
        if (!connected || activeLink == null || identity == null) {
            lastFailure = "Identity gate not passed; no write issued"
            return false
        }
        if (change.mode == null && change.attenuation == null && change.eq.isEmpty()) {
            return true
        }
        if (!capabilities.awarenessControl &&
            (change.mode != null || change.attenuation != null)
        ) {
            lastFailure = "Device does not expose the audio-mode control registers"
            return false
        }
        if (!capabilities.eqControl && change.eq.isNotEmpty()) {
            lastFailure = "Device does not expose a usable EQ"
            return false
        }
        if (!ensureBaseline(activeLink)) return false

        baselineLocked = true
        writeInProgress = true
        try {
            return performWriteLocked(activeLink, change)
        } finally {
            writeInProgress = false
        }
    }

    /** Body of [performWrite] with [writeInProgress] held. */
    private fun performWriteLocked(
        activeLink: BmapLink,
        change: ProfileChange,
    ): Boolean {
        var hardFailure = false
        var softFailure = false

        // 1) Mode: activation uses Aware (1); restore uses the baseline mode.
        if (change.mode != null) {
            val targetMode = when (change.mode) {
                Mode.AWARENESS -> if (audioControl == AudioControl.SLOT) {
                    awarenessSlot ?: run {
                        lastFailure = "No awareness slot available"
                        return false
                    }
                } else {
                    BmapModeBuilder.MODE_AWARE
                }
                Mode.MUSIC -> baselineModeIndex
                    ?.takeIf { audioControl != AudioControl.SLOT || it != awarenessSlot }
                    ?: BmapModeBuilder.MODE_QUIET
            }
            val currentMode = readModeIndex(activeLink)
            if (currentMode == null) {
                lastFailure = "Mode read before write failed"
                return false
            }
            if (currentMode != targetMode) {
                val payload = BmapModeBuilder.buildStartPayload(targetMode, voicePrompt = 0)
                when (val reply = activeLink.request(
                    BmapRequests.start(BmapAddresses.CURRENT_MODE, payload),
                    timing.writeTimeoutMs,
                )) {
                    is BmapReply.Frame -> {
                        if (reply.frame.operator == BmapOperator.ERROR) {
                            recordError(reply.frame)
                            hardFailure = true
                        }
                    }
                    BmapReply.Timeout -> {
                        lastFailure = "START [31.3] timed out"
                        softFailure = true
                    }
                    is BmapReply.LinkLost -> {
                        lastFailure = reply.cause
                        softFailure = true
                    }
                }
            }
        }

        // 2) [31.10] read-modify-write. Activation writes cnc=n; a restore to
        // music writes the baseline cnc back. spatial/wind/anc always come
        // from a fresh read so a concurrent foreign value is not overwritten.
        val needAudioWrite = change.attenuation != null ||
            (change.mode == Mode.MUSIC &&
                audioControl == AudioControl.REGISTER &&
                baselineAudio != null)
        if (needAudioWrite) {
            val fresh = readAudioSettings(activeLink)
            if (fresh == null) {
                lastFailure = "Audio settings read before write failed"
                return false
            }
            val targetCnc = change.attenuation ?: baselineAudio?.cnc ?: fresh.cnc
            if (targetCnc !in BmapAudioSettingsBuilder.MIN_CNC..BmapAudioSettingsBuilder.MAX_CNC) {
                lastFailure = "cnc out of range: $targetCnc"
                return false
            }
            val writeAddress: BmapAddress
            val writePayload: ByteArray
            if (audioControl == AudioControl.SLOT) {
                // Firmware without [31.10]: write the cnc level into the app's
                // mode-config slot; the device applies it live while the slot
                // is the active mode (step 1 switched it in).
                val slot = awarenessSlot ?: run {
                    lastFailure = "No awareness slot available"
                    return false
                }
                writeAddress = BmapAddresses.MODE_CONFIG
                writePayload = BmapModeConfigBuilder.build(slot, targetCnc)
            } else {
                writeAddress = BmapAddresses.AUDIO_SETTINGS
                writePayload = BmapAudioSettingsBuilder.build(
                    cnc = targetCnc,
                    spatial = fresh.spatial,
                    wind = fresh.wind,
                    anc = fresh.anc,
                )
            }
            when (val reply = activeLink.request(
                BmapRequests.setGet(writeAddress, writePayload),
                timing.writeTimeoutMs,
            )) {
                is BmapReply.Frame -> {
                    if (reply.frame.operator == BmapOperator.ERROR) {
                        recordError(reply.frame)
                        hardFailure = true
                    }
                }
                BmapReply.Timeout -> {
                    lastFailure = "SETGET $writeAddress timed out"
                    softFailure = true
                }
                is BmapReply.LinkLost -> {
                    lastFailure = reply.cause
                    softFailure = true
                }
            }
        }

        // 3) Per-band EQ writes. Values outside the device-reported per-group
        // min/max are rejected; a concurrent foreign value is never
        // overwritten by a restore.
        if (change.eq.isNotEmpty()) {
            val currentEq = readEqBands(activeLink)
            if (currentEq == null) {
                lastFailure = "EQ read before write failed"
                return false
            }
            val expectedPre = lastAppliedChange?.eq ?: baselineSnapshot?.eq.orEmpty()
            for ((band, value) in change.eq) {
                val bandId = bandIdOf(band)
                val group = currentEq[bandId]
                if (group == null) {
                    lastFailure = "Missing EQ band $band"
                    hardFailure = true
                    continue
                }
                if (value < group.min || value > group.max) {
                    lastFailure = "EQ $band value $value outside ${group.min}..${group.max}"
                    hardFailure = true
                    continue
                }
                val expected = expectedPre[band]
                if (expected != null &&
                    group.current != expected &&
                    group.current != value
                ) {
                    // Foreign value landed after the app's last write: leave it.
                    lastFailure = "Foreign EQ value on $band preserved"
                    hardFailure = true
                    continue
                }
                // One SETGET per ordered band, including an unchanged value:
                // [1.7] is a per-band write and the restore is defined as a
                // per-band reversal (r02 §4.3).
                val payload = BmapEqBuilder.build(value, bandId)
                when (val reply = activeLink.request(
                    BmapRequests.setGet(BmapAddresses.EQ, payload),
                    timing.writeTimeoutMs,
                )) {
                    is BmapReply.Frame -> {
                        if (reply.frame.operator == BmapOperator.ERROR) {
                            recordError(reply.frame)
                            hardFailure = true
                        }
                    }
                    BmapReply.Timeout -> {
                        lastFailure = "SETGET [1.7] $band timed out"
                        softFailure = true
                    }
                    is BmapReply.LinkLost -> {
                        lastFailure = reply.cause
                        softFailure = true
                    }
                }
            }
        }

        // Confirmation chain: address-matched reply(s) above, then read-back.
        val reading = readFullSnapshot(activeLink, captureBaseline = false)
        if (reading == null) {
            lastFailure = lastFailure ?: "Read-back after write failed"
            return false
        }
        if (!change.matches(reading)) {
            lastFailure = lastFailure ?: "Read-back does not match the requested change"
            return false
        }
        if (hardFailure) return false
        // Timeout/link-loss is decided by the read-back (client rule: on
        // timeout re-read first, then decide). A hard ERROR is never upgraded.
        updateAfterConfirmedWrite(reading)
        lastFailure = null
        return true
    }

    private fun updateAfterConfirmedWrite(reading: DeviceReading) {
        val baseline = baselineSnapshot
        when {
            reading.mode == Mode.MUSIC -> {
                // Restore to a music state: it is the personal state again.
                lastAppliedChange = null
                baselineSnapshot = reading
                baselineModeIndex = lastModeIndex
                baselineAudio = lastAudio
                baselineLocked = false
            }
            baseline != null && samePhysical(baseline, reading) -> {
                // Restore to an aware baseline (personal mid-scale state).
                lastAppliedChange = null
                baselineLocked = false
            }
            else -> {
                lastAppliedChange = ProfileChange(
                    mode = reading.mode,
                    attenuation = reading.attenuation,
                    eq = reading.eq,
                )
                baselineLocked = true
            }
        }
    }

    private fun ensureBaseline(activeLink: BmapLink): Boolean {
        if (baselineSnapshot != null) return true
        val reading = readFullSnapshot(activeLink, captureBaseline = true)
        if (reading == null) {
            lastFailure = "Baseline read failed"
            return false
        }
        return true
    }

    // ------------------------------------------------------------------ raw reads

    private sealed interface ReadOutcome {
        data class Ok(val frame: BmapFrame) : ReadOutcome
        data class Error(val code: Int) : ReadOutcome
        data object Timeout : ReadOutcome
        data class LinkLost(val cause: String) : ReadOutcome
    }

    private fun readFrame(activeLink: BmapLink, address: BmapAddress): ReadOutcome {
        return when (val reply = activeLink.request(
            BmapRequests.get(address),
            timing.firstResponseTimeoutMs,
        )) {
            is BmapReply.Frame -> {
                val frame = reply.frame
                when (frame.operator) {
                    BmapOperator.ERROR -> ReadOutcome.Error(
                        frame.payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1,
                    )
                    BmapOperator.STATUS -> ReadOutcome.Ok(frame)
                    else -> ReadOutcome.Error(-1)
                }
            }
            BmapReply.Timeout -> ReadOutcome.Timeout
            is BmapReply.LinkLost -> ReadOutcome.LinkLost(reply.cause)
        }
    }

    private fun readModeIndex(activeLink: BmapLink): Int? {
        return when (val outcome = readFrame(activeLink, BmapAddresses.CURRENT_MODE)) {
            is ReadOutcome.Ok -> BmapParsers.modeIndex(outcome.frame.payload)?.also {
                lastModeIndex = it
            }
            is ReadOutcome.Error -> {
                recordError(outcome.code, "[31.3]")
                null
            }
            ReadOutcome.Timeout -> {
                lastFailure = "GET [31.3] timed out"
                null
            }
            is ReadOutcome.LinkLost -> {
                lastFailure = outcome.cause
                null
            }
        }
    }

    /**
     * Live audio settings for the current mode.
     *
     * REGISTER reads `[31.10]`. SLOT (firmware 4.9.30, where `[31.10]` answers
     * FuncNotSupp) reads the active mode's `[31.6]` config from the
     * GetAll `[31.1]` dump and maps it onto the same value shape.
     */
    private fun readAudioSettings(activeLink: BmapLink): BmapAudioSettings? =
        when (audioControl) {
            AudioControl.REGISTER -> readRegisterAudio(activeLink)
            AudioControl.SLOT -> readSlotAudio(activeLink)
        }

    private fun readRegisterAudio(activeLink: BmapLink): BmapAudioSettings? {
        return when (val outcome = readFrame(activeLink, BmapAddresses.AUDIO_SETTINGS)) {
            is ReadOutcome.Ok -> {
                val settings = BmapParsers.audioSettings(outcome.frame.payload)
                if (settings == null ||
                    settings.cnc !in BmapAudioSettingsBuilder.MIN_CNC..BmapAudioSettingsBuilder.MAX_CNC
                ) {
                    lastFailure = "Invalid [31.10] audio settings"
                    null
                } else {
                    settings
                }
            }
            is ReadOutcome.Error -> {
                if (outcome.code == BmapErrorCode.FUNCTION_NOT_SUPPORTED) {
                    registerAudioUnsupported = true
                }
                recordError(outcome.code, "[31.10]")
                null
            }
            ReadOutcome.Timeout -> {
                lastFailure = "GET [31.10] timed out"
                null
            }
            is ReadOutcome.LinkLost -> {
                lastFailure = outcome.cause
                null
            }
        }
    }

    /** SLOT strategy: audio values of the currently active mode's `[31.6]` config. */
    private fun readSlotAudio(activeLink: BmapLink): BmapAudioSettings? {
        val modeIndex = readModeIndex(activeLink) ?: return null
        val configs = readAllModeConfigs(activeLink) ?: return null
        val config = configs[modeIndex]
        if (config == null) {
            lastFailure = "No [31.6] mode config for active mode $modeIndex"
            return null
        }
        return config.toAudioSettings()
    }

    private fun BmapModeConfig.toAudioSettings(): BmapAudioSettings = BmapAudioSettings(
        cnc = cnc,
        autoCnc = autoCnc,
        spatial = spatial,
        wind = if (windBlock) 1 else 0,
        anc = if (ancToggle) 1 else 0,
    )

    /**
     * `START [31.1]` GetAll dump: the device answers with one `[31.6]` STATUS
     * frame per mode before the RESULT (collected by [handlePush]).
     */
    private fun readAllModeConfigs(activeLink: BmapLink): Map<Int, BmapModeConfig>? {
        synchronized(stateLock) { modeConfigs = emptyMap() }
        val reply = activeLink.request(
            BmapRequests.start(BmapAddresses.GET_ALL_MODES),
            timing.writeTimeoutMs,
        )
        when (reply) {
            is BmapReply.Frame -> if (reply.frame.operator == BmapOperator.ERROR) {
                recordError(reply.frame)
                return null
            }
            BmapReply.Timeout -> {
                lastFailure = "GetAll [31.1] timed out"
                return null
            }
            is BmapReply.LinkLost -> {
                lastFailure = reply.cause
                return null
            }
        }
        val configs = synchronized(stateLock) { modeConfigs }
        if (configs.isEmpty()) {
            lastFailure = "GetAll [31.1] returned no [31.6] mode configs"
            return null
        }
        return configs
    }

    /**
     * Slot the app may use for awareness control: an existing "Klangraum"
     * slot if present, else the highest editable unconfigured slot. A
     * configured user slot is never taken over.
     */
    private fun pickAwarenessSlot(configs: Map<Int, BmapModeConfig>): Int? {
        val editable = configs.values.filter { it.editable }.sortedBy { it.index }
        if (editable.isEmpty()) return null
        editable.firstOrNull { it.name == BmapModeConfigBuilder.SLOT_NAME }?.let { return it.index }
        return (editable.lastOrNull { !it.configured } ?: editable.last()).index
    }

    private fun readEqBands(activeLink: BmapLink): Map<Int, BmapEqBand>? {
        return when (val outcome = readFrame(activeLink, BmapAddresses.EQ)) {
            is ReadOutcome.Ok -> parseEqMap(outcome.frame.payload)
            is ReadOutcome.Error -> {
                recordError(outcome.code, "[1.7]")
                null
            }
            ReadOutcome.Timeout -> {
                lastFailure = "GET [1.7] timed out"
                null
            }
            is ReadOutcome.LinkLost -> {
                lastFailure = outcome.cause
                null
            }
        }
    }

    private fun parseEqMap(payload: ByteArray): Map<Int, BmapEqBand>? {
        val bands = BmapParsers.eqBands(payload) ?: return null
        val map = HashMap<Int, BmapEqBand>()
        for (band in bands) {
            if (map.put(band.bandId, band) != null) return null // duplicate band id
        }
        if (BmapEqBuilder.BAND_BASS !in map ||
            BmapEqBuilder.BAND_MID !in map ||
            BmapEqBuilder.BAND_TREBLE !in map
        ) {
            return null
        }
        return map
    }

    // ------------------------------------------------------------------ pushes

    private fun handlePush(frame: BmapFrame) {
        if (frame.operator != BmapOperator.STATUS) return
        when (frame.address) {
            BmapAddresses.CURRENT_MODE -> {
                val mode = BmapParsers.modeIndex(frame.payload)
                synchronized(stateLock) { lastModeIndex = mode }
                if (mode == null) return
            }
            BmapAddresses.AUDIO_SETTINGS -> {
                val audio = BmapParsers.audioSettings(frame.payload) ?: return
                synchronized(stateLock) { lastAudio = audio }
            }
            BmapAddresses.EQ -> {
                val eq = parseEqMap(frame.payload) ?: return
                synchronized(stateLock) { lastEq = eq }
            }
            BmapAddresses.MODE_CONFIG -> {
                val config = BmapParsers.modeConfig(frame.payload) ?: return
                synchronized(stateLock) { modeConfigs = modeConfigs + (config.index to config) }
                return
            }
            else -> return
        }
        val reading = buildFromCache() ?: return
        callback?.onNotification(generation, deviceId, reading)
    }

    private fun buildFromCache(): DeviceReading? {
        val modeIndex: Int?
        val audio: BmapAudioSettings?
        val eq: Map<Int, BmapEqBand>?
        synchronized(stateLock) {
            modeIndex = lastModeIndex
            audio = lastAudio
            eq = lastEq
        }
        if (modeIndex == null || audio == null || eq == null) return null
        val mode = if (isAwarenessMode(modeIndex)) Mode.AWARENESS else Mode.MUSIC
        val physical = DeviceReading(
            deviceId = deviceId,
            mode = mode,
            attenuation = if (mode == Mode.AWARENESS) audio.cnc else null,
            eq = coreEq(eq),
            kind = ProfileKind.FOREIGN_MUSIC,
        )
        return physical.copy(kind = classify(physical))
    }

    // ------------------------------------------------------------------ helpers

    private fun subscribe(activeLink: BmapLink): Boolean {
        val payload = BmapNotificationBuilder.build(BmapNotificationBuilder.LIVE_FBLOCKS)
        val reply = activeLink.request(
            BmapRequests.setGet(BmapAddresses.NOTIFY_BY_FBLOCK, payload),
            timing.writeTimeoutMs,
        )
        when (reply) {
            is BmapReply.Frame -> {
                if (reply.frame.operator == BmapOperator.ERROR) {
                    recordError(reply.frame)
                    return false
                }
            }
            BmapReply.Timeout -> {
                lastFailure = "SETGET [9.2] subscription timed out"
                return false
            }
            is BmapReply.LinkLost -> {
                lastFailure = reply.cause
                return false
            }
        }
        // Every write is confirmed by read-back (client rule).
        val readBack = readFrame(activeLink, BmapAddresses.NOTIFY_BY_FBLOCK)
        val frame = when (readBack) {
            is ReadOutcome.Ok -> readBack.frame
            is ReadOutcome.Error -> {
                recordError(readBack.code, "[9.2]")
                return false
            }
            ReadOutcome.Timeout -> {
                lastFailure = "GET [9.2] subscription read-back timed out"
                return false
            }
            is ReadOutcome.LinkLost -> {
                lastFailure = readBack.cause
                return false
            }
        }
        val mask = BmapParsers.notificationMask(frame.payload)
        val desired = BmapNotificationBuilder.maskOf(BmapNotificationBuilder.LIVE_FBLOCKS)
        if (mask == null || (mask and desired) != desired) {
            lastFailure = "Notification subscription read-back mismatch"
            return false
        }
        return true
    }

    private fun ensureLink(): BmapLink {
        val existing = link
        if (existing != null && channel.isConnected) return existing
        val created = BmapLink(channel, timing)
        created.onPush = { frame -> handlePush(frame) }
        created.onLinkLost = { cause -> handleLinkLost(cause) }
        link = created
        created.connect()
        return created
    }

    private fun handleLinkLost(cause: String) {
        val wasConnected = connected
        connected = false
        identity = null
        if (wasConnected) callback?.onDisconnected()
        lastFailure = cause
    }

    private fun closeInternal() {
        connected = false
        try {
            link?.close()
        } catch (_: Throwable) {
        }
        link = null
    }

    private fun fail(message: String) {
        lastFailure = message
    }

    private fun unsupportedResult(code: Int?, what: String): ProbeResult.Unsupported {
        val suffix = if (code != null && code >= 0) {
            " (${BmapErrorCode.name(code)} $code)"
        } else {
            ""
        }
        if (code == BmapErrorCode.INSECURE_TRANSPORT) unsupported = true
        lastFailure = "Identity gate rejected $what$suffix"
        return ProbeResult.Unsupported(lastFailure!!)
    }

    private fun unavailableResult(cause: String): ProbeResult.Unavailable {
        lastFailure = cause
        return ProbeResult.Unavailable(cause)
    }

    private fun recordError(frame: BmapFrame) {
        val code = frame.payload.firstOrNull()?.toInt()?.and(0xFF) ?: -1
        recordError(code, frame.address.toString())
    }

    private fun recordError(code: Int, address: String) {
        if (code == BmapErrorCode.INSECURE_TRANSPORT) unsupported = true
        lastFailure = "BMAP $address error $code (${BmapErrorCode.name(code)})"
    }

    private fun bandIdOf(band: EqBand): Int = when (band) {
        EqBand.BASS -> BmapEqBuilder.BAND_BASS
        EqBand.MID -> BmapEqBuilder.BAND_MID
        EqBand.TREBLE -> BmapEqBuilder.BAND_TREBLE
    }
}