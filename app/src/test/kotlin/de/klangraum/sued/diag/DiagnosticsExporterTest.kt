package de.klangraum.sued.diag

import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsExporterTest {

    private class FakeClock(var now: Long = 0) : DiagClock {
        override fun nowEpochMs(): Long = now
    }

    @Test
    fun `synthetic MAC-like device labels never reach the export`() {
        val labels = listOf(
            "AA:BB:CC:DD:EE:FF",
            "Bose QC Ultra",
            "SN123456789",
            "00:11:22:33:44:55",
        )
        val collector = DiagnosticsCollector(FakeClock(0))
        collector.beginSession(TransportLabel.SIMULATION, firmware = "1.2.0-sim")
        labels.forEach { collector.recordDeviceLabel(it) }
        collector.recordTarget(
            ProfileChange(mode = Mode.AWARENESS, attenuation = 6, eq = EqProfile.NEUTRAL.bands),
        )
        collector.recordActual(
            DeviceReading(
                deviceId = "AA:BB:CC:DD:EE:FF",
                mode = Mode.AWARENESS,
                attenuation = 6,
                eq = EqProfile.NEUTRAL.bands,
                kind = ProfileKind.AWARENESS,
            ),
        )

        val text = DiagnosticsExporter().export(collector.snapshot())

        labels.forEach { label -> assertFalse("leaked: $label", text.contains(label)) }
        assertFalse(
            Regex("(?i)\\b([0-9a-f]{2}:){5}[0-9a-f]{2}\\b").containsMatchIn(text),
        )
        assertTrue(text.contains("deviceLabels=discarded"))
    }

    @Test
    fun `export has documented sections and keeps Soll and Ist separate`() {
        val clock = FakeClock(0)
        val collector = DiagnosticsCollector(clock)
        collector.beginSession(
            transport = TransportLabel.SIMULATION,
            firmware = "1.2.0-sim",
            capabilities = DiagCapabilities(
                awarenessControl = true,
                eqControl = false,
                eqAffectsAmbientKnown = false,
            ),
            appVersion = "1.0.0",
        )
        collector.recordTarget(
            ProfileChange(mode = Mode.AWARENESS, attenuation = 6, eq = EqProfile.NEUTRAL.bands),
        )

        val open = DiagnosticsExporter().export(collector.snapshot())
        assertTrue(open.contains("format=klangraum-diag-v1"))
        assertTrue(open.contains("formatVersion=1"))
        assertTrue(open.contains("appVersion=1.0.0"))
        assertTrue(open.contains("generatedUtc=1970-01-01T00:00:00Z"))
        assertTrue(open.contains("transport=SIMULATION"))
        assertTrue(open.contains("transportLabel=Simulation"))
        assertTrue(open.contains("firmware=1.2.0-sim"))
        assertTrue(
            open.contains(
                "capabilities=awarenessControl:true,eqControl:false," +
                    "eqAffectsAmbientKnown:false",
            ),
        )
        assertTrue(open.contains("[timeline]"))
        assertTrue(open.contains("[target-vs-actual]"))
        assertTrue(open.contains("[errors]"))
        assertTrue(open.contains("[confirmations]"))
        assertTrue(open.contains("[redaction]"))
        assertTrue(open.contains("end=klangraum-diag-v1"))
        assertTrue(open.contains("mode target=AWARENESS actual=?"))
        assertTrue(open.contains("attenuation target=6 actual=?"))
        assertTrue(open.contains("latencyMs=?"))

        clock.now = 120
        collector.recordActual(
            DeviceReading(
                deviceId = "sim-headphone",
                mode = Mode.AWARENESS,
                attenuation = 6,
                eq = EqProfile.NEUTRAL.bands,
                kind = ProfileKind.AWARENESS,
            ),
        )
        val confirmed = DiagnosticsExporter().export(collector.snapshot())
        assertTrue(confirmed.contains("latencyMs=120"))
        assertTrue(confirmed.contains("mode target=AWARENESS actual=AWARENESS"))
        assertTrue(confirmed.contains("attenuation target=6 actual=6"))
        assertTrue(confirmed.contains("eq.BASS target=0 actual=0"))
        assertTrue(confirmed.contains("eq.MID target=0 actual=0"))
        assertTrue(confirmed.contains("eq.TREBLE target=0 actual=0"))
    }

    @Test
    fun `no label supplied is reported as not collected`() {
        val collector = DiagnosticsCollector(FakeClock(0))
        collector.beginSession(TransportLabel.UNKNOWN)
        val text = DiagnosticsExporter().export(collector.snapshot())
        assertTrue(text.contains("deviceLabels=not-collected"))
        assertTrue(text.contains("appVersion=unknown"))
        assertTrue(text.contains("firmware=unknown"))
        assertTrue(text.contains("capabilities=unknown"))
    }
}