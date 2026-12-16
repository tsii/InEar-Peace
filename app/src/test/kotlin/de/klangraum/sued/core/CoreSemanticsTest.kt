package de.klangraum.sued.core

import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Focused unit tests for binding core semantics that the 12 acceptance
 * scenarios do not exercise directly: debounce application, OFF against a
 * write already in flight incl. post-landing correction, the separable
 * mode/attenuation vs EQ restore (SPEC rule 10), the COLD device-identity
 * check (rule 5) and failing manual retries (rule 9).
 */
class CoreSemanticsTest {

    private class Fixture {
        val scheduler = TestCoroutineScheduler()
        val scope = TestScope(scheduler)
        val device = VirtualBoseDevice()
        val writes = mutableListOf<String>()
        val controller = Controller(device, scope, debounceMs = 300L).also {
            device.setCallback(it)
            it.writeObserver = { target -> writes += target }
        }
    }

    private fun connect(f: Fixture) = f.device.connect()

    @Test
    fun `debounce draft applies only after drain`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(2)
        f.controller.onDrag(9)
        // Draft buffered: intent, device state and snapshot stay untouched.
        assertEquals("2N", f.controller.intentLabel)
        assertEquals("2N", f.controller.deviceProfileLabel)

        f.scheduler.advanceUntilIdle() // DRAIN
        assertEquals("9N", f.controller.intentLabel)
        assertEquals("9N", f.controller.deviceProfileLabel)
        assertTrue(f.writes.contains("9N"))
    }

    @Test
    fun `off cancels in-flight write and corrects a late landing`() {
        val f = Fixture().also(::connect)
        f.device.deferWrites = true
        f.controller.onSetLevel(6) // write in flight, not landed
        assertEquals("0N", f.controller.intentLabel) // not confirmed yet
        assertEquals("M", f.controller.deviceProfileLabel)

        f.controller.onOff() // OFF must win against the write in flight
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
        assertTrue(f.writes.none { it == "M" }) // device already at M: no restore write yet

        f.device.deferWrites = false
        f.device.landPendingWrite() // the cancelled write lands after OFF
        assertEquals("0N", f.controller.intentLabel) // OFF still wins
        // Post-landing correction: the app undoes its own change again.
        assertEquals("M", f.controller.deviceProfileLabel)
        assertEquals(Mode.MUSIC, f.device.currentReading().mode)
        assertTrue(f.writes.contains("M"))
    }

    @Test
    fun `eq-only external change does not block the attenuation restore`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        assertEquals("6N", f.controller.intentLabel)

        f.device.injectEqOnlyExternal(mapOf(EqBand.BASS to 3, EqBand.MID to 0, EqBand.TREBLE to 0))
        assertEquals("6N", f.controller.intentLabel) // still active: only the EQ is foreign

        f.controller.onOff()
        assertEquals("0N", f.controller.intentLabel)
        // Restore reverted mode (and with it the attenuation) but left the
        // foreign EQ untouched: per-field separable restore.
        val restore = f.device.appliedChanges.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertEquals(null, restore.attenuation)
        assertTrue(restore.eq.isEmpty())
        // Music mode with a foreign EQ: a foreign music state.
        assertEquals("X", f.controller.deviceProfileLabel)
    }

    @Test
    fun `cold restart never applies an old snapshot to a newly identified device`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(4)
        val durable = f.controller.exportDurable()

        val restarted = Controller(f.device, f.scope, debounceMs = 300L, durable = durable)
        f.device.setCallback(restarted)
        f.device.connectAs("fremd-geraet") // same port, different identity

        assertEquals("0N", restarted.intentLabel)
        // No restore write: the device still holds 4N, the snapshot was dropped.
        assertEquals("4N", restarted.deviceProfileLabel)
        assertEquals(4, f.device.currentReading().attenuation)
        assertTrue(f.writes.none { it == "M" })
    }

    @Test
    fun `failed retry keeps the open restore until a retry succeeds`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)

        f.device.armWriteFault(count = 1)
        f.controller.onOff() // FAILOFF
        assertEquals("0N!", f.controller.intentLabel)
        assertEquals("6N", f.controller.deviceProfileLabel)

        f.device.armWriteFault(count = 1)
        f.controller.onRetry() // retry fails once more
        assertEquals("0N!", f.controller.intentLabel)
        assertEquals("6N", f.controller.deviceProfileLabel)

        f.controller.onRetry() // succeeds
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)

        f.controller.onRetry() // further retry in confirmed state: no write
        assertEquals(listOf("6N", "M", "M", "M"), f.writes)
    }
}
