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
    fun `external return to the snapshot while active drops the intent to off`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        assertEquals("6N", f.controller.intentLabel)

        // Foreign change back to the personal state M while active: foreign
        // values win (P0): intent off, no write, restore discarded.
        f.device.injectPersonalMusicState()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)

        // OFF afterwards: nothing left to undo, no write.
        f.controller.onOff()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
        assertEquals(listOf("6N"), f.writes) // only the initial SET ever wrote
    }

    @Test
    fun `foreign attenuation change while active stops the session without fighting back`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        assertEquals("6N", f.controller.intentLabel)

        // Foreign change of the attenuation while active: no fighting back.
        f.device.injectForeignAttenuation(attenuation = 9)
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("9N", f.controller.deviceProfileLabel)

        // The app's own mode change is still undoable: OFF restores to M.
        f.controller.onOff()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
    }

    @Test
    fun `speech while off is a preselection only`() {
        val f = Fixture().also(::connect)
        f.controller.onSpeech()
        assertEquals("0N", f.controller.intentLabel) // well-defined label, no write
        assertEquals(EqProfile.SPRACHE, f.controller.preselectedProfile)
        assertTrue(f.writes.isEmpty())

        // The preselection becomes the profile of the next activation.
        f.controller.onSetLevel(5)
        assertEquals("5S", f.controller.intentLabel)
    }

    @Test
    fun `eq-only foreign race during apply still confirms mode and attenuation`() {
        val f = Fixture().also(::connect)
        f.device.deferWriteResults = true
        f.controller.onSetLevel(6) // applied + notified, result held
        f.device.injectEqOnlyExternal(mapOf(EqBand.BASS to 3, EqBand.MID to 0, EqBand.TREBLE to 0))
        f.device.deliverPendingResults() // confirm-read sees the foreign EQ

        // Mode+attenuation landed: the activation is confirmed (P2-2),
        // lastAppWrite is set, the EQ is marked foreign.
        assertEquals("6N", f.controller.intentLabel)
        assertEquals("6?", f.controller.deviceProfileLabel)

        // OFF restores mode/attenuation only — the foreign EQ stays untouched.
        f.controller.onOff()
        val restore = f.device.appliedChanges.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertTrue(restore.eq.isEmpty())
    }

    @Test
    fun `set during an open restore keeps the original snapshot as baseline`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        f.device.armWriteFault(count = 1)
        f.controller.onOff() // FAILOFF
        assertEquals("0N!", f.controller.intentLabel)

        // Conscious SET during the open restore: the baseline must stay M,
        // never the failed-restore device state (P2-3).
        f.controller.onSetLevel(4)
        assertEquals("4N", f.controller.intentLabel)

        f.controller.onOff()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
        val restore = f.device.appliedChanges.last()
        assertEquals(Mode.MUSIC, restore.mode) // restored to M, not 4N/6N
    }

    @Test
    fun `eqForeign survives a cold restart`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        f.device.injectEqOnlyExternal(mapOf(EqBand.BASS to 3, EqBand.MID to 0, EqBand.TREBLE to 0))

        val restarted = Controller(
            f.device,
            f.scope,
            debounceMs = 300L,
            durable = f.controller.exportDurable(),
        )
        f.device.setCallback(restarted)
        f.device.connect() // recovery restore must exclude the foreign EQ (P2-4)

        val restore = f.device.appliedChanges.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertTrue(restore.eq.isEmpty())
    }

    @Test
    fun `duplicate echo in the foreign-off state changes nothing and never writes`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        f.device.injectForeignAttenuation(attenuation = 9) // foreign values win: 0N
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("9N", f.controller.deviceProfileLabel)
        assertEquals(listOf("6N"), f.writes)

        // DUP of the foreign awareness state: zero writes, no state change
        // (P1-A: no unsolicited restore without a user action).
        f.device.deliverDuplicateNotification()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("9N", f.controller.deviceProfileLabel)
        assertEquals(listOf("6N"), f.writes)

        // OFF (user action) still restores to M — the DUP did not discard it.
        f.controller.onOff()
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
    }

    @Test
    fun `app re-asserting its own EQ clears eqForeign and the restore is complete again`() {
        val f = Fixture().also(::connect)
        f.controller.onSetLevel(6)
        f.device.injectEqOnlyExternal(mapOf(EqBand.BASS to 3, EqBand.MID to 0, EqBand.TREBLE to 0))
        // eqForeign is set; the app then consciously re-asserts its own EQ.
        f.controller.onSetLevel(8)
        assertEquals("8N", f.controller.intentLabel)

        f.controller.onOff()
        // P1-B: the restore includes the FULL snapshot M (mode + EQ), not an
        // EQ-excluding partial restore that would strand the device in X.
        assertEquals("0N", f.controller.intentLabel)
        assertEquals("M", f.controller.deviceProfileLabel)
        assertEquals(ProfileKind.PERSONAL_MUSIC, f.device.currentReading().kind)
        val restore = f.device.appliedChanges.last()
        assertEquals(Mode.MUSIC, restore.mode)
        assertEquals(mapOf(EqBand.BASS to 1, EqBand.MID to 0, EqBand.TREBLE to -1), restore.eq)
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
