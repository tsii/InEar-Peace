package de.klangraum.sued.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import de.klangraum.sued.R
import de.klangraum.sued.core.Controller
import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.DurableState
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Levels
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.data.StateStore
import de.klangraum.sued.device.BondedDeviceRegistry
import de.klangraum.sued.diag.DiagCapabilities
import de.klangraum.sued.diag.DiagClock
import de.klangraum.sued.diag.DiagnosticsCollector
import de.klangraum.sued.diag.DiagnosticsExporter as Ws5cDiagnosticsExporter
import de.klangraum.sued.diag.TransportLabel
import de.klangraum.sued.device.DeviceModel
import de.klangraum.sued.device.DevicePortResult
import de.klangraum.sued.device.DeviceTarget
import de.klangraum.sued.device.RegistryResult
import de.klangraum.sued.device.TargetSupport
import de.klangraum.sued.ui.UiHost
import de.klangraum.sued.ui.UiHostRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Concrete permission prompt request; [cause] is safe to show and to log. */
data class PermissionRequest(
    val permission: String,
    val cause: String,
)

/**
 * Single app-wide state owner (WS5b).
 *
 * - Implements every [KlangraumActions] entry point; the six client-mandated
 *   exact signatures are the regular event path.
 * - Owns one [Controller] per device session. A new session always creates a
 *   new Controller; the controller requests a fresh generation from the port
 *   when the transport reports the connection.
 * - Serializes commands through [SessionBus]; device I/O runs on a
 *   single-threaded [Dispatchers.IO] view, never on the UI thread.
 * - Keeps requested (not yet confirmed) and confirmed (read-back) levels
 *   separate, derives restoreOpen from the controller, and persists the
 *   durable snapshot after every relevant change.
 */
class AppViewModel internal constructor(
    context: Context,
    private val store: StateStore,
    private val registry: BondedDeviceRegistry,
    private val bus: SessionBus,
    io: CoroutineDispatcher,
    private val clock: Clock,
    private val debounceMs: Long,
    private val connectTimeoutMs: Long,
    private val requestTimeoutMs: Long,
) : KlangraumActions, UiHost {

    private val appContext = context.applicationContext
    private val scope: CoroutineScope = bus.scope
    private val ioDispatcher: CoroutineDispatcher = io
    private val deviceDispatcher: CoroutineDispatcher = io.limitedParallelism(1)

    private val _uiState: MutableStateFlow<AppUiState>
    override val uiState: StateFlow<AppUiState>

    /** The UI host's action surface is this same view model (single state owner). */
    override val actions: KlangraumActions
        get() = this

    private val _deviceTargets = MutableStateFlow<List<DeviceTarget>>(emptyList())
    val deviceTargets: StateFlow<List<DeviceTarget>> = _deviceTargets.asStateFlow()

    private val _permissionRequests = MutableSharedFlow<PermissionRequest>(
        replay = 0,
        extraBufferCapacity = 1,
    )
    val permissionRequests: SharedFlow<PermissionRequest> = _permissionRequests.asSharedFlow()

    @Volatile
    private var currentSession: Session? = null

    @Volatile
    private var preselectedProfile: EqProfile = EqProfile.NEUTRAL

    /** The profile the controller believes it writes (core supports N/S natively). */
    @Volatile
    private var coreProfile: EqProfile = EqProfile.NEUTRAL

    @Volatile
    private var lastPhysicalEq: Map<EqBand, Int>? = null

    private var confirmationJob: Job? = null
    private var pendingPermissionAction: PermissionAction = PermissionAction.CONNECT

    /**
     * Custom EQ bands consciously activated for the current session, or null.
     * Set only by [applyCustomEq]; cleared by presets, OFF and session teardown.
     * The stored draft itself is never activated automatically.
     */
    @Volatile
    private var activeCustomEq: Map<EqBand, Int>? = null

    /**
     * Port-level EQ state captured before the first custom activation of the
     * current custom-EQ episode. Reset restores this baseline physically.
     */
    private data class CustomEqBaseline(
        val logicalBands: Map<EqBand, Int>?,
        val applyEqOverride: Map<EqBand, Int>?,
    )

    @Volatile
    private var customEqBaseline: CustomEqBaseline? = null

    /** After an explicit system-tile decline, further taps show manual steps only. */
    @Volatile
    private var tileAddDeclined: Boolean = false

    private val pendingChecks = ConcurrentHashMap<Long, CompletableDeferred<DeviceReading?>>()
    private val nextCheckId = AtomicLong(-1L)

    private val diagnosticsCollector =
        DiagnosticsCollector(DiagClock { clock.millis() })
    private val diagnosticsFormatter = Ws5cDiagnosticsExporter()

    private enum class PermissionAction { CONNECT, CHECK }

    init {
        val simulatorSelected = store.simulatorEnabled
        _uiState = MutableStateFlow(
            AppUiState(
                connection = if (simulatorSelected) {
                    ConnectionState.DISCONNECTED
                } else {
                    ConnectionState.NO_DEVICE
                },
                deviceLabel = if (simulatorSelected) SIMULATOR_LABEL else null,
                isSimulator = simulatorSelected,
                eqConsentGranted = store.eqConsentGranted,
                customEq = store.customEq,
            ),
        )
        uiState = _uiState.asStateFlow()
        bus.failureHandler = { command, error -> onBusFailure(command, error) }
        if (bus.simPortProvider == null) {
            bus.simPortProvider = DefaultSimPortProvider(
                context = appContext,
                scope = scope,
                dispatcher = deviceDispatcher,
            )
        }
    }

    // ------------------------------------------------------------- session model

    private inner class Session(
        val isSimulator: Boolean,
        val target: DeviceTarget?,
        val capabilities: DeviceCapabilities,
        val port: SessionPort,
        val controller: Controller,
        val simHandle: SimPortHandle?,
    ) {
        @Volatile
        var active: Boolean = true

        @Volatile
        var connected: Boolean = false

        @Volatile
        var supported: Boolean = true

        @Volatile
        var connectError: String? = null

        val connectedDeferred = CompletableDeferred<Boolean>()
    }

    private inner class Hooks(
        val connected: (String) -> Unit,
        val disconnected: () -> Unit,
        val read: (Long, Int, DeviceReading?) -> Unit,
        val write: (Long, Int, ProfileChange, Boolean) -> Unit,
        val notification: (Int, String, DeviceReading) -> Unit,
    )

    /**
     * Per-session port wrapper. It owns the generation counter, translates the
     * app-level EQ override (D/H presets) to/from the core's logical profile,
     * and dispatches every transport call onto the single device thread.
     */
    private inner class SessionPort(
        private val delegate: DevicePort,
        private val hooks: Hooks,
    ) : DevicePort, DevicePort.Callback {
        @Volatile
        private var callback: DevicePort.Callback? = null

        @Volatile
        var active: Boolean = true
            private set

        @Volatile
        var currentGeneration: Int = 0
            private set

        /** Physical EQ to write in place of the core's logical profile, if any. */
        @Volatile
        var applyEqOverride: Map<EqBand, Int>? = null

        /** Logical profile bands the controller expects to read back. */
        @Volatile
        var logicalBands: Map<EqBand, Int>? = null

        /** Device has no usable EQ: writes leave EQ untouched, reads map it to logical. */
        @Volatile
        var stripEq: Boolean = false

        /** Next issued read is the activation snapshot and must stay physically exact. */
        @Volatile
        var rawReadPassThrough: Boolean = false

        private val rawReadIds = HashSet<Long>()

        @Volatile
        var onPhysicalRead: ((DeviceReading) -> Unit)? = null

        @Volatile
        var onWriteRequest: ((ProfileChange) -> Unit)? = null

        override fun setCallback(callback: DevicePort.Callback) {
            this.callback = callback
            delegate.setCallback(this)
        }

        override fun connect() {
            dispatch(onError = { callback?.onDisconnected() }) {
                delegate.connect()
            }
        }

        override fun disconnect() {
            dispatch(onError = { callback?.onDisconnected() }) {
                delegate.disconnect()
            }
        }

        override fun createGeneration(): Int {
            val generation = delegate.createGeneration()
            currentGeneration = generation
            return generation
        }

        override fun requestRead(requestId: Long, generation: Int) {
            if (!active) return
            if (rawReadPassThrough) {
                rawReadPassThrough = false
                rawReadIds.add(requestId)
            }
            dispatch(onError = { callback?.onReadResult(requestId, generation, null) }) {
                delegate.requestRead(requestId, generation)
            }
        }

        override fun requestWrite(requestId: Long, generation: Int, change: ProfileChange) {
            if (!active) return
            val outgoing = transformWrite(change)
            onWriteRequest?.invoke(outgoing)
            dispatch(onError = { callback?.onWriteResult(requestId, generation, outgoing, false) }) {
                delegate.requestWrite(requestId, generation, outgoing)
            }
        }

        fun deactivate() {
            active = false
            callback = null
            onPhysicalRead = null
            onWriteRequest = null
        }

        /** Disconnect without delivering callbacks into a dead session. */
        fun shutdown() {
            active = false
            callback = null
            onPhysicalRead = null
            onWriteRequest = null
            scope.launch(deviceDispatcher) {
                runCatching { delegate.disconnect() }
            }
        }

        private fun transformWrite(change: ProfileChange): ProfileChange {
            if (stripEq) return change.copy(eq = emptyMap())
            val override = applyEqOverride ?: return change
            val logical = logicalBands ?: return change
            return if (
                change.mode == Mode.AWARENESS &&
                change.attenuation != null &&
                change.eq == logical
            ) {
                change.copy(eq = override)
            } else {
                change
            }
        }

        private fun mapReading(reading: DeviceReading): DeviceReading {
            if (stripEq) {
                val logical = logicalBands ?: return reading
                return reading.copy(eq = logical)
            }
            val override = applyEqOverride ?: return reading
            val logical = logicalBands ?: return reading
            return if (reading.eq == override) reading.copy(eq = logical) else reading
        }

        private fun dispatch(onError: (() -> Unit)? = null, block: () -> Unit) {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                try {
                    block()
                } catch (_: Throwable) {
                    onError?.invoke()
                }
            }
        }

        // ------------------------------------------------- delegate callbacks

        override fun onConnected(deviceId: String) {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                callback?.onConnected(deviceId)
                hooks.connected(deviceId)
            }
        }

        override fun onDisconnected() {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                callback?.onDisconnected()
                hooks.disconnected()
            }
        }

        override fun onReadResult(requestId: Long, generation: Int, reading: DeviceReading?) {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                reading?.let { onPhysicalRead?.invoke(it) }
                val passRaw = rawReadIds.remove(requestId)
                val mapped = if (reading == null || passRaw) reading else mapReading(reading)
                callback?.onReadResult(requestId, generation, mapped)
                hooks.read(requestId, generation, reading)
            }
        }

        override fun onWriteResult(
            requestId: Long,
            generation: Int,
            change: ProfileChange,
            success: Boolean,
        ) {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                callback?.onWriteResult(requestId, generation, change, success)
                hooks.write(requestId, generation, change, success)
            }
        }

        override fun onNotification(generation: Int, deviceId: String, reading: DeviceReading) {
            if (!active) return
            scope.launch(deviceDispatcher) {
                if (!active) return@launch
                onPhysicalRead?.invoke(reading)
                callback?.onNotification(generation, deviceId, mapReading(reading))
                hooks.notification(generation, deviceId, reading)
            }
        }
    }

    // ------------------------------------------------------------- UI actions

    override fun setLevel(level: Int) {
        val clamped = level.coerceIn(0, Levels.MAX_ACTIVE)
        // Optimistic requested state; execution clears it if the action is
        // rejected (no session, unsupported, or missing EQ consent).
        _uiState.update { it.copy(requestedLevel = clamped) }
        bus.submit(
            levelCommand(timeoutMs = requestTimeoutMs + 5_000L) {
                executeSetLevel(clamped)
            },
        )
    }

    override fun switchOff() {
        _uiState.update { it.copy(requestedLevel = 0) }
        bus.submit(offCommand(timeoutMs = requestTimeoutMs + 5_000L) { executeSwitchOff() })
    }

    override fun onDeviceSessionStarted() {
        bus.submit(
            normalCommand(tag = "session-started") { executeSessionStarted() },
        )
    }

    override fun onLauncherOpen() {
        bus.submit(
            normalCommand(tag = "launcher-open") { executeLauncherOpen() },
        )
    }

    override fun applySpeech() {
        bus.submit(
            normalCommand(tag = "speech") { executeApplySpeech() },
        )
    }

    override fun retryRestore() {
        bus.submit(
            normalCommand(tag = "retry-restore") { executeRetryRestore() },
        )
    }

    override fun applyPreset(profile: EqProfile) {
        bus.submit(
            normalCommand(tag = "preset") { executeApplyPreset(profile) },
        )
    }

    override fun setCustomEq(band: EqBand, value: Int) {
        val updated = store.customEq.toMutableMap().apply { put(band, value) }
        store.customEq = updated
        _uiState.update { it.copy(customEq = updated) }
    }

    override fun resetCustomEq() {
        val reset = mapOf(
            EqBand.BASS to 0,
            EqBand.MID to 0,
            EqBand.TREBLE to 0,
        )
        store.customEq = reset
        _uiState.update { it.copy(customEq = reset) }
        if (activeCustomEq == null) return
        // Amendment 2026-12-17: an APPLIED custom EQ is reverted on the device
        // through the same write + read-back path as a preset. Without an
        // applied custom EQ the reset stays draft-only.
        bus.submit(
            normalCommand(tag = "custom-eq-reset", timeoutMs = requestTimeoutMs + 5_000L) {
                executeResetCustomEq()
            },
        )
    }

    override fun applyCustomEq() {
        bus.submit(
            normalCommand(tag = "custom-eq") { executeApplyCustomEq() },
        )
    }

    override fun requestAddTiles() {
        // Pre-33, after a decline, or without a foreground activity: the
        // honest manual edit-view instructions are the only path.
        if (Build.VERSION.SDK_INT < 33 || tileAddDeclined) {
            showManualTileInstructions()
            return
        }
        val launcher = bus.tileAddLauncher
        if (launcher == null) {
            showManualTileInstructions()
            return
        }
        val started = try {
            launcher.requestAddTiles(::onTileAddOutcome)
        } catch (_: Throwable) {
            false
        }
        if (!started) showManualTileInstructions()
    }

    override fun requestConnect() {
        bus.submit(
            normalCommand(
                tag = "connect",
                timeoutMs = connectTimeoutMs + requestTimeoutMs + 5_000L,
                maxRetries = 1,
            ) { executeRequestConnect() },
        )
    }

    override fun selectDevice(identityHash: String) {
        bus.submit(
            normalCommand(
                tag = "connect",
                timeoutMs = connectTimeoutMs + requestTimeoutMs + 5_000L,
                maxRetries = 1,
            ) { executeSelectDeviceByHash(identityHash) },
        )
    }

    private suspend fun executeSelectDeviceByHash(identityHash: String) {
        val targets = withContext(ioDispatcher) { registry.bondedTargets() }
        val list = when (targets) {
            is RegistryResult.Success -> targets.targets
            else -> {
                setConnectionState(ConnectionState.NO_DEVICE, "No paired target device selected")
                return
            }
        }
        val target = list.firstOrNull { it.identityHash == identityHash }
        if (target == null) {
            setConnectionState(ConnectionState.NO_DEVICE, "Selected device is no longer paired")
            return
        }
        _uiState.update { it.copy(deviceCandidates = emptyList()) }
        executeSelectDevice(target)
        executeRequestConnect()
    }

    override fun checkConnection() {
        bus.submit(
            normalCommand(
                tag = "check",
                timeoutMs = requestTimeoutMs + 2_000L,
                maxRetries = 1,
            ) { executeCheckConnection() },
        )
    }

    override fun grantEqConsent() {
        if (store.eqConsentGranted) return
        store.eqConsentGranted = true
        _uiState.update {
            it.copy(
                eqConsentGranted = true,
                message = "EQ writes enabled",
                errorCause = null,
            )
        }
    }

    override fun selectSimulator(enabled: Boolean) {
        bus.submit(
            modeCommand(
                tag = "simulator-mode",
                timeoutMs = connectTimeoutMs + requestTimeoutMs + 5_000L,
            ) { executeSelectSimulator(enabled) },
        )
    }

    override fun injectSimFault(fault: SimFault) {
        bus.submit(
            normalCommand(tag = "sim-fault") { executeInjectSimFault(fault) },
        )
    }

    override fun exportDiagnostics(): String? {
        // Redact the display label before handing state to any exporter.
        val state = _uiState.value.copy(deviceLabel = null)
        return try {
            runBlocking(Dispatchers.IO) {
                bus.diagnosticsExporter?.export(appContext, state)
                    ?: writeFallbackDiagnostics()
            }
        } catch (_: Throwable) {
            _uiState.update { it.copy(errorCause = "Diagnostics export failed") }
            null
        }
    }

    override fun dismissMessage() {
        _uiState.update { it.copy(message = null) }
    }

    // ------------------------------------------------------------- tile-add flow

    private fun onTileAddOutcome(outcome: TileAddOutcome) {
        when (outcome) {
            TileAddOutcome.ADDED -> {
                tileAddDeclined = false
                _uiState.update {
                    it.copy(
                        message = appContext.getString(R.string.tile_add_success),
                        errorCause = null,
                    )
                }
            }
            TileAddOutcome.ALREADY_ADDED -> {
                tileAddDeclined = false
                _uiState.update {
                    it.copy(
                        message = appContext.getString(R.string.tile_add_already),
                        errorCause = null,
                    )
                }
            }
            TileAddOutcome.DECLINED -> {
                // No re-prompt spam: later taps show the manual path only.
                tileAddDeclined = true
                showManualTileInstructions()
            }
            TileAddOutcome.FAILED -> showManualTileInstructions()
        }
    }

    /** Honest fallback: the manual Quick-Settings edit-view instructions. */
    private fun showManualTileInstructions() {
        _uiState.update {
            it.copy(
                message = appContext.getString(R.string.tile_help_steps),
                errorCause = null,
            )
        }
    }

    // ------------------------------------------------------------- extra glue for WS5a

    /** Permission result from the activity; retries the conscious action on grant. */
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            _uiState.update { it.copy(errorCause = null) }
            when (pendingPermissionAction) {
                PermissionAction.CONNECT -> requestConnect()
                PermissionAction.CHECK -> checkConnection()
            }
        } else {
            _uiState.update {
                it.copy(
                    connection = ConnectionState.NEEDS_PERMISSION,
                    errorCause = "Bluetooth permission denied. Retry to grant access.",
                )
            }
        }
    }

    /** Refresh the bonded target list. Does not trigger a permission prompt. */
    fun refreshDevices() {
        scope.launch(ioDispatcher) {
            when (val result = registry.bondedTargets()) {
                is RegistryResult.Success -> {
                    _deviceTargets.value = result.targets
                    val selected = store.selectedDeviceHash
                    val target = result.targets.firstOrNull { it.identityHash == selected }
                    if (target != null) {
                        _uiState.update { it.copy(deviceLabel = target.label) }
                    }
                }
                RegistryResult.MissingPermission -> {
                    _deviceTargets.value = emptyList()
                    if (currentSession == null) {
                        _uiState.update {
                            it.copy(
                                connection = ConnectionState.NEEDS_PERMISSION,
                                errorCause = "Bluetooth permission not granted",
                            )
                        }
                    }
                }
                RegistryResult.NoAdapter -> {
                    _deviceTargets.value = emptyList()
                    if (currentSession == null) {
                        _uiState.update {
                            it.copy(
                                connection = ConnectionState.OFFLINE,
                                errorCause = "Bluetooth adapter unavailable",
                            )
                        }
                    }
                }
                RegistryResult.BluetoothOff -> {
                    _deviceTargets.value = emptyList()
                    if (currentSession == null) {
                        _uiState.update {
                            it.copy(
                                connection = ConnectionState.OFFLINE,
                                errorCause = "Bluetooth is turned off",
                            )
                        }
                    }
                }
            }
        }
    }

    /** Conscious device selection from the device list; disables simulator mode. */
    fun selectDevice(target: DeviceTarget) {
        bus.submit(
            modeCommand(tag = "select-device") { executeSelectDevice(target) },
        )
    }

    /** Stop device work and drop queued commands (tests / explicit teardown). */
    fun shutdown() {
        confirmationJob?.cancel()
        stopCurrentSession()
        bus.cancelAll()
    }

    // ------------------------------------------------------------- command bodies

    private suspend fun executeSetLevel(level: Int) {
        if (level <= 0) {
            executeSwitchOff()
            return
        }
        val session = currentSession
        if (session == null || !session.connected) {
            _uiState.update { it.copy(requestedLevel = null) }
            setError("No active device session")
            return
        }
        if (!session.supported) {
            _uiState.update { it.copy(requestedLevel = null) }
            setError("Unsupported device model")
            return
        }
        // Without EQ consent the ambient control still works: the port strips
        // the EQ part from writes so the device EQ values stay untouched
        // (client rule: ambient regulation usable independently of EQ consent).
        val consentMissing = !store.eqConsentGranted
        val snapshotMissing = onDevice { session.controller.exportDurable().snapshot == null }
        _uiState.update {
            it.copy(
                requestedLevel = level,
                preselectedProfile = preselectedProfile,
                errorCause = null,
            )
        }
        onDevice {
            session.port.stripEq = !session.capabilities.eqControl || consentMissing
            session.port.logicalBands = coreProfile.bands
            session.port.applyEqOverride = if (consentMissing) null else overrideForPreselection()
            if (snapshotMissing) session.port.rawReadPassThrough = true
            session.controller.onSetLevel(level)
            syncFromController()
            persistDurable(session)
        }
        scheduleConfirmationTimeout(level)
    }

    private suspend fun executeSwitchOff() {
        confirmationJob?.cancel()
        activeCustomEq = null
        val session = currentSession
        if (session == null) {
            _uiState.update {
                it.copy(
                    requestedLevel = null,
                    intentLevel = 0,
                    preselectedProfile = EqProfile.NEUTRAL,
                    restoreOpen = false,
                )
            }
            return
        }
        if (!session.connected) {
            stopCurrentSession()
            _uiState.update {
                it.copy(
                    connection = ConnectionState.DISCONNECTED,
                    requestedLevel = null,
                    intentLevel = 0,
                    preselectedProfile = EqProfile.NEUTRAL,
                    restoreOpen = false,
                )
            }
            return
        }
        preselectedProfile = EqProfile.NEUTRAL
        coreProfile = EqProfile.NEUTRAL
        _uiState.update {
            it.copy(
                connection = ConnectionState.CONNECTED,
                deviceLabel = if (session.isSimulator) SIMULATOR_LABEL else session.target?.label,
                isSimulator = session.isSimulator,
                capabilities = session.capabilities,
                requestedLevel = 0,
                preselectedProfile = EqProfile.NEUTRAL,
            )
        }
        onDevice {
            // Restores must always use the physically exact snapshot.
            session.port.applyEqOverride = null
            session.port.logicalBands = EqProfile.NEUTRAL.bands
            session.controller.onOff()
            syncFromController()
            persistDurable(session)
        }
        awaitOffSettled(session)
        onDevice {
            syncFromController()
            persistDurable(session)
        }
    }

    /**
     * Wait until the controller has finished the OFF read/restore sequence
     * (or opened a manual restore). Used before a controlled mode/device
     * switch so teardown cannot strand the device in an app-applied state.
     */
    private suspend fun awaitOffSettled(session: Session) {
        withTimeoutOrNull(requestTimeoutMs) {
            while (session.active) {
                val settled = onDevice {
                    session.controller.exportDurable().snapshot == null ||
                        session.controller.intentLabel == "0N!"
                }
                if (settled) break
                kotlinx.coroutines.delay(20L)
            }
        }
    }

    private suspend fun executeSessionStarted() {
        val session = currentSession ?: return
        if (!session.connected) return
        preselectedProfile = EqProfile.NEUTRAL
        coreProfile = EqProfile.NEUTRAL
        lastPhysicalEq = null
        activeCustomEq = null
        session.port.applyEqOverride = null
        session.port.stripEq = false
        session.port.logicalBands = EqProfile.NEUTRAL.bands
        if (!session.supported) {
            _uiState.update {
                it.copy(
                    connection = ConnectionState.UNSUPPORTED,
                    deviceLabel = if (session.isSimulator) SIMULATOR_LABEL else session.target?.label,
                    isSimulator = session.isSimulator,
                    errorCause = "Unsupported device model",
                    message = null,
                )
            }
            stopCurrentSession()
            return
        }
        val (supported, capabilities) = onDevice {
            if (session.isSimulator) {
                for (fault in store.simFaultConfig) {
                    session.simHandle?.injectFault(fault)
                }
            }
            val supported = !session.isSimulator || refreshSimIdentity(session)
            val capabilities = if (session.isSimulator) {
                session.simHandle?.capabilities ?: session.capabilities
            } else {
                session.capabilities
            }
            session.port.stripEq = !capabilities.eqControl || !store.eqConsentGranted
            session.port.logicalBands = coreProfile.bands
            syncFromController()
            persistDurable(session)
            supported to capabilities
        }
        if (!supported) {
            _uiState.update {
                it.copy(
                    connection = ConnectionState.UNSUPPORTED,
                    deviceLabel = SIMULATOR_LABEL,
                    isSimulator = true,
                    errorCause = "Unsupported device model",
                    message = null,
                )
            }
            stopCurrentSession()
            return
        }
        _uiState.update {
            it.copy(
                connection = ConnectionState.CONNECTED,
                deviceLabel = if (session.isSimulator) SIMULATOR_LABEL else session.target?.label,
                isSimulator = session.isSimulator,
                capabilities = capabilities,
                requestedLevel = null,
                errorCause = null,
                message = null,
            )
        }
    }

    /** Re-reads the simulated identity after fault injection; false = unsupported. */
    private fun refreshSimIdentity(session: Session): Boolean {
        val supported = session.simHandle?.isSupported ?: true
        session.supported = supported
        val capabilities = session.simHandle?.capabilities
        if (capabilities != null) {
            session.port.stripEq = !capabilities.eqControl || !store.eqConsentGranted
            session.port.logicalBands = coreProfile.bands
            _uiState.update { it.copy(capabilities = capabilities) }
        }
        return supported
    }

    private suspend fun executeLauncherOpen() {
        preselectedProfile = EqProfile.NEUTRAL
        activeCustomEq = null
        _uiState.update { it.copy(preselectedProfile = EqProfile.NEUTRAL) }
        val session = currentSession ?: return
        if (!session.connected) return
        if (!session.supported) return
        // OPEN in OFF is preselection only; without consent no write is allowed.
        if (!store.eqConsentGranted) return

        val wasCoreProfile = coreProfile
        val hadOverride = session.port.applyEqOverride != null
        onDevice {
            session.port.applyEqOverride = null
            session.port.logicalBands = EqProfile.NEUTRAL.bands
            session.controller.onOpen()
            val level = parseIntentLevel(session.controller.intentLabel)
            if (level > 0 && wasCoreProfile == EqProfile.NEUTRAL && hadOverride) {
                // Core already believes the profile is N; force the physical N write.
                session.controller.onSetLevel(level)
            }
            coreProfile = EqProfile.NEUTRAL
            syncFromController()
            persistDurable(session)
        }
    }

    private suspend fun executeApplySpeech() {
        preselectedProfile = EqProfile.SPRACHE
        _uiState.update { it.copy(preselectedProfile = EqProfile.SPRACHE) }
        val session = currentSession ?: return
        if (!session.connected) return
        if (!session.supported) {
            setError("Unsupported device model")
            return
        }
        if (!store.eqConsentGranted) {
            setError("EQ consent required before writing device settings")
            return
        }
        if (session.port.stripEq) {
            setError("Device EQ is not supported")
            return
        }
        coreProfile = EqProfile.SPRACHE
        activeCustomEq = null
        onDevice {
            session.port.applyEqOverride = null
            session.port.logicalBands = EqProfile.SPRACHE.bands
            session.controller.onSpeech()
            syncFromController()
            persistDurable(session)
        }
    }

    private suspend fun executeApplyPreset(profile: EqProfile) {
        if (profile == EqProfile.SPRACHE) {
            executeApplySpeech()
            return
        }
        preselectedProfile = profile
        _uiState.update { it.copy(preselectedProfile = profile) }
        val session = currentSession ?: return
        if (!session.connected) return
        if (!session.supported) {
            setError("Unsupported device model")
            return
        }
        if (!store.eqConsentGranted) {
            setError("EQ consent required before writing device settings")
            return
        }
        if (session.port.stripEq) {
            setError("Device EQ is not supported")
            return
        }

        activeCustomEq = null
        when (profile) {
            EqProfile.NEUTRAL -> {
                val wasCoreProfile = coreProfile
                val hadOverride = session.port.applyEqOverride != null
                val physicalNotNeutral = lastPhysicalEq
                    ?.let { EqProfile.forBands(it) != EqProfile.NEUTRAL }
                    ?: false
                onDevice {
                    session.port.applyEqOverride = null
                    session.port.logicalBands = EqProfile.NEUTRAL.bands
                    session.controller.onOpen()
                    val level = parseIntentLevel(session.controller.intentLabel)
                    if (
                        level > 0 &&
                        wasCoreProfile == EqProfile.NEUTRAL &&
                        (hadOverride || physicalNotNeutral)
                    ) {
                        session.controller.onSetLevel(level)
                    }
                    coreProfile = EqProfile.NEUTRAL
                    syncFromController()
                    persistDurable(session)
                }
            }
            EqProfile.WENIGER_DROEHNEN, EqProfile.SANFTE_HOEHEN -> {
                val logical = coreProfile
                onDevice {
                    session.port.logicalBands = logical.bands
                    session.port.applyEqOverride = profile.bands
                    val level = parseIntentLevel(session.controller.intentLabel)
                    if (level > 0) {
                        if (session.controller.exportDurable().snapshot == null) {
                            session.port.rawReadPassThrough = true
                        }
                        session.controller.onSetLevel(level)
                    }
                    syncFromController()
                    persistDurable(session)
                }
            }
            EqProfile.SPRACHE -> Unit
        }
    }

    /**
     * Conscious custom-EQ activation (amendment 2026-12-17). Reuses the
     * port-level override mechanism of the D/H presets: the core keeps its
     * logical profile, the physical write carries the stored draft, and the
     * read-back is mapped back to the logical bands. Draft edits/reset alone
     * never reach this path.
     */
    private suspend fun executeApplyCustomEq() {
        val session = currentSession
        if (session == null || !session.connected) {
            setError("No active device session")
            return
        }
        if (!session.supported) {
            setError("Unsupported device model")
            return
        }
        if (!store.eqConsentGranted) {
            setError("EQ consent required before writing device settings")
            return
        }
        if (session.port.stripEq) {
            setError("Device EQ is not supported")
            return
        }

        val custom = store.customEq
        if (activeCustomEq == null) {
            customEqBaseline = CustomEqBaseline(
                logicalBands = session.port.logicalBands,
                applyEqOverride = session.port.applyEqOverride,
            )
        }
        activeCustomEq = custom
        val logical = coreProfile
        val level = onDevice {
            session.port.logicalBands = logical.bands
            session.port.applyEqOverride = custom
            val current = parseIntentLevel(session.controller.intentLabel)
            if (current > 0) {
                if (session.controller.exportDurable().snapshot == null) {
                    session.port.rawReadPassThrough = true
                }
                session.controller.onSetLevel(current)
            }
            syncFromController()
            persistDurable(session)
            current
        }
        _uiState.update {
            it.copy(
                message = appContext.getString(
                    if (level > 0) R.string.custom_eq_applied else R.string.custom_eq_armed,
                ),
                errorCause = null,
            )
        }
    }

    /**
     * Restores the pre-custom session baseline on the device (amendment
     * 2026-12-17): the port-level EQ override and logical bands are put back,
     * then the current level is re-written so the physical baseline is
     * restored and confirmed by read-back, exactly like the preset path.
     */
    private suspend fun executeResetCustomEq() {
        val session = currentSession
        val baseline = customEqBaseline
        activeCustomEq = null
        customEqBaseline = null
        if (session == null || !session.connected || baseline == null) return
        if (!session.supported || !store.eqConsentGranted || session.port.stripEq) return
        onDevice {
            session.port.logicalBands = baseline.logicalBands
            session.port.applyEqOverride = baseline.applyEqOverride
            val level = parseIntentLevel(session.controller.intentLabel)
            if (level > 0) {
                if (session.controller.exportDurable().snapshot == null) {
                    session.port.rawReadPassThrough = true
                }
                session.controller.onSetLevel(level)
            }
            syncFromController()
            persistDurable(session)
        }
    }

    private suspend fun executeRetryRestore() {
        val session = currentSession ?: return
        if (!session.connected) return
        if (!session.supported) return
        preselectedProfile = EqProfile.NEUTRAL
        coreProfile = EqProfile.NEUTRAL
        activeCustomEq = null
        onDevice {
            session.port.applyEqOverride = null
            session.port.logicalBands = EqProfile.NEUTRAL.bands
            session.controller.onRetry()
            syncFromController()
            persistDurable(session)
        }
    }

    private suspend fun executeRequestConnect() {
        // Simulator sessions need no Bluetooth permission or adapter.
        if (store.simulatorEnabled) {
            if (currentSession != null) {
                executeSwitchOff()
                stopCurrentSession()
            }
            startSimulatorFromProvider()
            return
        }
        if (!hasBluetoothPermission()) {
            requestPermission(
                PermissionAction.CONNECT,
                "Bluetooth permission is required to reach your paired device",
            )
            return
        }
        when (bluetoothAvailability()) {
            BluetoothAvailability.NO_ADAPTER -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth adapter unavailable")
                return
            }
            BluetoothAvailability.OFF -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth is turned off")
                return
            }
            BluetoothAvailability.READY -> Unit
        }
        // Reconnect is also a controlled switch: restore the device first.
        if (currentSession != null) {
            executeSwitchOff()
            stopCurrentSession()
        }
        val target = resolveTarget()
        if (target == null) return
        if (target.support == TargetSupport.UNSUPPORTED) {
            setConnectionState(
                ConnectionState.UNSUPPORTED,
                target.supportCause ?: "Unsupported device model",
            )
            return
        }
        val result = withContext(ioDispatcher) { bus.devicePortSource.portFor(target) }
        when (result) {
            is DevicePortResult.Unavailable -> {
                setConnectionState(ConnectionState.ERROR, result.cause)
            }
            is DevicePortResult.Unsupported -> {
                setConnectionState(ConnectionState.UNSUPPORTED, result.cause)
            }
            is DevicePortResult.Success -> connectReal(target, result)
        }
    }

    private suspend fun executeCheckConnection() {
        // Simulator sessions need no Bluetooth permission or adapter.
        if (store.simulatorEnabled) {
            val simSession = currentSession
            if (simSession == null || !simSession.connected || !simSession.isSimulator) {
                _uiState.update {
                    it.copy(message = "No active simulator session", errorCause = null)
                }
                return
            }
            checkSession(simSession)
            return
        }
        if (!hasBluetoothPermission()) {
            requestPermission(
                PermissionAction.CHECK,
                "Checking the connection requires Bluetooth permission",
            )
            return
        }
        when (bluetoothAvailability()) {
            BluetoothAvailability.NO_ADAPTER -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth adapter unavailable")
                return
            }
            BluetoothAvailability.OFF -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth is turned off")
                return
            }
            BluetoothAvailability.READY -> Unit
        }
        val session = currentSession
        if (session == null || !session.connected) {
            _uiState.update {
                it.copy(message = "No active device session", errorCause = null)
            }
            return
        }
        checkSession(session)
    }

    private suspend fun checkSession(session: Session) {
        val requestId = nextCheckId.getAndDecrement()
        val deferred = CompletableDeferred<DeviceReading?>()
        pendingChecks[requestId] = deferred
        onDevice {
            session.port.requestRead(requestId, session.port.currentGeneration)
        }
        val reading = try {
            withTimeoutOrNull(requestTimeoutMs) { deferred.await() }
        } finally {
            pendingChecks.remove(requestId)
        }
        if (reading == null) {
            throw RuntimeException("No response to status read")
        }
        _uiState.update { it.copy(message = "Connection OK", errorCause = null) }
    }

    private suspend fun executeSelectSimulator(enabled: Boolean) {
        if (enabled) {
            if (store.simulatorEnabled && currentSession?.isSimulator == true) return
            val provider = bus.simPortProvider
            if (provider == null) {
                setError("Simulator is not available")
                return
            }
            val handle = withContext(ioDispatcher) {
                provider.createSimPort(store.simFaultConfig)
            }
            if (handle == null) {
                setError("Simulator is not available")
                return
            }
            executeSwitchOff()
            stopCurrentSession()
            store.simulatorEnabled = true
            _uiState.update {
                it.copy(
                    isSimulator = true,
                    deviceLabel = SIMULATOR_LABEL,
                    connection = ConnectionState.DISCONNECTED,
                    requestedLevel = null,
                    confirmedLevel = null,
                    restoreOpen = false,
                    intentLevel = 0,
                    preselectedProfile = EqProfile.NEUTRAL,
                    message = "Simulation selected",
                    errorCause = null,
                )
            }
            startSimulatorSession(handle)
        } else {
            if (!store.simulatorEnabled) {
                // Already live: leave a real session untouched.
                if (currentSession?.isSimulator == true) {
                    executeSwitchOff()
                    stopCurrentSession()
                }
                return
            }
            executeSwitchOff()
            stopCurrentSession()
            store.simulatorEnabled = false
            _uiState.update {
                it.copy(
                    isSimulator = false,
                    deviceLabel = null,
                    connection = if (store.selectedDeviceHash == null) {
                        ConnectionState.NO_DEVICE
                    } else {
                        ConnectionState.DISCONNECTED
                    },
                    requestedLevel = null,
                    confirmedLevel = null,
                    restoreOpen = false,
                    intentLevel = 0,
                    preselectedProfile = EqProfile.NEUTRAL,
                    message = "Live mode",
                    errorCause = null,
                )
            }
        }
    }

    private suspend fun executeSelectDevice(target: DeviceTarget) {
        executeSwitchOff()
        stopCurrentSession()
        store.selectedDeviceHash = target.identityHash
        store.simulatorEnabled = false
        _uiState.update {
            it.copy(
                deviceLabel = target.label,
                isSimulator = false,
                connection = if (target.support == TargetSupport.SUPPORTED) {
                    ConnectionState.DISCONNECTED
                } else {
                    ConnectionState.UNSUPPORTED
                },
                errorCause = target.supportCause,
                requestedLevel = null,
                confirmedLevel = null,
                restoreOpen = false,
                intentLevel = 0,
                preselectedProfile = EqProfile.NEUTRAL,
                message = null,
            )
        }
    }

    private fun executeInjectSimFault(fault: SimFault) {
        val config = store.simFaultConfig.toMutableSet()
        if (!config.add(fault)) config.remove(fault)
        store.simFaultConfig = config
        val session = currentSession
        if (session?.isSimulator == true && session.connected) {
            val enabled = fault in config
            scope.launch(deviceDispatcher) {
                if (enabled) {
                    session.simHandle?.injectFault(fault)
                } else {
                    session.simHandle?.clearFault(fault)
                }
                if (!refreshSimIdentity(session)) {
                    _uiState.update {
                        it.copy(
                            connection = ConnectionState.UNSUPPORTED,
                            errorCause = "Unsupported device model",
                        )
                    }
                    stopCurrentSession()
                }
            }
            _uiState.update {
                it.copy(
                    message = if (enabled) {
                        "Simulator fault: ${fault.name}"
                    } else {
                        "Simulator fault cleared: ${fault.name}"
                    },
                )
            }
        } else {
            _uiState.update { it.copy(message = "Simulator fault armed: ${fault.name}") }
        }
    }

    // ------------------------------------------------------------- session lifecycle

    private suspend fun connectReal(
        target: DeviceTarget,
        result: DevicePortResult.Success,
    ) {
        stopCurrentSession()
        val session = createSession(
            delegate = result.port,
            capabilities = result.capabilities,
            isSimulator = false,
            target = target,
            durable = store.loadDurable(),
        )
        currentSession = session
        _uiState.update {
            it.copy(
                connection = ConnectionState.CONNECTING,
                deviceLabel = target.label,
                isSimulator = false,
                capabilities = result.capabilities,
                requestedLevel = null,
                errorCause = null,
                message = null,
            )
        }
        try {
            session.port.connect()
            val connected = withTimeoutOrNull(connectTimeoutMs) {
                session.connectedDeferred.await()
            }
            if (connected != true) {
                val cause = session.connectError ?: "Connection timed out"
                stopCurrentSession()
                throw RuntimeException(cause)
            }
        } catch (cancelled: CancellationException) {
            stopCurrentSession()
            throw cancelled
        }
    }

    private suspend fun startSimulatorFromProvider() {
        val provider = bus.simPortProvider
        if (provider == null) {
            setError("Simulator is not available")
            return
        }
        val handle = withContext(ioDispatcher) {
            provider.createSimPort(store.simFaultConfig)
        }
        if (handle == null) {
            setError("Simulator is not available")
            return
        }
        startSimulatorSession(handle)
    }

    private suspend fun startSimulatorSession(handle: SimPortHandle) {
        stopCurrentSession()
        val session = createSession(
            delegate = handle.port,
            capabilities = handle.capabilities,
            isSimulator = true,
            target = null,
            durable = store.loadSimDurable(),
            simHandle = handle,
        )
        currentSession = session
        _uiState.update {
            it.copy(
                connection = ConnectionState.CONNECTING,
                deviceLabel = SIMULATOR_LABEL,
                isSimulator = true,
                capabilities = handle.capabilities,
                requestedLevel = null,
                errorCause = null,
                message = null,
            )
        }
        try {
            session.port.connect()
            val connected = withTimeoutOrNull(connectTimeoutMs) {
                session.connectedDeferred.await()
            }
            if (connected != true) {
                stopCurrentSession()
                _uiState.update {
                    it.copy(
                        connection = ConnectionState.ERROR,
                        errorCause = "Simulator connection failed",
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            stopCurrentSession()
            throw cancelled
        }
    }

    private fun createSession(
        delegate: DevicePort,
        capabilities: DeviceCapabilities,
        isSimulator: Boolean,
        target: DeviceTarget?,
        durable: DurableState?,
        simHandle: SimPortHandle? = null,
    ): Session {
        lateinit var session: Session
        val hooks = Hooks(
            connected = { _ ->
                if (session.active) {
                    session.supported = session.simHandle?.isSupported ?: true
                    session.connected = true
                    diagnosticsCollector.beginSession(
                        transport = if (session.isSimulator) {
                            TransportLabel.SIMULATION
                        } else {
                            TransportLabel.BLUETOOTH_LE
                        },
                        capabilities = DiagCapabilities(
                            awarenessControl = session.capabilities.awarenessControl,
                            eqControl = session.capabilities.eqControl,
                            eqAffectsAmbientKnown = session.capabilities.eqAffectsAmbientKnown,
                        ),
                    )
                    diagnosticsCollector.recordConnected()
                    session.connectedDeferred.complete(true)
                    onDeviceSessionStarted()
                }
            },
            disconnected = {
                diagnosticsCollector.recordDisconnected()
                handleSessionDisconnected(session)
            },
            read = { requestId, _, reading ->
                if (session.active) {
                    if (requestId < 0) {
                        pendingChecks.remove(requestId)?.complete(reading)
                    }
                    reading?.let(diagnosticsCollector::recordActual)
                    syncFromController()
                    persistDurable(session)
                }
            },
            write = { _, _, _, success ->
                if (session.active) {
                    diagnosticsCollector.recordWriteAcknowledged(success)
                    syncFromController()
                    persistDurable(session)
                }
            },
            notification = { _, _, _ ->
                if (session.active) {
                    syncFromController()
                    persistDurable(session)
                }
            },
        )
        val port = SessionPort(delegate, hooks)
        val controller = Controller(port, scope, debounceMs, durable)
        session = Session(
            isSimulator = isSimulator,
            target = target,
            capabilities = capabilities,
            port = port,
            controller = controller,
            simHandle = simHandle,
        )
        port.stripEq = !capabilities.eqControl
        port.logicalBands = EqProfile.NEUTRAL.bands
        port.setCallback(controller)
        port.onPhysicalRead = { reading -> lastPhysicalEq = reading.eq }
        port.onWriteRequest = { change -> diagnosticsCollector.recordTarget(change) }
        controller.writeObserver = { persistDurable(session) }
        return session
    }

    private fun handleSessionDisconnected(session: Session) {
        if (currentSession !== session) return
        currentSession = null
        persistDurable(session)
        val wasConnected = session.connected
        if (!wasConnected) session.connectError = "Connection lost during setup"
        session.active = false
        session.connected = false
        session.port.deactivate()
        session.connectedDeferred.complete(false)
        session.simHandle?.close()
        confirmationJob?.cancel()
        preselectedProfile = EqProfile.NEUTRAL
        coreProfile = EqProfile.NEUTRAL
        activeCustomEq = null
        _uiState.update {
            it.copy(
                connection = ConnectionState.DISCONNECTED,
                confirmedLevel = null,
                requestedLevel = null,
                restoreOpen = false,
                intentLevel = 0,
                preselectedProfile = EqProfile.NEUTRAL,
                capabilities = DeviceCapabilities(),
                isSimulator = store.simulatorEnabled,
                deviceLabel = if (store.simulatorEnabled) SIMULATOR_LABEL else it.deviceLabel,
                message = if (wasConnected) "Device disconnected" else it.message,
            )
        }
    }

    private fun stopCurrentSession() {
        val session = currentSession ?: return
        currentSession = null
        // Controller state is confined to the device thread. The store routes
        // simulator sessions into their own namespace.
        scope.launch(deviceDispatcher) { persistDurable(session) }
        session.active = false
        session.connected = false
        session.connectedDeferred.complete(false)
        session.port.shutdown()
        val simHandle = session.simHandle
        if (simHandle != null) {
            scope.launch(deviceDispatcher) { simHandle.close() }
        }
        confirmationJob?.cancel()
        activeCustomEq = null
        _uiState.update {
            it.copy(
                requestedLevel = null,
                confirmedLevel = null,
                restoreOpen = false,
                intentLevel = 0,
                preselectedProfile = EqProfile.NEUTRAL,
                capabilities = DeviceCapabilities(),
            )
        }
    }

    // ------------------------------------------------------------- state helpers

    private fun overrideForPreselection(): Map<EqBand, Int>? {
        activeCustomEq?.let { return it }
        return when (preselectedProfile) {
            EqProfile.WENIGER_DROEHNEN, EqProfile.SANFTE_HOEHEN -> preselectedProfile.bands
            else -> null
        }
    }

    private fun syncFromController() {
        val session = currentSession
        val controller = session?.controller
        if (controller == null) {
            _uiState.update {
                it.copy(intentLevel = 0, confirmedLevel = null, restoreOpen = false)
            }
            return
        }
        val intentLabel = controller.intentLabel
        val deviceLabel = controller.deviceProfileLabel
        val intentLevel = parseIntentLevel(intentLabel)
        val confirmedLevel = parseConfirmedLevel(deviceLabel)
        val restoreOpen = intentLabel == "0N!"
        _uiState.update { state ->
            var requested = state.requestedLevel
            if (requested != null) {
                if (requested == 0) {
                    if (intentLevel == 0 && !restoreOpen) {
                        requested = null
                        confirmationJob?.cancel()
                    }
                } else if (confirmedLevel == requested) {
                    requested = null
                    confirmationJob?.cancel()
                }
            }
            state.copy(
                intentLevel = intentLevel,
                requestedLevel = requested,
                confirmedLevel = confirmedLevel,
                restoreOpen = restoreOpen,
                preselectedProfile = preselectedProfile,
            )
        }
    }

    private fun persistDurable(session: Session) {
        val durable = session.controller.exportDurable()
        if (session.isSimulator) {
            store.saveSimDurable(durable)
        } else {
            store.saveDurable(durable)
        }
    }

    private fun scheduleConfirmationTimeout(level: Int) {
        confirmationJob?.cancel()
        confirmationJob = scope.launch {
            kotlinx.coroutines.delay(requestTimeoutMs)
            if (_uiState.value.requestedLevel == level) {
                _uiState.update {
                    it.copy(
                        requestedLevel = null,
                        errorCause = "Level change not confirmed by device",
                    )
                }
            }
        }
    }

    private fun setConnectionState(state: ConnectionState, cause: String) {
        _uiState.update { it.copy(connection = state, errorCause = cause) }
    }

    private fun setError(cause: String) {
        _uiState.update { it.copy(errorCause = cause) }
    }

    private fun onBusFailure(command: SessionBus.Command, error: Throwable) {
        val cause = error.message ?: "Command failed"
        when (command.tag) {
            "connect" -> {
                stopCurrentSession()
                _uiState.update {
                    it.copy(
                        connection = ConnectionState.ERROR,
                        errorCause = cause,
                        requestedLevel = null,
                    )
                }
            }
            "check" -> _uiState.update { it.copy(errorCause = cause) }
            "level" -> _uiState.update {
                it.copy(requestedLevel = null, errorCause = cause)
            }
            else -> _uiState.update { it.copy(errorCause = cause) }
        }
    }

    // ------------------------------------------------------------- environment

    private enum class BluetoothAvailability { READY, OFF, NO_ADAPTER }

    private fun hasBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED

    private fun bluetoothAvailability(): BluetoothAvailability {
        val manager = appContext.getSystemService(android.bluetooth.BluetoothManager::class.java)
        val adapter = manager?.adapter ?: return BluetoothAvailability.NO_ADAPTER
        return if (adapter.isEnabled) BluetoothAvailability.READY else BluetoothAvailability.OFF
    }

    private fun requestPermission(action: PermissionAction, cause: String) {
        pendingPermissionAction = action
        _uiState.update {
            it.copy(connection = ConnectionState.NEEDS_PERMISSION, errorCause = cause)
        }
        _permissionRequests.tryEmit(
            PermissionRequest(Manifest.permission.BLUETOOTH_CONNECT, cause),
        )
    }

    private suspend fun resolveTarget(): DeviceTarget? {
        val selectedHash = store.selectedDeviceHash
        val targets = withContext(ioDispatcher) { registry.bondedTargets() }
        val available = when (targets) {
            is RegistryResult.Success -> targets.targets
            RegistryResult.MissingPermission -> {
                requestPermission(
                    PermissionAction.CONNECT,
                    "Bluetooth permission is required to reach your paired device",
                )
                return null
            }
            RegistryResult.NoAdapter -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth adapter unavailable")
                return null
            }
            RegistryResult.BluetoothOff -> {
                setConnectionState(ConnectionState.OFFLINE, "Bluetooth is turned off")
                return null
            }
        }
        if (selectedHash != null) {
            val selected = available.firstOrNull { it.identityHash == selectedHash }
            if (selected != null) return selected
            store.selectedDeviceHash = null
            setConnectionState(ConnectionState.NO_DEVICE, "Selected device is no longer paired")
            return null
        }
        val supported = available.filter { it.support == TargetSupport.SUPPORTED }
        val knownModel = supported.filter {
            it.model == DeviceModel.QC_ULTRA_EARBUDS_2
        }
        val chosen = when {
            knownModel.size == 1 -> knownModel.single()
            knownModel.isEmpty() && supported.size == 1 -> supported.single()
            else -> null
        }
        if (chosen != null) {
            store.selectedDeviceHash = chosen.identityHash
            _uiState.update { it.copy(deviceLabel = chosen.label, deviceCandidates = emptyList()) }
            return chosen
        }
        // More than one plausible device (or no unique match): offer the bonded
        // candidates for the conscious selection instead of picking silently.
        val candidates = if (knownModel.isNotEmpty()) knownModel else supported
        if (candidates.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    connection = ConnectionState.NO_DEVICE,
                    deviceCandidates = candidates.map { t ->
                        DeviceCandidate(
                            identityHash = t.identityHash,
                            // Both earbud pairs can share the same advertised name; the
                            // short address suffix makes the conscious choice unambiguous.
                            label = t.label + " \u00b7 \u2026" + t.address.takeLast(5),
                            matchesModel = t.model == DeviceModel.QC_ULTRA_EARBUDS_2,
                        )
                    },
                    errorCause = null,
                )
            }
            return null
        }
        setConnectionState(ConnectionState.NO_DEVICE, "No paired target device selected")
        return null
    }

    // ------------------------------------------------------------- diagnostics

    private fun writeFallbackDiagnostics(): String {
        // The collector is mutated on the device thread only; snapshot there.
        val snapshot = runBlocking(deviceDispatcher) { diagnosticsCollector.snapshot() }
        val content = diagnosticsFormatter.export(snapshot)
        // App-specific external storage needs no permission and stays reachable
        // via file manager/USB. If it is unavailable, fall back honestly.
        val externalRoot = appContext.getExternalFilesDir(null)
        val externalUsable: Boolean
        val baseDirectory: File
        if (externalRoot != null &&
            Environment.getExternalStorageState(externalRoot) == Environment.MEDIA_MOUNTED
        ) {
            externalUsable = true
            baseDirectory = externalRoot
        } else {
            externalUsable = false
            baseDirectory = appContext.filesDir
        }
        val directory = File(baseDirectory, "diagnostics").apply { mkdirs() }
        val file = File(directory, "klangraum-diag-${clock.millis()}.txt")
        file.writeText(content, Charsets.UTF_8)
        return if (externalUsable) {
            file.absolutePath
        } else {
            file.absolutePath + " (external storage unavailable; app-internal fallback)"
        }
    }

    private suspend fun <T> onDevice(block: () -> T): T =
        withContext(deviceDispatcher) { block() }

    companion object {
        private const val SIMULATOR_LABEL = "Simulation"
        private val INTENT_PATTERN = Regex("^(\\d{1,2})[A-Z]$")

        @Volatile
        private var instance: AppViewModel? = null

        @JvmStatic
        fun getInstance(context: Context): AppViewModel {
            val appContext = context.applicationContext
            val existing = instance
            if (existing != null) {
                installHost(existing)
                return existing
            }
            return synchronized(this) {
                instance ?: run {
                    val bus = SessionBus.getInstance(appContext)
                    AppViewModel(
                        context = appContext,
                        store = StateStore(appContext),
                        registry = BondedDeviceRegistry(appContext),
                        bus = bus,
                        io = Dispatchers.IO,
                        clock = Clock.systemUTC(),
                        debounceMs = 300L,
                        connectTimeoutMs = 12_000L,
                        requestTimeoutMs = 5_000L,
                    ).also { created ->
                        instance = created
                        installHost(created)
                    }
                }
            }
        }

        /** WS5a reads the host through UiHostRegistry; never clobber a test host. */
        private fun installHost(viewModel: AppViewModel) {
            if (UiHostRegistry.host == null) {
                UiHostRegistry.install(viewModel)
            }
        }

        internal fun createForTest(
            context: Context,
            store: StateStore,
            registry: BondedDeviceRegistry,
            bus: SessionBus,
            io: CoroutineDispatcher,
            clock: Clock,
            debounceMs: Long = 300L,
            connectTimeoutMs: Long = 2_000L,
            requestTimeoutMs: Long = 1_000L,
        ): AppViewModel = AppViewModel(
            context = context,
            store = store,
            registry = registry,
            bus = bus,
            io = io,
            clock = clock,
            debounceMs = debounceMs,
            connectTimeoutMs = connectTimeoutMs,
            requestTimeoutMs = requestTimeoutMs,
        ).also(::installHost)

        internal fun parseIntentLevel(label: String): Int {
            if (label == "0N!") return 0
            val match = INTENT_PATTERN.matchEntire(label) ?: return 0
            return match.groupValues[1].toInt().coerceIn(0, Levels.MAX_ACTIVE)
        }

        internal fun parseConfirmedLevel(label: String): Int? {
            val match = INTENT_PATTERN.matchEntire(label) ?: return null
            val level = match.groupValues[1].toInt()
            return level.takeIf { it in Levels.MIN_ACTIVE..Levels.MAX_ACTIVE }
        }
    }
}