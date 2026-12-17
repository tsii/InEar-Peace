package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault
import de.klangraum.sued.core.Controller
import de.klangraum.sued.core.Mode
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * End-to-end JVM checks: the unmodified core controller drives the simulated
 * headphone through [SimPort]. These cover the fault behaviours that are only
 * meaningful in combination with the controller's generation/restore logic.
 */
class SimControllerIntegrationTest {

    private class Fixture {
        val h = SimHarness()
        val scheduler = TestCoroutineScheduler()
        val scope = TestScope(scheduler)
        val writes = mutableListOf<String>()
        val controller = Controller(h.port, scope, debounceMs = 300L).also {
            h.port.setCallback(it)
            it.writeObserver = { target -> writes += target }
        }

        fun connect() = h.port.connect()
    }

    @Test
    fun `FAILED_RESTORE opens the restore and a manual retry resolves it`() {
        val f = Fixture()
        f.connect()
        f.controller.onSetLevel(6)
        assertEquals("6N", f.controller.intentLabel)
        assertEquals("6N", f.controller.deviceProfileLabel)

        f.h.port.injectFault(SimFault.FAILED_RESTORE)
        f.controller.onOff()
        assertEquals("0N!", f.controller.intentLabel)
        assertEquals("6N", f.controller.deviceProfileLabel)

        f.controller.onRetry()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
        assertEquals(Mode.MUSIC, f.h.engine.queryState().mode.toCore())
    }

    @Test
    fun `EXTERNAL_CHANGE wins without any write`() {
        val f = Fixture()
        f.connect()
        f.controller.onSetLevel(5)
        assertEquals("5N", f.controller.intentLabel)
        assertEquals(1, f.writes.size)

        f.h.port.injectFault(SimFault.EXTERNAL_CHANGE)
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("X", f.controller.deviceProfileLabel)
        assertEquals(1, f.writes.size)
    }

    @Test
    fun `DELAYED_RESPONSE stale notification is filtered after reconnect`() {
        val f = Fixture()
        f.connect()
        f.controller.onSetLevel(3)
        assertEquals("3N", f.controller.deviceProfileLabel)

        // Delayed push from the current (soon stale) generation.
        f.h.port.requestNotification(responseDelayMs = 100)

        f.h.port.injectFault(SimFault.RECONNECT)
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)

        f.h.clock.advanceBy(100)

        // The port delivered the old-generation push, but the controller
        // filtered it: the confirmed profile stays M, not 3N.
        assertEquals(Mode.AWARENESS, f.h.port.lastReading?.mode)
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
    }

    @Test
    fun `duplicate notifications do not disturb an active session`() {
        val f = Fixture()
        f.connect()
        f.controller.onSetLevel(4)
        f.h.port.requestNotification()
        f.h.port.requestNotification()

        assertEquals("4N", f.controller.intentLabel)
        assertEquals("4N", f.controller.deviceProfileLabel)
        assertEquals(Mode.AWARENESS, f.h.port.lastReading?.mode)
    }

    private fun SimMode.toCore(): Mode = when (this) {
        SimMode.MUSIC -> Mode.MUSIC
        SimMode.AWARENESS -> Mode.AWARENESS
    }
}