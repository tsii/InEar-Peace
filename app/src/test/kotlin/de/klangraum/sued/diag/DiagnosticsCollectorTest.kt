package de.klangraum.sued.diag

import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind
import de.klangraum.sued.sim.SimErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsCollectorTest {

    private class FakeClock(var now: Long = 0) : DiagClock {
        override fun nowEpochMs(): Long = now
    }

    @Test
    fun `Soll and Ist stay separate until a read-back confirms`() {
        val clock = FakeClock(1_000)
        val collector = DiagnosticsCollector(clock)
        collector.beginSession(
            transport = TransportLabel.SIMULATION,
            firmware = "1.2.0-sim",
            capabilities = DiagCapabilities(
                awarenessControl = true,
                eqControl = true,
                eqAffectsAmbientKnown = false,
            ),
        )
        collector.recordTarget(
            ProfileChange(
                mode = Mode.AWARENESS,
                attenuation = 6,
                eq = EqProfile.NEUTRAL.bands,
            ),
        )

        val open = collector.snapshot().targetActual.single()
        assertEquals(1_000L, open.targetAtUtcMs)
        assertEquals(Mode.AWARENESS, open.target.mode)
        assertEquals(6, open.target.attenuation)
        assertNull(open.actual)
        assertNull(open.confirmedAtUtcMs)
        assertNull(open.confirmationLatencyMs)

        clock.now = 1_120
        collector.recordActual(
            DeviceReading(
                deviceId = "AA:BB:CC:DD:EE:FF",
                mode = Mode.AWARENESS,
                attenuation = 6,
                eq = EqProfile.NEUTRAL.bands,
                kind = ProfileKind.AWARENESS,
            ),
        )

        val confirmed = collector.snapshot().targetActual.single()
        assertEquals(1_120L, confirmed.confirmedAtUtcMs)
        assertEquals(120L, confirmed.confirmationLatencyMs)
        assertEquals(confirmed.target, confirmed.actual)
        assertEquals(listOf(1_120L), collector.snapshot().confirmationTimesUtcMs)
    }

    @Test
    fun `timeline uses UTC timestamps and categorizes errors`() {
        val clock = FakeClock(0)
        val collector = DiagnosticsCollector(clock)
        collector.beginSession(TransportLabel.SIMULATION)
        collector.recordWriteAcknowledged(success = false, errorCategory = ErrorCategory.WRITE_FAILED)

        val snapshot = collector.snapshot()
        assertEquals(0L, snapshot.timeline.first().utcEpochMs)
        assertEquals("1970-01-01T00:00:00Z", DiagnosticsExporter.utc(0))
        assertEquals(TimelineEventType.SESSION_STARTED, snapshot.timeline.first().type)
        assertEquals(ErrorCategory.WRITE_FAILED, snapshot.errors.single().category)
        assertTrue(snapshot.timeline.any { it.type == TimelineEventType.WRITE_FAILED })
        assertTrue(snapshot.timeline.any { it.type == TimelineEventType.ERROR })
    }

    @Test
    fun `sim error codes map to diagnostics categories`() {
        assertEquals(
            ErrorCategory.UNSUPPORTED_MODEL,
            DiagnosticsCollector.categoryFor(SimErrorCode.WRONG_MODEL),
        )
        assertEquals(
            ErrorCategory.EQ_UNSUPPORTED,
            DiagnosticsCollector.categoryFor(SimErrorCode.EQ_UNSUPPORTED),
        )
        assertEquals(
            ErrorCategory.NOT_CONNECTED,
            DiagnosticsCollector.categoryFor(SimErrorCode.NOT_CONNECTED),
        )
        assertEquals(
            ErrorCategory.WRITE_FAILED,
            DiagnosticsCollector.categoryFor(SimErrorCode.WRITE_REJECTED),
        )
    }
}