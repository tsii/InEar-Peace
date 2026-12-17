package de.klangraum.sued.core

/**
 * Test-only scripted virtual Bose device (lives in the test source set; never
 * importable by production code).
 *
 * Properties per docs/SPEC-core.md:
 *  - own stateful device; values persist across DOWN (no reset on disconnect);
 *  - the personal music state M (music mode + EQ +1/0/-1) is the default at
 *    PAIR/LINK; a foreign music state X is any other music-mode EQ;
 *  - media volume is fixed at 7 and never written by the app;
 *  - fault injection for FAILOFF, deferred writes to simulate in-flight
 *    ordering, and injections for external changes, duplicates, unrelated
 *    devices and stale (replayed) responses.
 *
 * Responses are delivered inline (synchronously) within the port call; writes
 * can be deferred via [deferWrites] and completed later with [landPendingWrite].
 * Every applied write also emits a notification, like a real device would.
 */
class VirtualBoseDevice(private val initialDeviceId: String = "edith") : DevicePort {

    /** Media volume of the acceptance device; the app never touches it. */
    var mediaVolume: Int = 7

    /** When true, writes are held in flight until [landPendingWrite] is called. */
    var deferWrites: Boolean = false

    /**
     * When true, writes are applied immediately but their result callbacks are
     * held until [deliverPendingResults] is called (simulates a foreign change
     * racing the write between landing and confirm-read).
     */
    var deferWriteResults: Boolean = false

    var deviceId: String = initialDeviceId
        private set

    private var callback: DevicePort.Callback? = null
    private var connected = false
    private var generationCounter = 0
    private var writeFaultsArmed = 0

    private data class DeferredWrite(val requestId: Long, val generation: Int, val change: ProfileChange)
    private val deferredWrites = ArrayDeque<DeferredWrite>()

    private data class PendingResult(val requestId: Long, val generation: Int, val change: ProfileChange, val success: Boolean)
    private val pendingResults = ArrayDeque<PendingResult>()

    private data class RecordedResponse(val requestId: Long, val generation: Int, val reading: DeviceReading)
    private val responses = mutableListOf<RecordedResponse>()

    /** All writes the device actually applied (test assertions). */
    val appliedChanges = mutableListOf<ProfileChange>()

    // Device hardware state (persists across DOWN).
    private val personalEq = mapOf(EqBand.BASS to 1, EqBand.MID to 0, EqBand.TREBLE to -1)
    private val foreignEq = mapOf(EqBand.BASS to 0, EqBand.MID to 1, EqBand.TREBLE to 0)

    private var mode = Mode.MUSIC
    private var attenuation: Int? = 0
    private var eq: Map<EqBand, Int> = personalEq

    // ------------------------------------------------------------- DevicePort

    override fun setCallback(callback: DevicePort.Callback) {
        this.callback = callback
    }

    override fun connect() {
        connected = true
        callback?.onConnected(deviceId)
    }

    override fun disconnect() {
        connected = false
        callback?.onDisconnected()
    }

    override fun createGeneration(): Int = ++generationCounter

    override fun requestRead(requestId: Long, generation: Int) {
        val reading = currentReading()
        responses += RecordedResponse(requestId, generation, reading)
        callback?.onReadResult(requestId, generation, reading)
    }

    override fun requestWrite(requestId: Long, generation: Int, change: ProfileChange) {
        if (deferWrites) {
            deferredWrites += DeferredWrite(requestId, generation, change)
            return
        }
        completeWrite(requestId, generation, change)
    }

    // ------------------------------------------------------------ test helpers

    /** Current hardware reading (test assertions). */
    fun currentReading(): DeviceReading {
        val kind = when {
            mode == Mode.MUSIC && eq == personalEq -> ProfileKind.PERSONAL_MUSIC
            mode == Mode.MUSIC -> ProfileKind.FOREIGN_MUSIC
            else -> ProfileKind.AWARENESS
        }
        return DeviceReading(deviceId, mode, if (mode == Mode.MUSIC) null else attenuation, eq, kind)
    }

    /** Let the oldest deferred (in-flight) write land, as a real transmitted write would. */
    fun landPendingWrite(success: Boolean = true) {
        val deferred = deferredWrites.removeFirstOrNull() ?: error("no deferred write in flight")
        completeWrite(deferred.requestId, deferred.generation, deferred.change, forcedSuccess = success)
    }

    /** Arm the next [count] writes to fail once each (FAILOFF). */
    fun armWriteFault(count: Int = 1) {
        writeFaultsArmed = count
    }

    /** Set a foreign music state X (optionally notifying a connected controller). */
    fun injectForeignMusicState(notify: Boolean = false) {
        mode = Mode.MUSIC
        eq = foreignEq
        if (notify && connected) notifyCurrent()
    }

    /** External change back to the personal music state M (notifies a connected controller). */
    fun injectPersonalMusicState() {
        mode = Mode.MUSIC
        eq = personalEq
        if (connected) notifyCurrent()
    }

    /** Deliver all held write results (see [deferWriteResults]). */
    fun deliverPendingResults() {
        while (pendingResults.isNotEmpty()) {
            val result = pendingResults.removeFirst()
            callback?.onWriteResult(result.requestId, result.generation, result.change, result.success)
        }
    }

    /** Foreign change of only the EQ while in awareness mode. */
    fun injectEqOnlyExternal(bands: Map<EqBand, Int>) {
        eq = bands
        if (connected) notifyCurrent()
    }

    /** Foreign change of only the attenuation while in awareness mode. */
    fun injectForeignAttenuation(attenuation: Int) {
        this.attenuation = attenuation
        if (connected) notifyCurrent()
    }

    /** Duplicate notification of the same session with the current state. */
    fun deliverDuplicateNotification() {
        notifyCurrent()
    }

    /** Notification from an unrelated device (OTHER). */
    fun deliverUnrelatedDeviceNotification() {
        callback?.onNotification(generationCounter, "unrelated-device", currentReading())
    }

    /**
     * Delayed old response (STALE): replays a response from an earlier
     * generation if one exists, otherwise the oldest already-answered response
     * of the current session. No new hardware change.
     */
    fun deliverStaleNotification() {
        val stale = responses.firstOrNull { it.generation != generationCounter }
            ?: responses.firstOrNull()
            ?: return
        callback?.onReadResult(stale.requestId, stale.generation, stale.reading)
    }

    /** Reconnect presenting a different device identity (COLD identity check). */
    fun connectAs(id: String) {
        deviceId = id
        connected = true
        callback?.onConnected(id)
    }

    // ---------------------------------------------------------------- internals

    private fun notifyCurrent() {
        callback?.onNotification(generationCounter, deviceId, currentReading())
    }

    private fun completeWrite(requestId: Long, generation: Int, change: ProfileChange, forcedSuccess: Boolean = true) {
        val ok = if (writeFaultsArmed > 0) {
            writeFaultsArmed--
            false
        } else {
            forcedSuccess
        }
        if (ok) applyChange(change)
        if (deferWriteResults) {
            pendingResults += PendingResult(requestId, generation, change, ok)
        } else {
            callback?.onWriteResult(requestId, generation, change, ok)
        }
    }

    private fun applyChange(change: ProfileChange) {
        appliedChanges += change
        change.mode?.let { mode = it }
        change.attenuation?.let { attenuation = it }
        if (change.eq.isNotEmpty()) eq = change.eq
        if (connected) notifyCurrent()
    }
}
