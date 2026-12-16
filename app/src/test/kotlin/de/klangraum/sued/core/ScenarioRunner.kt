package de.klangraum.sued.core

import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope

/** The twelve acceptance scenarios K01-K12 (docs/SPEC-core.md). */
object ScenarioCatalog {
    val scenarios: List<Pair<String, List<String>>> = listOf(
        "K01" to listOf("PAIR", "OPEN", "PANEL", "OFF", "ZERO", "OFF"),
        "K02" to listOf("LINK", "SET6", "SPEECH", "PANEL", "OFF", "OFF"),
        "K03" to listOf("LINK", "SET4", "SPEECH", "ROTATE", "RESUME", "OPEN", "OPEN", "ZERO"),
        "K04" to listOf("LINK", "SET8", "DOWN", "LINK", "STALE", "PANEL"),
        "K05" to listOf("LINK", "SET8", "DOWN", "LINK_X", "OFF", "SET2", "ZERO"),
        "K06" to listOf("LINK", "SET6", "DRAG9", "OFF", "DRAIN", "STALE"),
        "K07" to listOf("LINK", "SET2", "SPEECH", "DRAG9", "DOWN", "DRAIN", "LINK", "STALE"),
        "K08" to listOf("LINK", "SET4", "SPEECH", "EXTERNAL", "STALE", "OFF", "OPEN"),
        "K09" to listOf("LINK", "SET6", "FAILOFF", "RETRY", "RETRY"),
        "K10" to listOf("LINK", "SET10", "COLD", "OPEN", "SET1", "ZERO"),
        "K11" to listOf("LINK", "SET2", "DUP", "OTHER", "SPEECH", "DUP", "ZERO"),
        "K12" to listOf("LINK", "DRAG9", "DOWN", "LINK", "DRAIN", "OFF"),
    )
}

/**
 * Scenario runner: dispatches the acceptance tokens against a fresh
 * [VirtualBoseDevice] + [Controller] per scenario and emits one trace line per
 * step:
 * `Fall|Schritt ab 1|Ereignis|Absicht|gelesenes Profil|Schreibziele dieses Schritts|Medienlautstärke`
 *
 * The debounce clock is virtual (TestScope); DRAIN advances it, so no test ever
 * sleeps in real time.
 */
class ScenarioRunner(private val caseId: String, private val tokens: List<String>) {

    fun run(): List<String> {
        val scheduler = TestCoroutineScheduler()
        val scope = TestScope(scheduler)
        val device = VirtualBoseDevice()
        val stepWrites = mutableListOf<String>()
        var controller = createController(device, scope, null, stepWrites)

        val lines = mutableListOf<String>()
        tokens.forEachIndexed { index, token ->
            stepWrites.clear()
            when (token) {
                "PAIR", "LINK" -> device.connect()
                "LINK_X" -> {
                    // Reconnect with an externally set X meanwhile.
                    device.injectForeignMusicState()
                    device.connect()
                }
                "DOWN" -> device.disconnect()
                "EXTERNAL" -> device.injectForeignMusicState(notify = true)
                "STALE" -> device.deliverStaleNotification()
                "DUP" -> device.deliverDuplicateNotification()
                "OTHER" -> device.deliverUnrelatedDeviceNotification()
                "DRAIN" -> scheduler.advanceUntilIdle()
                "OPEN" -> controller.onOpen()
                "PANEL" -> controller.onPanel()
                "ROTATE" -> controller.onRotate()
                "RESUME" -> controller.onResume()
                "SPEECH" -> controller.onSpeech()
                "DRAG9" -> controller.onDrag(9)
                "OFF" -> controller.onOff()
                "ZERO" -> controller.onSliderZero()
                "FAILOFF" -> {
                    device.armWriteFault(count = 1)
                    controller.onOff()
                }
                "RETRY" -> controller.onRetry()
                "COLD" -> {
                    // Process death: only the durable data survives; restart
                    // with the device already connected.
                    val durable = controller.exportDurable()
                    controller = createController(device, scope, durable, stepWrites)
                    device.connect()
                }
                else -> {
                    require(token.startsWith("SET") && token.drop(3).toInt() in Levels.MIN_ACTIVE..Levels.MAX_ACTIVE) {
                        "Unknown scenario token: $token"
                    }
                    controller.onSetLevel(token.drop(3).toInt())
                }
            }
            val writeLabel = if (stepWrites.isEmpty()) "-" else stepWrites.joinToString(",")
            lines += "$caseId|${index + 1}|$token|${controller.intentLabel}|" +
                "${controller.deviceProfileLabel}|$writeLabel|${device.mediaVolume}"
        }
        return lines
    }

    private fun createController(
        device: VirtualBoseDevice,
        scope: TestScope,
        durable: DurableState?,
        writes: MutableList<String>,
    ): Controller {
        val controller = Controller(device, scope, debounceMs = 300L, durable = durable)
        device.setCallback(controller)
        controller.writeObserver = { writes += it }
        return controller
    }
}
