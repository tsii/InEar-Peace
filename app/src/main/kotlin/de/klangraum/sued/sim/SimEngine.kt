package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault

/** Persistent settings of the simulated headphone (no identity/serial data). */
data class SimSettings(
    val mode: SimMode,
    val attenuation: Int,
    val eq: SimEqState,
)

/**
 * Injectable persistence for the simulator. WS5b wires this to its own
 * storage namespace (separate from live-mode data).
 */
interface SimSettingsStore {
    fun load(): SimSettings?
    fun save(settings: SimSettings)
}

/** Simple in-memory store; also the default for JVM tests and the simulator. */
class InMemorySimSettingsStore(initial: SimSettings? = null) : SimSettingsStore {
    private var settings: SimSettings? = initial

    override fun load(): SimSettings? = settings

    override fun save(settings: SimSettings) {
        this.settings = settings
    }
}

/** Handle of a scheduled simulator task. */
fun interface SimScheduled {
    fun cancel()
}

/**
 * Injectable clock used for optional command delays and DELAYED_RESPONSE.
 * Production wiring may supply a main-thread/Handler based clock; tests use
 * [ManualSimClock] so no test ever sleeps.
 */
interface SimClock {
    val nowMs: Long
    fun schedule(delayMs: Long, task: () -> Unit): SimScheduled

    companion object {
        /** Runs tasks immediately; ignores delays (safe default for the app). */
        fun immediate(): SimClock = ImmediateSimClock
    }
}

private object ImmediateSimClock : SimClock {
    override val nowMs: Long
        get() = System.currentTimeMillis()

    override fun schedule(delayMs: Long, task: () -> Unit): SimScheduled {
        task()
        return SimScheduled { }
    }
}

/**
 * Deterministic virtual clock for JVM tests. Tasks run in (time, sequence)
 * order; [advanceBy] never sleeps.
 */
class ManualSimClock : SimClock {
    private data class ScheduledTask(
        val atMs: Long,
        val sequence: Long,
        val task: () -> Unit,
        var cancelled: Boolean = false,
    )

    private val tasks = mutableListOf<ScheduledTask>()
    private var sequence = 0L
    private var now = 0L

    override val nowMs: Long
        get() = now

    override fun schedule(delayMs: Long, task: () -> Unit): SimScheduled {
        val scheduled = ScheduledTask(now + maxOf(0, delayMs), sequence++, task)
        tasks += scheduled
        return SimScheduled { scheduled.cancelled = true }
    }

    /** Advances virtual time and runs all tasks that become due. */
    fun advanceBy(deltaMs: Long) {
        require(deltaMs >= 0) { "deltaMs must be >= 0" }
        runDue(now + deltaMs)
    }

    /** Runs tasks due at the current virtual time. */
    fun runDue() = runDue(now)

    private fun runDue(targetMs: Long) {
        while (true) {
            val next = tasks
                .filter { !it.cancelled && it.atMs <= targetMs }
                .minWithOrNull(compareBy({ it.atMs }, { it.sequence }))
                ?: break
            tasks.remove(next)
            now = next.atMs
            next.task()
        }
        now = targetMs
    }
}

/**
 * Own stateful virtual headphone for the in-app "Simulation" mode.
 *
 * The engine never talks to Android or Bluetooth. All mutations go through
 * [execute] with [SimCommand]s; all observations leave as [SimEvent]s through
 * [eventSink]. State survives disconnects and engine recreation via the
 * injected [SimSettingsStore]. Media volume is fixed at 7 and is never written.
 */
class SimEngine(
    private val settingsStore: SimSettingsStore = InMemorySimSettingsStore(),
    private val clock: SimClock = SimClock.immediate(),
    private val firmware: String = DEFAULT_FIRMWARE,
    private val model: String = DEFAULT_MODEL,
) {
    /** Event sink set by [SimPort]; null while the engine is used standalone. */
    @Volatile
    var eventSink: ((SimEvent) -> Unit)? = null

    private var mode: SimMode = SimMode.MUSIC
    private var attenuation: Int = 0
    private var eq: SimEqState = SimEqState.PERSONAL

    private var connected = false
    private var sessionGeneration = 0

    private var wrongModel = false
    private var noEq = false
    private var persistentRecallArmed = false
    private var delayedResponseMs: Long? = null
    private var failedRestoreArmed = false

    /** Media volume is fixed and never changed by the app. */
    val mediaVolume: Int = MEDIA_VOLUME

    init {
        loadSettings()
    }

    /** Read-only identity query (no state mutation). */
    fun queryIdentity(): SimIdentity = currentIdentity()

    /** Read-only state query (no state mutation). */
    fun queryState(): SimDeviceState = currentState()

    /**
     * Convenience fault-injection API for diagnostics/tests. [SimPort] does
     * not use this shortcut: it sends [SimCommand.InjectFault] instead, keeping
     * the port a pure protocol translator.
     */
    fun injectFault(fault: SimFault, parameter: Long = 0) {
        execute(
            SimCommand.InjectFault(
                requestId = 0,
                generation = sessionGeneration,
                fault = fault,
                parameter = parameter,
            ),
        )
    }

    /** Convenience counterpart of [injectFault]. */
    fun clearFault(fault: SimFault? = null) {
        execute(
            SimCommand.ClearFault(
                requestId = 0,
                generation = sessionGeneration,
                fault = fault,
            ),
        )
    }

    /** Executes one protocol command. */
    fun execute(command: SimCommand) {
        when (command) {
            is SimCommand.Connect -> {
                connected = true
                sessionGeneration = command.generation
                loadSettings()
                emit(SimEvent.Connected(command.requestId, sessionGeneration, currentIdentity()))
                emitPersistentRecallIfNeeded(command.requestId)
            }
            is SimCommand.Disconnect -> {
                connected = false
                emit(
                    SimEvent.Disconnected(
                        command.requestId,
                        command.generation,
                        SimDisconnectReason.LOCAL_REQUEST,
                    ),
                )
            }
            is SimCommand.SetGeneration -> {
                sessionGeneration = command.generation
            }
            is SimCommand.Identify -> {
                val identity = currentIdentity()
                emitDelayed(
                    SimEvent.IdentityRead(command.requestId, command.generation, identity),
                    responseDelay(command.responseDelayMs),
                )
            }
            is SimCommand.ReadState -> {
                val identity = currentIdentity()
                val event = when {
                    !connected -> SimEvent.StateRead(
                        command.requestId,
                        command.generation,
                        state = null,
                        identity = identity,
                        error = SimError(SimErrorCode.NOT_CONNECTED),
                    )
                    wrongModel -> SimEvent.StateRead(
                        command.requestId,
                        command.generation,
                        state = null,
                        identity = identity,
                        error = SimError(SimErrorCode.WRONG_MODEL),
                    )
                    else -> SimEvent.StateRead(
                        command.requestId,
                        command.generation,
                        state = currentState(),
                        identity = identity,
                        error = null,
                    )
                }
                emitDelayed(event, responseDelay(command.responseDelayMs))
            }
            is SimCommand.WriteProfile -> handleWrite(command)
            is SimCommand.InjectFault -> handleFault(command)
            is SimCommand.ClearFault -> clearFault(command)
            is SimCommand.EmitState -> {
                if (connected) {
                    emitDelayed(
                        SimEvent.StateChanged(command.requestId, command.generation, currentState()),
                        responseDelay(command.responseDelayMs),
                    )
                }
            }
        }
    }

    private fun handleWrite(command: SimCommand.WriteProfile) {
        val change = command.change
        val error = when {
            !connected -> SimError(SimErrorCode.NOT_CONNECTED)
            wrongModel -> SimError(SimErrorCode.WRONG_MODEL)
            change.eq != null && noEq -> SimError(SimErrorCode.EQ_UNSUPPORTED)
            else -> null
        }
        if (error != null) {
            emitDelayed(
                SimEvent.WriteResult(command.requestId, command.generation, false, error),
                responseDelay(command.responseDelayMs),
            )
            return
        }

        if (failedRestoreArmed && isRestore(change)) {
            failedRestoreArmed = false
            emitDelayed(
                SimEvent.WriteResult(
                    command.requestId,
                    command.generation,
                    false,
                    SimError(SimErrorCode.WRITE_REJECTED),
                ),
                responseDelay(command.responseDelayMs),
            )
            return
        }

        change.mode?.let { mode = it }
        change.attenuation?.let { attenuation = it }
        change.eq?.let { eq = it }
        persist()

        emitDelayed(
            SimEvent.WriteResult(command.requestId, command.generation, true, null),
            responseDelay(command.responseDelayMs),
        )
        if (connected) {
            emit(
                SimEvent.StateChanged(
                    requestId = 0,
                    generation = sessionGeneration,
                    state = currentState(),
                ),
            )
        }
    }

    /**
         * DevicePort carries no write purpose, so a restore is recognized by
         * its effect: returning an awareness device to music mode. App applies
         * always write AWARENESS; restores write the snapshot mode (MUSIC).
         */
    private fun isRestore(change: SimProfileChange): Boolean =
        change.mode == SimMode.MUSIC && mode == SimMode.AWARENESS

    private fun handleFault(command: SimCommand.InjectFault) {
        val fault = command.fault
        when (fault) {
            SimFault.WRONG_MODEL -> {
                wrongModel = true
                if (connected) emitIdentityChanged()
            }
            SimFault.NO_EQ -> {
                noEq = true
                if (connected) emitIdentityChanged()
            }
            SimFault.DISCONNECT -> {
                connected = false
                emit(
                    SimEvent.Disconnected(
                        command.requestId,
                        sessionGeneration,
                        SimDisconnectReason.FAULT_INJECTED,
                    ),
                )
            }
            SimFault.RECONNECT -> {
                if (connected) {
                    connected = false
                    emit(
                        SimEvent.Disconnected(
                            command.requestId,
                            sessionGeneration,
                            SimDisconnectReason.RECONNECT,
                        ),
                    )
                }
                connected = true
                loadSettings()
                emit(SimEvent.Connected(command.requestId, sessionGeneration, currentIdentity()))
                emitPersistentRecallIfNeeded(command.requestId)
            }
            SimFault.PERSISTENT_SETTINGS -> {
                // Persistence is the simulator's normal behaviour; this fault
                // makes the stored settings explicit and recalls them as a
                // state push on the next (re)connect.
                persist()
                persistentRecallArmed = true
            }
            SimFault.DELAYED_RESPONSE -> {
                delayedResponseMs = if (command.parameter > 0) command.parameter else DEFAULT_DELAY_MS
            }
            SimFault.EXTERNAL_CHANGE -> {
                mode = SimMode.MUSIC
                eq = SimEqState.FOREIGN
                persist()
                if (connected) {
                    emit(
                        SimEvent.StateChanged(
                            requestId = 0,
                            generation = sessionGeneration,
                            state = currentState(),
                        ),
                    )
                }
            }
            SimFault.FAILED_RESTORE -> {
                failedRestoreArmed = true
            }
        }
        emit(
            SimEvent.FaultInjected(
                command.requestId,
                command.generation,
                fault,
                active = true,
            ),
        )
    }

    private fun clearFault(command: SimCommand.ClearFault) {
        when (command.fault) {
            null -> {
                wrongModel = false
                noEq = false
                persistentRecallArmed = false
                delayedResponseMs = null
                failedRestoreArmed = false
                if (connected) emitIdentityChanged()
            }
            SimFault.WRONG_MODEL -> {
                wrongModel = false
                if (connected) emitIdentityChanged()
            }
            SimFault.NO_EQ -> {
                noEq = false
                if (connected) emitIdentityChanged()
            }
            SimFault.PERSISTENT_SETTINGS -> persistentRecallArmed = false
            SimFault.DELAYED_RESPONSE -> delayedResponseMs = null
            SimFault.FAILED_RESTORE -> failedRestoreArmed = false
            SimFault.DISCONNECT, SimFault.RECONNECT, SimFault.EXTERNAL_CHANGE -> Unit
        }
        command.fault?.let {
            emit(
                SimEvent.FaultInjected(
                    command.requestId,
                    command.generation,
                    it,
                    active = false,
                ),
            )
        }
    }

    private fun emitPersistentRecallIfNeeded(requestId: Long) {
        if (!persistentRecallArmed || !connected) return
        persistentRecallArmed = false
        emit(
            SimEvent.StateChanged(
                requestId = requestId,
                generation = sessionGeneration,
                state = currentState(),
            ),
        )
    }

    private fun emitIdentityChanged() {
        emit(
            SimEvent.IdentityChanged(
                requestId = 0,
                generation = sessionGeneration,
                identity = currentIdentity(),
            ),
        )
    }

    private fun responseDelay(commandDelayMs: Long): Long =
        maxOf(commandDelayMs, delayedResponseMs ?: 0)

    private fun emitDelayed(event: SimEvent, delayMs: Long) {
        if (delayMs <= 0) {
            emit(event)
        } else {
            clock.schedule(delayMs) { emit(event) }
        }
    }

    private fun emit(event: SimEvent) {
        eventSink?.invoke(event)
    }

    private fun currentIdentity(): SimIdentity = SimIdentity(
        deviceId = DEVICE_ID,
        manufacturer = MANUFACTURER,
        model = if (wrongModel) WRONG_MODEL_NAME else model,
        firmware = firmware,
        supported = !wrongModel,
        capabilities = SimCapabilities(
            awarenessControl = true,
            eqControl = !noEq,
            mediaVolumeFixed = true,
        ),
    )

    private fun currentState(): SimDeviceState = SimDeviceState(
        identity = currentIdentity(),
        mode = mode,
        attenuation = if (mode == SimMode.AWARENESS) attenuation else null,
        eq = eq,
        mediaVolume = MEDIA_VOLUME,
    )

    private fun loadSettings() {
        val stored = settingsStore.load() ?: return
        mode = stored.mode
        attenuation = stored.attenuation
        eq = stored.eq
    }

    private fun persist() {
        settingsStore.save(SimSettings(mode, attenuation, eq))
    }

    companion object {
        const val DEVICE_ID = "sim-headphone"
        const val MANUFACTURER = "Klangraum"
        const val DEFAULT_MODEL = "KS-SIM-HEADPHONE"
        const val WRONG_MODEL_NAME = "UNSUPPORTED-MODEL"
        const val DEFAULT_FIRMWARE = "1.2.0-sim"
        const val MEDIA_VOLUME = 7
        const val DEFAULT_DELAY_MS = 250L
    }
}