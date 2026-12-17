package de.klangraum.sued

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import de.klangraum.sued.app.AppUiState
import de.klangraum.sued.app.AppViewModel
import de.klangraum.sued.app.ConnectionState
import de.klangraum.sued.app.DeviceCapabilities
import de.klangraum.sued.app.SimFault
import de.klangraum.sued.app.SimPortHandle
import de.klangraum.sued.app.SimPortProvider
import de.klangraum.sued.app.SessionBus
import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.data.StateStore
import de.klangraum.sued.sim.SimClock
import de.klangraum.sued.sim.SimCommand
import de.klangraum.sued.sim.SimDeviceState
import de.klangraum.sued.sim.SimEngine
import de.klangraum.sued.sim.SimEvent
import de.klangraum.sued.sim.SimPort
import de.klangraum.sued.sim.SimScheduled
import de.klangraum.sued.sim.SimSettingsStore
import de.klangraum.sued.sim.InMemorySimSettingsStore
import de.klangraum.sued.ui.dialog.AmbientDialogContent
import de.klangraum.sued.ui.theme.KlangraumTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Real-time simulator clock used to exercise delayed responses. */
class RealSimClock : SimClock {
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "test-sim-clock").apply { isDaemon = true }
    }

    override val nowMs: Long
        get() = System.currentTimeMillis()

    override fun schedule(delayMs: Long, task: () -> Unit): SimScheduled {
        val future = executor.schedule({ task() }, delayMs, TimeUnit.MILLISECONDS)
        return SimScheduled { future.cancel(false) }
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}

/** One command as it reached the virtual device. */
sealed interface SimLogEntry {
    data object Connect : SimLogEntry
    data object Disconnect : SimLogEntry
    data class SetGeneration(val generation: Int) : SimLogEntry
    data class Read(val requestId: Long, val generation: Int) : SimLogEntry
    data class Write(val change: ProfileChange) : SimLogEntry
    data class Fault(val fault: SimFault) : SimLogEntry
    data class ClearFault(val fault: SimFault?) : SimLogEntry
}

/**
 * DevicePort wrapper that records the commands sent to the real [SimPort].
 *
 * The wrapped [SimEngine] is the unmodified production simulator. Reads of
 * the engine profile are synchronized on the engine so the test sees the
 * same state the simulator itself holds (independent of the UI display).
 */
class RecordingDevicePort(
    private val delegate: SimPort,
    private val engine: SimEngine,
) : DevicePort {

    val log = CopyOnWriteArrayList<SimLogEntry>()

    @Volatile
    var generation: Int = 0
        private set

    private inline fun <T> onEngine(block: () -> T): T = synchronized(engine) { block() }

    override fun setCallback(callback: DevicePort.Callback) {
        onEngine { delegate.setCallback(callback) }
    }

    override fun connect() {
        log += SimLogEntry.Connect
        onEngine { delegate.connect() }
    }

    override fun disconnect() {
        log += SimLogEntry.Disconnect
        onEngine { delegate.disconnect() }
    }

    override fun createGeneration(): Int = onEngine {
        val created = delegate.createGeneration()
        generation = created
        log += SimLogEntry.SetGeneration(created)
        created
    }

    override fun requestRead(requestId: Long, generation: Int) {
        log += SimLogEntry.Read(requestId, generation)
        onEngine { delegate.requestRead(requestId, generation) }
    }

    override fun requestWrite(requestId: Long, generation: Int, change: ProfileChange) {
        log += SimLogEntry.Write(change)
        onEngine { delegate.requestWrite(requestId, generation, change) }
    }

    fun injectFault(fault: SimFault, parameter: Long = 0) {
        log += SimLogEntry.Fault(fault)
        onEngine { delegate.injectFault(fault, parameter) }
    }

    fun clearFault(fault: SimFault? = null) {
        log += SimLogEntry.ClearFault(fault)
        onEngine { delegate.clearFault(fault) }
    }

    fun requestNotification(responseDelayMs: Long = 0) {
        onEngine { delegate.requestNotification(responseDelayMs) }
    }

    /** Emits a state push for a different device id at the real engine input. */
    fun emitOtherDevice(deviceId: String = "other-device") {
        val state = snapshot()
        val foreign = state.copy(identity = state.identity.copy(deviceId = deviceId))
        onEngine {
            engine.eventSink?.invoke(
                SimEvent.StateChanged(
                    requestId = 0,
                    generation = generation,
                    state = foreign,
                ),
            )
        }
    }

    /** Full simulator profile straight from the engine, not from the UI. */
    fun snapshot(): SimDeviceState = onEngine { engine.queryState() }

    /** Last protocol reading observed by the port (volatile). */
    val lastReading: DeviceReading?
        get() = delegate.lastReading

    val identity get() = delegate.identity

    val writes: List<ProfileChange>
        get() = log.filterIsInstance<SimLogEntry.Write>().map { it.change }

    fun clearLog() {
        log.clear()
    }
}

/** Test provider: keeps one sim settings store across sessions (device persistence). */
class RecordingSimProvider(
    private val clock: SimClock = SimClock.immediate(),
) : SimPortProvider {

    val store: SimSettingsStore = InMemorySimSettingsStore()
    val ports = CopyOnWriteArrayList<RecordingDevicePort>()
    val createCount = AtomicInteger(0)

    @Volatile
    var lastPort: RecordingDevicePort? = null
        private set

    override fun createSimPort(faultConfig: Set<SimFault>): SimPortHandle {
        createCount.incrementAndGet()
        val engine = SimEngine(settingsStore = store, clock = clock)
        val simPort = SimPort(engine)
        val recordingPort = RecordingDevicePort(simPort, engine)
        ports += recordingPort
        lastPort = recordingPort
        // Production parity: the factory applies the persisted fault selection
        // before the app session starts.
        faultConfig.forEach { recordingPort.injectFault(it) }
        return object : SimPortHandle {
            override val port: DevicePort = recordingPort

            override val capabilities: DeviceCapabilities
                get() = recordingPort.identity?.capabilities?.let {
                    DeviceCapabilities(
                        awarenessControl = it.awarenessControl,
                        eqControl = it.eqControl,
                        eqAffectsAmbientKnown = false,
                    )
                } ?: DeviceCapabilities(
                    awarenessControl = true,
                    eqControl = true,
                    eqAffectsAmbientKnown = false,
                )

            override val isSupported: Boolean
                get() = recordingPort.identity?.supported != false

            override fun injectFault(fault: SimFault) {
                recordingPort.injectFault(fault)
            }

            override fun clearFault(fault: SimFault?) {
                recordingPort.clearFault(fault)
            }

            override fun close() {
                // Production parity: DefaultSimPortProvider.close() disconnects.
                recordingPort.disconnect()
            }
        }
    }
}

/** Access to the real AppViewModel plus deterministic test setup/teardown. */
class Harness(
    private val composeRule: AndroidComposeTestRule<*, MainActivity>,
) {
    private val appContext: Context = ApplicationProvider.getApplicationContext()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val viewModel: AppViewModel = AppViewModel.getInstance(appContext)
    val bus: SessionBus = SessionBus.getInstance(appContext)
    val realClock = RealSimClock()

    @Volatile
    var simProvider: RecordingSimProvider = RecordingSimProvider(realClock)
        private set

    init {
        reset()
    }

    fun reset() {
        // Clear system prompts left by a previous case/run.
        UiAuto().dismissSystemPrompts()
        // Stop any simulator session from the previous case first.
        runCatching { viewModel.selectSimulator(false) }
        runCatching { viewModel.switchOff() }
        awaitBusIdle()
        val statePrefs = appContext.getSharedPreferences(StateStore.PREFS_STATE, Context.MODE_PRIVATE)
        val simPrefs = appContext.getSharedPreferences(StateStore.PREFS_SIM, Context.MODE_PRIVATE)
        statePrefs.edit().clear().commit()
        simPrefs.edit().clear().commit()
        runCatching { viewModel.resetCustomEq() }
        runCatching { viewModel.dismissMessage() }

        // Reset the process-wide view model state that has no public reset.
        setPrivate(viewModel, "preselectedProfile", de.klangraum.sued.core.EqProfile.NEUTRAL)
        setPrivate(viewModel, "coreProfile", de.klangraum.sued.core.EqProfile.NEUTRAL)
        setPrivate(viewModel, "lastPhysicalEq", null)
        setPrivate(viewModel, "activeCustomEq", null)
        setPrivate(viewModel, "tileAddDeclined", false)
        (privateField(viewModel, "confirmationJob") as? kotlinx.coroutines.Job)?.cancel()
        @Suppress("UNCHECKED_CAST")
        val flow = privateField(viewModel, "_uiState")
            as kotlinx.coroutines.flow.MutableStateFlow<AppUiState>
        flow.value = AppUiState()

        simProvider = RecordingSimProvider(realClock)
        bus.simPortProvider = simProvider
        awaitBusIdle()
        Thread.sleep(50)
    }

    fun shutdown() {
        runCatching { viewModel.selectSimulator(false) }
        runCatching { viewModel.switchOff() }
        awaitBusIdle()
        UiAuto().dismissSystemPrompts()
        realClock.shutdown()
    }

    // ------------------------------------------------------------- UI helpers

    fun node(tag: String): SemanticsNodeInteraction =
        composeRule.onNodeWithTag(tag, useUnmergedTree = false)

    fun click(tag: String) {
        composeRule.waitForIdle()
        dismissSnackbar()
        runCatching { node(tag).performScrollTo() }
        node(tag).performClick()
        composeRule.waitForIdle()
    }

    /** Dismisses the transient app snackbar so it cannot cover touch targets. */
    fun dismissSnackbar() {
        if (viewModel.uiState.value.message == null) return
        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            val clicked = runCatching {
                composeRule.onNodeWithText("OK").performSemanticsAction(
                    androidx.compose.ui.semantics.SemanticsActions.OnClick,
                )
                true
            }.getOrDefault(false)
            if (clicked) {
                composeRule.waitForIdle()
                Thread.sleep(150)
                return
            }
            Thread.sleep(50)
        }
    }

    /** Waits for a freshly triggered snackbar and dismisses it. */
    fun waitForSnackbarAndDismiss() {
        val deadline = System.currentTimeMillis() + 4_000
        while (System.currentTimeMillis() < deadline) {
            if (viewModel.uiState.value.message != null) {
                dismissSnackbar()
                return
            }
            Thread.sleep(50)
        }
    }

    fun waitUntil(timeoutMs: Long = 8_000, predicate: () -> Boolean) {
        composeRule.waitUntil(timeoutMs) { predicate() }
        composeRule.waitForIdle()
    }

    fun awaitBusIdle(timeoutMs: Long = 8_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var quietChecks = 0
        while (System.currentTimeMillis() < deadline) {
            val queue = privateField(bus, "queue") as Collection<*>
            val current = privateField(bus, "current")
            if (queue.isEmpty() && current == null) {
                quietChecks++
                if (quietChecks >= 3) return
            } else {
                quietChecks = 0
            }
            Thread.sleep(20)
        }
    }

    fun openDiagnostics() {
        click("btnDiagnostics")
        waitUntil { nodeExists("simToggle") }
    }

    fun backFromDiagnostics() {
        click("btnBack")
        waitUntil { nodeExists("txtLevel") || nodeExists("btnConnect") }
    }

    fun nodeExists(tag: String): Boolean = runCatching {
        node(tag).fetchSemanticsNode()
        true
    }.getOrDefault(false)

    fun startSimulatorViaUi() {
        openDiagnostics()
        click("simToggle")
        waitUntil(15_000) {
            viewModel.uiState.value.isSimulator &&
                viewModel.uiState.value.connection == ConnectionState.CONNECTED
        }
        backFromDiagnostics()
        waitUntil { nodeExists("txtLevel") }
    }

    fun grantConsentProgrammatically() {
        viewModel.grantEqConsent()
        waitUntil { viewModel.uiState.value.eqConsentGranted }
        waitForSnackbarAndDismiss()
    }

    fun startSimulatorWithConsent() {
        startSimulatorViaUi()
        waitForSnackbarAndDismiss()
        grantConsentProgrammatically()
    }

    fun activateLevel(level: Int) {
        setSlider(level)
        waitUntil { viewModel.uiState.value.intentLevel == level }
    }

    fun setSlider(level: Int) {
        setProgress(level)
        // The app commits the drag draft in onValueChangeFinished. A single
        // accessibility SetProgress updates the draft and finishes in the same
        // frame, before the composition observes the new draft, so issue a
        // second (different) accessibility value: the finish callback now
        // carries the previously observed draft and commits [level].
        val other = if (level < 10) level + 1 else 9
        setProgress(other)
        composeRule.waitForIdle()
    }

    private fun setProgress(level: Int) {
        node("sliderLevel").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(level.toFloat()) }
        composeRule.waitForIdle()
    }

    /** Sets only the local slider draft (no commit); used by U15. */
    fun setProgressForTest(level: Int) {
        setProgress(level)
    }

    fun setEqSlider(band: EqBand, value: Int) {
        node("sliderEq_${band.name}").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(value.toFloat()) }
        waitUntil { viewModel.uiState.value.customEq[band] == value }
    }

    /** Handle of the test-hosted tile dialog (same content as the tile service). */
    inner class DialogHandle {
        lateinit var view: ComposeView
        var dismissed: Boolean = false
            private set

        fun dismiss() {
            if (dismissed) return
            dismissed = true
            val current = view
            composeRule.runOnUiThread {
                (current.parent as? ViewGroup)?.removeView(current)
            }
            composeRule.waitForIdle()
        }
    }

    /**
     * Shows [AmbientDialogContent] in a real Dialog window hosted by the
     * running MainActivity. The dialog root is marked isDialog so test
     * queries can distinguish it from the main composition.
     */
    fun showDialog(): DialogHandle {
        val handle = DialogHandle()
        val activity = composeRule.activity
        composeRule.runOnUiThread {
            val view = ComposeView(activity)
            view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            view.setContent {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                KlangraumTheme {
                    Dialog(onDismissRequest = { handle.dismiss() }) {
                        AmbientDialogContent(
                            state = state,
                            actions = viewModel,
                            onDismiss = { handle.dismiss() },
                        )
                    }
                }
            }
            activity.addContentView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            handle.view = view
        }
        composeRule.waitForIdle()
        return handle
    }

    fun dialogNode(tag: String): SemanticsNodeInteraction =
        composeRule.onNode(hasTestTag(tag) and hasAnyAncestor(isDialog()))

    fun clickDialog(tag: String) {
        dialogNode(tag).performClick()
        composeRule.waitForIdle()
    }

    fun setDialogSlider(level: Int) {
        setDialogProgress(level)
        val other = if (level < 10) level + 1 else 9
        setDialogProgress(other)
        composeRule.waitForIdle()
    }

    private fun setDialogProgress(level: Int) {
        dialogNode("sliderLevel").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress,
        ) { it(level.toFloat()) }
        composeRule.waitForIdle()
    }

    /** Reads the export path from the snackbar shown after btnExportDiag. */
    fun awaitExportPath(timeoutMs: Long = 8_000): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val uiAuto = UiAuto()
        while (System.currentTimeMillis() < deadline) {
            val text = uiAuto.findTextContaining("Diagnose exportiert:").orEmpty()
            val match = Regex("/[^\\s]+\\.txt").find(text)
            if (match != null) return match.value
            Thread.sleep(100)
        }
        return null
    }

    fun relaunchViaLauncher() {
        val activity = composeRule.activity
        val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)!!
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Real launcher intent through ActivityScenario; the manifest's
        // singleTop launch mode delivers onNewIntent to the living instance.
        ActivityScenario.launch<MainActivity>(intent)
        composeRule.waitForIdle()
    }

    fun injectFault(fault: SimFault) {
        viewModel.injectSimFault(fault)
        awaitBusIdle()
        composeRule.waitForIdle()
    }

    fun waitForSim(timeoutMs: Long = 8_000, predicate: (SimDeviceState) -> Boolean) {
        waitUntil(timeoutMs) {
            val port = simProvider.lastPort ?: return@waitUntil false
            predicate(port.snapshot())
        }
    }

    fun writeCount(): Int = simProvider.lastPort?.writes?.size ?: 0

    fun allWrites(): List<ProfileChange> = simProvider.ports.flatMap { it.writes }

    fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    fun revokeBluetoothConnect() {
        shell("pm revoke ${appContext.packageName} ${Manifest.permission.BLUETOOTH_CONNECT}")
        shell(
            "pm clear-permission-flags ${appContext.packageName} " +
                "${Manifest.permission.BLUETOOTH_CONNECT} user-set user-fixed",
        )
    }

    companion object {
        fun privateField(instance: Any, name: String): Any? {
            val field = instance.javaClass.getDeclaredField(name)
            field.isAccessible = true
            return field.get(instance)
        }

        fun setPrivate(instance: Any, name: String, value: Any?) {
            val field = instance.javaClass.getDeclaredField(name)
            field.isAccessible = true
            field.set(instance, value)
        }
    }
}