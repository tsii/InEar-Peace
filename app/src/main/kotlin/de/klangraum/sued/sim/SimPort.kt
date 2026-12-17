package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault
import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind

/**
 * [DevicePort] implementation backed by the simulated headphone.
 *
 * The port is a pure translator: every DevicePort call becomes a
 * [SimCommand], and every [SimEvent] becomes a [DevicePort.Callback] call.
 * It never mutates [SimEngine] state directly. Responses carry the generation
 * of their request, so delayed responses from an earlier session arrive as
 * stale responses and are filtered by the core controller.
 */
class SimPort(
    private val engine: SimEngine = SimEngine(),
) : DevicePort {

    /** Convenience for tests/WS5b wiring without a pre-built engine. */
    constructor(
        settingsStore: SimSettingsStore,
        clock: SimClock,
    ) : this(SimEngine(settingsStore = settingsStore, clock = clock))

    private var callback: DevicePort.Callback? = null
    private var generationCounter = 0
    private var requestCounter = 0L
    private val sentWrites = HashMap<Long, ProfileChange>()

    /** Last identity reported by the simulated headphone (null before connect). */
    @Volatile
    var identity: SimIdentity? = null
        private set

    /** Last protocol error seen by the port (null after a successful response). */
    @Volatile
    var lastError: SimError? = null
        private set

    /** Last state read or pushed by the simulated headphone. */
    @Volatile
    var lastReading: DeviceReading? = null
        private set

    /** Last fault injected through this port. */
    @Volatile
    var lastFault: SimFault? = null
        private set

    /** Fixed media volume of the simulated headphone (never written). */
    val mediaVolume: Int
        get() = engine.mediaVolume

    /** Current capabilities; available before connect for the app seam. */
    val capabilities: SimCapabilities
        get() = engine.queryIdentity().capabilities

    /** True while the simulated identity passes the model check. */
    val identitySupported: Boolean
        get() = engine.queryIdentity().supported

    init {
        engine.eventSink = { event -> handle(event) }
    }

    override fun setCallback(callback: DevicePort.Callback) {
        this.callback = callback
    }

    override fun connect() {
        engine.execute(
            SimCommand.Connect(
                requestId = nextRequestId(),
                generation = generationCounter,
            ),
        )
    }

    override fun disconnect() {
        engine.execute(
            SimCommand.Disconnect(
                requestId = nextRequestId(),
                generation = generationCounter,
            ),
        )
    }

    override fun createGeneration(): Int {
        val generation = ++generationCounter
        engine.execute(
            SimCommand.SetGeneration(
                requestId = nextRequestId(),
                generation = generation,
            ),
        )
        return generation
    }

    override fun requestRead(requestId: Long, generation: Int) {
        engine.execute(SimCommand.ReadState(requestId, generation))
    }

    override fun requestWrite(requestId: Long, generation: Int, change: ProfileChange) {
        sentWrites[requestId] = change
        engine.execute(
            SimCommand.WriteProfile(
                requestId = requestId,
                generation = generation,
                change = change.toSim(),
            ),
        )
    }

    /** Fault injection from the diagnostics area; translated to a command. */
    fun injectFault(fault: SimFault, parameter: Long = 0) {
        lastFault = fault
        engine.execute(
            SimCommand.InjectFault(
                requestId = nextRequestId(),
                generation = generationCounter,
                fault = fault,
                parameter = parameter,
            ),
        )
    }

    /** Clears a previously injected fault (null = all clearable faults). */
    fun clearFault(fault: SimFault? = null) {
        engine.execute(
            SimCommand.ClearFault(
                requestId = nextRequestId(),
                generation = generationCounter,
                fault = fault,
            ),
        )
    }

    /** Requests an identity response through the protocol. */
    fun identify() {
        engine.execute(
            SimCommand.Identify(
                requestId = nextRequestId(),
                generation = generationCounter,
            ),
        )
    }

    /**
     * Diagnostic ping that produces an unsolicited state event. Used to
     * reproduce duplicate notifications and delayed/stale pushes.
     */
    fun requestNotification(responseDelayMs: Long = 0) {
        engine.execute(
            SimCommand.EmitState(
                requestId = nextRequestId(),
                generation = generationCounter,
                responseDelayMs = responseDelayMs,
            ),
        )
    }

    /** Releases the engine event sink and the port callback. */
    fun close() {
        engine.eventSink = null
        callback = null
    }

    private fun nextRequestId(): Long = ++requestCounter

    private fun handle(event: SimEvent) {
        when (event) {
            is SimEvent.Connected -> {
                identity = event.identity
                lastError = if (event.identity.supported) null else SimError(SimErrorCode.WRONG_MODEL)
                callback?.onConnected(event.identity.deviceId)
            }
            is SimEvent.Disconnected -> callback?.onDisconnected()
            is SimEvent.IdentityRead -> {
                identity = event.identity
                if (!event.identity.supported) lastError = SimError(SimErrorCode.WRONG_MODEL)
            }
            is SimEvent.IdentityChanged -> {
                identity = event.identity
                lastError = if (event.identity.supported) null else SimError(SimErrorCode.WRONG_MODEL)
            }
            is SimEvent.StateRead -> {
                val error = event.error
                if (error != null) {
                    lastError = error
                    callback?.onReadResult(event.requestId, event.generation, null)
                } else {
                    lastError = null
                    val reading = event.state?.toReading()
                    lastReading = reading
                    callback?.onReadResult(event.requestId, event.generation, reading)
                }
            }
            is SimEvent.WriteResult -> {
                lastError = event.error
                val change = sentWrites[event.requestId]
                if (change != null) {
                    callback?.onWriteResult(
                        event.requestId,
                        event.generation,
                        change,
                        event.success,
                    )
                }
            }
            is SimEvent.StateChanged -> {
                val reading = event.state.toReading()
                lastReading = reading
                callback?.onNotification(event.generation, reading.deviceId, reading)
            }
            is SimEvent.FaultInjected -> Unit
        }
    }

    private fun SimDeviceState.toReading(): DeviceReading {
        val coreMode = when (mode) {
            SimMode.MUSIC -> Mode.MUSIC
            SimMode.AWARENESS -> Mode.AWARENESS
        }
        val kind = when {
            mode == SimMode.AWARENESS -> ProfileKind.AWARENESS
            eq == SimEqState.PERSONAL -> ProfileKind.PERSONAL_MUSIC
            else -> ProfileKind.FOREIGN_MUSIC
        }
        return DeviceReading(
            deviceId = identity.deviceId,
            mode = coreMode,
            attenuation = if (mode == SimMode.AWARENESS) attenuation else null,
            eq = eq.toCore(),
            kind = kind,
        )
    }

    private fun SimEqState.toCore(): Map<EqBand, Int> = linkedMapOf(
        EqBand.BASS to bass,
        EqBand.MID to mid,
        EqBand.TREBLE to treble,
    )

    private fun ProfileChange.toSim(): SimProfileChange = SimProfileChange(
        mode = when (mode) {
            Mode.MUSIC -> SimMode.MUSIC
            Mode.AWARENESS -> SimMode.AWARENESS
            null -> null
        },
        attenuation = attenuation,
        eq = if (eq.isEmpty()) {
            null
        } else {
            SimEqState(
                bass = eq[EqBand.BASS] ?: 0,
                mid = eq[EqBand.MID] ?: 0,
                treble = eq[EqBand.TREBLE] ?: 0,
            )
        },
    )
}

/**
 * Wiring seam for WS5b: construct one factory with the app's sim storage
 * namespace and clock, then create the [SimPort] used by DevicePortSource.
 * The simulator is only instantiated after explicit user selection.
 */
class SimPortFactory(
    private val settingsStore: SimSettingsStore = InMemorySimSettingsStore(),
    private val clock: SimClock = SimClock.immediate(),
    private val firmware: String = SimEngine.DEFAULT_FIRMWARE,
    private val model: String = SimEngine.DEFAULT_MODEL,
) {
    fun create(faultConfig: Set<SimFault> = emptySet()): SimPort {
        val port = SimPort(
            SimEngine(
                settingsStore = settingsStore,
                clock = clock,
                firmware = firmware,
                model = model,
            ),
        )
        faultConfig.forEach { fault -> port.injectFault(fault) }
        return port
    }
}