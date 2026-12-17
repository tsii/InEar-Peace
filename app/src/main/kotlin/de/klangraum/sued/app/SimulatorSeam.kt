package de.klangraum.sued.app

import android.content.Context
import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.data.SharedPreferencesSimSettingsStore
import de.klangraum.sued.sim.SimClock
import de.klangraum.sued.sim.SimPort
import de.klangraum.sued.sim.SimPortFactory
import de.klangraum.sued.sim.SimScheduled
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * WS5c integration seam. WS5c supplies the simulated device as an injectable
 * [DevicePort]; the app shell never references `sim/` types directly outside
 * this adapter.
 */
interface SimPortHandle {
    val port: DevicePort
    val capabilities: DeviceCapabilities

    /** False when the simulated identity reports a wrong/unsupported model. */
    val isSupported: Boolean

    /** Inject one reproducible fault into the running simulation. */
    fun injectFault(fault: SimFault)

    /** Clear a previously injected fault (null = all clearable faults). */
    fun clearFault(fault: SimFault? = null)

    /** Release simulated resources. */
    fun close()
}

fun interface SimPortProvider {
    /**
     * Create a fresh simulated port for one simulator session, or null if the
     * simulator is unavailable. [faultConfig] is the persisted diagnostics
     * selection from the separate simulator namespace.
     */
    fun createSimPort(faultConfig: Set<SimFault>): SimPortHandle?
}

/**
 * Production simulator wiring: WS5c [SimPortFactory] with the app's separate
 * `klangraum_sim` settings store and a clock that runs scheduled simulator
 * work on the same single device thread as port calls.
 */
class DefaultSimPortProvider(
    context: Context,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : SimPortProvider {

    private val factory = SimPortFactory(
        settingsStore = SharedPreferencesSimSettingsStore(context),
        clock = CoroutineSimClock(scope, dispatcher),
    )

    override fun createSimPort(faultConfig: Set<SimFault>): SimPortHandle {
        val simPort = factory.create()
        return object : SimPortHandle {
            override val port: DevicePort = simPort

            override val capabilities: DeviceCapabilities
                get() {
                    val simCaps = simPort.identity?.capabilities
                    return if (simCaps != null) {
                        DeviceCapabilities(
                            awarenessControl = simCaps.awarenessControl,
                            eqControl = simCaps.eqControl,
                            eqAffectsAmbientKnown = false,
                        )
                    } else {
                        DeviceCapabilities(
                            awarenessControl = true,
                            eqControl = true,
                            eqAffectsAmbientKnown = false,
                        )
                    }
                }

            override val isSupported: Boolean
                get() = simPort.identity?.supported != false

            override fun injectFault(fault: SimFault) {
                simPort.injectFault(fault)
            }

            override fun clearFault(fault: SimFault?) {
                simPort.clearFault(fault)
            }

            override fun close() {
                simPort.disconnect()
            }
        }
    }
}

/** Runs delayed simulator work on the serialized device dispatcher. */
private class CoroutineSimClock(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : SimClock {
    override val nowMs: Long
        get() = System.currentTimeMillis()

    override fun schedule(delayMs: Long, task: () -> Unit): SimScheduled {
        val job = scope.launch(dispatcher) {
            delay(delayMs)
            task()
        }
        return SimScheduled { job.cancel() }
    }
}