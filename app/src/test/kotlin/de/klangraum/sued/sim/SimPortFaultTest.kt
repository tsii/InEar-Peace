package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind
import de.klangraum.sued.diag.DiagnosticsCollector
import de.klangraum.sued.diag.ErrorCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every SimFault must be reproducible and observable at the DevicePort. */
class SimPortFaultTest {

    private val personalEq = mapOf(EqBand.BASS to 1, EqBand.MID to 0, EqBand.TREBLE to -1)

    @Test
    fun `WRONG_MODEL fails identity, rejects writes and changes nothing`() {
        val h = SimHarness()
        h.port.injectFault(SimFault.WRONG_MODEL)
        h.port.connect()
        val generation = h.port.createGeneration()

        assertEquals(false, h.port.identity?.supported)
        assertEquals(SimEngine.WRONG_MODEL_NAME, h.port.identity?.model)

        h.port.requestWrite(
            100,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 5, eq = EqProfile.NEUTRAL.bands),
        )
        val rejected = h.callback.writes.single()
        assertFalse(rejected.success)
        assertEquals(SimErrorCode.WRONG_MODEL, h.port.lastError?.code)
        assertEquals(
            ErrorCategory.UNSUPPORTED_MODEL,
            DiagnosticsCollector.categoryFor(h.port.lastError!!.code),
        )

        h.port.requestRead(101, generation)
        assertNull(h.callback.reads.single().reading)

        // Clearing the fault exposes the untouched hardware state.
        h.port.clearFault(SimFault.WRONG_MODEL)
        h.port.requestRead(102, generation)
        val reading = h.callback.reads.last().reading!!
        assertEquals(Mode.MUSIC, reading.mode)
        assertEquals(personalEq, reading.eq)
    }

    @Test
    fun `NO_EQ reports eqControl false and rejects every EQ write`() {
        val h = SimHarness()
        h.port.injectFault(SimFault.NO_EQ)
        val generation = h.connect()

        assertEquals(false, h.port.identity?.capabilities?.eqControl)

        h.port.requestWrite(
            1,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 5),
        )
        assertTrue(h.callback.writes.last().success)

        h.port.requestWrite(
            2,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 5, eq = EqProfile.NEUTRAL.bands),
        )
        val rejected = h.callback.writes.last()
        assertFalse(rejected.success)
        assertEquals(SimErrorCode.EQ_UNSUPPORTED, h.port.lastError?.code)

        h.port.requestRead(3, generation)
        val reading = h.callback.reads.last().reading!!
        assertEquals(Mode.AWARENESS, reading.mode)
        assertEquals(5, reading.attenuation)
        assertEquals(personalEq, reading.eq)
    }

    @Test
    fun `DISCONNECT and RECONNECT keep persistent settings`() {
        val h = SimHarness()
        val generation = h.connect()
        h.port.injectFault(SimFault.PERSISTENT_SETTINGS)
        h.port.requestWrite(
            1,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 6, eq = EqProfile.SPRACHE.bands),
        )
        assertTrue(h.callback.writes.last().success)
        h.callback.notifications.clear()

        h.port.injectFault(SimFault.DISCONNECT)
        assertEquals(1, h.callback.disconnectedCount)

        h.port.injectFault(SimFault.RECONNECT)
        assertEquals(2, h.callback.connected.size)
        // The armed persistent-settings fault recalls the stored state as a
        // state push on the new session.
        val recall = h.callback.notifications.single()
        assertEquals(Mode.AWARENESS, recall.reading.mode)
        assertEquals(6, recall.reading.attenuation)
        assertEquals(EqProfile.SPRACHE.bands, recall.reading.eq)

        val newGeneration = h.port.createGeneration()
        h.port.requestRead(2, newGeneration)
        val afterReconnect = h.callback.reads.last().reading!!
        assertEquals(Mode.AWARENESS, afterReconnect.mode)
        assertEquals(6, afterReconnect.attenuation)
        assertEquals(EqProfile.SPRACHE.bands, afterReconnect.eq)

        // A fresh engine on the same store sees the same persistent settings.
        val engine2 = SimEngine(h.store, ManualSimClock())
        val port2 = SimPort(engine2)
        val callback2 = RecordingCallback()
        port2.setCallback(callback2)
        port2.connect()
        val generation2 = port2.createGeneration()
        port2.requestRead(1, generation2)
        val afterRecreate = callback2.reads.last().reading!!
        assertEquals(Mode.AWARENESS, afterRecreate.mode)
        assertEquals(6, afterRecreate.attenuation)
        assertEquals(EqProfile.SPRACHE.bands, afterRecreate.eq)
    }

    @Test
    fun `DELAYED_RESPONSE arrives late with the old generation`() {
        val h = SimHarness()
        val oldGeneration = h.connect()
        h.port.injectFault(SimFault.DELAYED_RESPONSE, parameter = 100)

        h.port.requestRead(42, oldGeneration)
        assertTrue(h.callback.reads.isEmpty())

        h.port.injectFault(SimFault.RECONNECT)
        val newGeneration = h.port.createGeneration()
        assertNotEquals(oldGeneration, newGeneration)

        h.clock.advanceBy(99)
        assertTrue(h.callback.reads.isEmpty())
        h.clock.advanceBy(1)

        val stale = h.callback.reads.single()
        assertEquals(42L, stale.requestId)
        assertEquals(oldGeneration, stale.generation)
        assertNotNull(stale.reading)
    }

    @Test
    fun `EXTERNAL_CHANGE switches to foreign music state and notifies`() {
        val h = SimHarness()
        val generation = h.connect()
        h.port.requestWrite(
            1,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 5, eq = EqProfile.NEUTRAL.bands),
        )
        h.callback.notifications.clear()

        h.port.injectFault(SimFault.EXTERNAL_CHANGE)

        val push = h.callback.notifications.single()
        assertEquals(Mode.MUSIC, push.reading.mode)
        assertEquals(ProfileKind.FOREIGN_MUSIC, push.reading.kind)
        assertEquals(mapOf(EqBand.BASS to 0, EqBand.MID to 1, EqBand.TREBLE to 0), push.reading.eq)

        h.port.requestRead(2, generation)
        val reading = h.callback.reads.last().reading!!
        assertEquals(ProfileKind.FOREIGN_MUSIC, reading.kind)
        assertEquals(push.reading, reading)
    }

    @Test
    fun `FAILED_RESTORE fails exactly one restore write then succeeds`() {
        val h = SimHarness()
        val generation = h.connect()
        h.port.requestWrite(
            1,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 6, eq = EqProfile.NEUTRAL.bands),
        )
        h.port.injectFault(SimFault.FAILED_RESTORE)
        val restore = ProfileChange(mode = Mode.MUSIC, eq = EqProfile.NEUTRAL.bands)

        h.port.requestWrite(2, generation, restore)
        assertFalse(h.callback.writes.last().success)
        assertEquals(SimErrorCode.WRITE_REJECTED, h.port.lastError?.code)

        h.port.requestRead(3, generation)
        assertEquals(Mode.AWARENESS, h.callback.reads.last().reading!!.mode)

        h.port.requestWrite(4, generation, restore)
        assertTrue(h.callback.writes.last().success)
        h.port.requestRead(5, generation)
        assertEquals(Mode.MUSIC, h.callback.reads.last().reading!!.mode)
    }

    @Test
    fun `factory applies the persisted fault config and exposes capabilities`() {
        val factory = SimPortFactory(clock = ManualSimClock())
        val port = factory.create(setOf(SimFault.NO_EQ, SimFault.WRONG_MODEL))

        assertEquals(false, port.capabilities.eqControl)
        assertEquals(false, port.identitySupported)

        val callback = RecordingCallback()
        port.setCallback(callback)
        port.connect()
        assertEquals(1, callback.connected.size)
        assertEquals(false, port.identity?.supported)

        port.close()
        port.connect()
        assertEquals(1, callback.connected.size)
    }

    @Test
    fun `media volume is fixed at 7 and never changes`() {
        val h = SimHarness()
        val generation = h.connect()
        assertEquals(7, h.port.mediaVolume)
        h.port.requestWrite(
            1,
            generation,
            ProfileChange(mode = Mode.AWARENESS, attenuation = 10, eq = EqProfile.SPRACHE.bands),
        )
        assertEquals(7, h.port.mediaVolume)
        assertEquals(7, h.engine.queryState().mediaVolume)
    }
}