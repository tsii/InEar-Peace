package de.klangraum.sued.transport

import de.klangraum.sued.core.Controller
import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.EqBand
import de.klangraum.sued.core.EqProfile
import de.klangraum.sued.core.Mode
import de.klangraum.sued.core.ProfileChange
import de.klangraum.sued.core.ProfileKind
import de.klangraum.sued.device.adapter.BoseAdapter
import de.klangraum.sued.device.adapter.IdentityPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * L01–L12 live-path JVM tests (client brief §5b).
 *
 * Published evidence: `bmap.txt` vectors B01–B05 and the edith facts from
 * r01/r02 (product id 0x4062, [31.10] [E] push `0a01000001`, [1.7] B04 sample).
 * Synthetic cases are marked. Expected wire bytes are hard-coded from the
 * research documents, never produced by the encoder under test.
 */
class BmapLivePathTest {

    private class Recorder : DevicePort.Callback {
        data class ReadResult(val requestId: Long, val generation: Int, val reading: DeviceReading?)
        data class WriteResult(
            val requestId: Long,
            val generation: Int,
            val change: ProfileChange,
            val success: Boolean,
        )

        val connected = CopyOnWriteArrayList<String>()
        var disconnectedCount = 0
        val reads = CopyOnWriteArrayList<ReadResult>()
        val writes = CopyOnWriteArrayList<WriteResult>()
        val notifications = CopyOnWriteArrayList<DeviceReading>()

        override fun onConnected(deviceId: String) {
            connected.add(deviceId)
        }

        override fun onDisconnected() {
            disconnectedCount++
        }

        override fun onReadResult(requestId: Long, generation: Int, reading: DeviceReading?) {
            reads.add(ReadResult(requestId, generation, reading))
        }

        override fun onWriteResult(
            requestId: Long,
            generation: Int,
            change: ProfileChange,
            success: Boolean,
        ) {
            writes.add(WriteResult(requestId, generation, change, success))
        }

        override fun onNotification(generation: Int, deviceId: String, reading: DeviceReading) {
            notifications.add(reading)
        }
    }

    private class Fixture(
        configure: TestBosePeer.() -> Unit = {},
    ) {
        val channel = TestByteChannel()
        val peer = TestBosePeer(channel)
        val adapter = BoseAdapter(
            deviceId = "test-device",
            channel = channel,
            timing = BmapTiming(
                connectTimeoutMs = 500,
                setupTimeoutMs = 500,
                firstResponseTimeoutMs = 250,
                writeTimeoutMs = 250,
                keepaliveIntervalMs = 60_000,
                connectRounds = 1,
            ),
            identityPolicy = IdentityPolicy(),
        )
        val callback = Recorder()

        init {
            channel.peer = peer
            peer.configure()
            adapter.setCallback(callback)
        }

        fun connect() {
            adapter.connect()
        }

        fun generation(): Int = adapter.createGeneration()

        fun sentFrames(): List<TestFrame> = channel.sent.flatMap { TestFrame.parseAll(it) }

        fun nonReadFrames(): List<TestFrame> = sentFrames().filter { it.op != 1 }

        fun clearSent() = channel.clearSent()
    }

    private fun loadVectors(): Map<String, List<String>> {
        val stream = javaClass.getResourceAsStream("/bmap.txt")
            ?: error("bmap.txt missing from test resources")
        return stream.bufferedReader().readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val parts = line.split("|")
                parts[0] to parts
            }
    }

    private fun vector(id: String): List<String> = loadVectors().getValue(id)

    private fun writeEvidence(name: String, transcript: List<String>) {
        val dir = File(System.getProperty("user.dir") ?: ".", "build/live-evidence")
        dir.mkdirs()
        File(dir, "$name.txt").writeText(
            transcript.joinToString(separator = "\n", postfix = "\n"),
            Charsets.UTF_8,
        )
    }

    private fun readBaseline(f: Fixture): DeviceReading {
        val generation = f.generation()
        f.adapter.requestRead(100, generation)
        return f.callback.reads.last().reading ?: error("baseline read failed")
    }

    private fun write(
        f: Fixture,
        requestId: Long,
        generation: Int,
        change: ProfileChange,
    ): Boolean {
        f.adapter.requestWrite(requestId, generation, change)
        return f.callback.writes.last { it.requestId == requestId }.success
    }

    private fun settingsFrames(frames: List<TestFrame>): List<TestFrame> =
        frames.filter { it.fblock == 31 && it.function == 10 && it.op == 2 }

    private fun eqFrames(frames: List<TestFrame>): List<TestFrame> =
        frames.filter { it.fblock == 1 && it.function == 7 && it.op == 2 }

    private fun startFrames(frames: List<TestFrame>): List<TestFrame> =
        frames.filter { it.fblock == 31 && it.function == 3 && it.op == 5 }

    // ------------------------------------------------------------------ L01

    @Test
    fun l01_b01VectorIndependentReadRequestAndCorrelation() {
        // Source: bmap.txt B01 (real QC Ultra Earbuds 2nd gen capture, r01 §2.4).
        val b01 = vector("B01")
        assertEquals("BLE", b01[1])
        val message = BleReassembler().accept(unhex(b01[2]))
        assertNotNull("B01 must reassemble", message)
        val frames = BmapFrame.parseAll(message!!)
        assertEquals(1, frames.size)
        val frame = frames.single()
        assertEquals(0, frame.fblock)
        assertEquals(1, frame.function)
        assertEquals(BmapOperator.STATUS, frame.operator)
        assertEquals(0, frame.deviceId)
        assertEquals(0, frame.port)
        assertEquals("1.2.0", BmapParsers.version(frame.payload))

        // Independently derived GET [0.1] request bytes (r01 §2.5):
        // BMAP 00 01 01 00, BLE segment 0x00 -> 00 00 01 01 00.
        val getVersion = BmapRequests.get(BmapAddresses.VERSION)
        assertEquals("00010100", hex(getVersion.encode()))
        assertEquals(
            "0000010100",
            hex(BleSegmentation.segment(getVersion.encode(), mtu = 23).single()),
        )

        // Address-based correlation (r02 §1.2).
        val status = BmapFrame.parse(message)!!
        assertTrue(BmapFrame.answersRequest(getVersion, status))
        val wrongAddress = BmapFrame(1, 2, BmapOperator.STATUS, ascii("1.2.0"))
        assertFalse(BmapFrame.answersRequest(getVersion, wrongAddress))

        val start = BmapRequests.start(
            BmapAddresses.CURRENT_MODE,
            BmapModeBuilder.buildStartPayload(1),
        )
        val result = BmapFrame(31, 3, BmapOperator.RESULT, byteArrayOf(1))
        val push = BmapFrame(31, 3, BmapOperator.STATUS, byteArrayOf(1))
        val error = BmapFrame(31, 3, BmapOperator.ERROR, byteArrayOf(8))
        assertTrue("START is answered by RESULT", BmapFrame.answersRequest(start, result))
        assertTrue("START is answered by ERROR", BmapFrame.answersRequest(start, error))
        assertFalse("STATUS after START is the push, not the ack", BmapFrame.answersRequest(start, push))
    }

    // ------------------------------------------------------------------ L02

    @Test
    fun l02_b02B03B05NoPartialAnswersAndCleanResync() {
        // B02: two-segment version (bmap.txt; r01 §2.4).
        val b02 = vector("B02")[2].split("+")
        val reassembler = BleReassembler()
        assertNull(reassembler.accept(unhex(b02[0])))
        val message = reassembler.accept(unhex(b02[1]))
        assertNotNull(message)
        assertEquals("1.2.0", BmapParsers.version(BmapFrame.parseAll(message!!).single().payload))

        // B03: stray tail segment is dropped immediately, then a clean start
        // resynchronises (r01 §2.2 rule 2).
        val b03 = vector("B03")[2]
        val afterStray = BleReassembler()
        assertNull(afterStray.accept(unhex(b03)))
        val b01Message = afterStray.accept(unhex(vector("B01")[2]))
        assertNotNull("clean restart after stray tail", b01Message)
        assertEquals(1, BmapFrame.parseAll(b01Message!!).size)

        // B05: payload_length says 49 but only 2 payload bytes exist.
        // Strict data[3]+4 validation yields NO_COMPLETE_FRAME (r01 §2.4).
        val b05 = vector("B05")
        assertEquals("BMAP", b05[1])
        assertTrue(BmapFrame.parseAll(unhex(b05[2])).isEmpty())
        val b05OverBle = BleReassembler().accept(unhex("00" + b05[2]))
        assertNotNull(b05OverBle)
        assertTrue(BmapFrame.parseAll(b05OverBle!!).isEmpty())

        // Multi-frame buffer: one complete frame plus a truncated tail must
        // not yield a partial answer.
        val valid = BmapFrame.parse(unhex(vector("B01")[2]), offset = 1)!!
        val combined = valid.encode() + unhex(b05[2])
        val parsed = BmapFrame.parseAll(combined)
        assertEquals("only the complete frame is reported", 1, parsed.size)
        assertEquals("1.2.0", BmapParsers.version(parsed.single().payload))

        // Reassembler restarts cleanly after an incomplete/truncated message.
        val restart = BleReassembler()
        assertNull(restart.accept(unhex("100001030531"))) // first half only
        val fresh = restart.accept(unhex(vector("B01")[2]))
        assertNotNull(fresh)
        assertEquals("1.2.0", BmapParsers.version(BmapFrame.parseAll(fresh!!).single().payload))

        // Segmentation geometry (r01 §2.1; BleFraming.kt:L14-35):
        // chunk = MTU-4, 19 at MTU 23 and 243 at MTU 247.
        assertEquals(19, bleChunkSize(23))
        assertEquals(243, bleChunkSize(247))
        val two = BleSegmentation.segment(ByteArray(20) { it.toByte() }, mtu = 23)
        assertEquals(listOf(0x10, 0x11), two.map { it[0].toInt() and 0xFF })
        val three = BleSegmentation.segment(ByteArray(40) { it.toByte() }, mtu = 23)
        assertEquals(listOf(0x20, 0x21, 0x22), three.map { it[0].toInt() and 0xFF })
        assertEquals(16, BleSegmentation.segment(ByteArray(19 * 16), mtu = 23).size)
        try {
            BleSegmentation.segment(ByteArray(19 * 16 + 1), mtu = 23)
            org.junit.Assert.fail("more than 16 segments must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("segments"))
        }
    }

    // ------------------------------------------------------------------ L03

    @Test
    fun l03_b04SignedBandsBandOrderAndInvalidRanges() {
        // B04: published sample from NOTES.md:L283 / ParsersTest.kt:L181-192.
        val b04 = vector("B04")
        assertEquals("BMAP", b04[1])
        val frame = BmapFrame.parseAll(unhex(b04[2])).single()
        val bands = BmapParsers.eqBands(frame.payload)!!
        val byId = bands.associateBy { it.bandId }
        assertEquals(5, byId.getValue(0).current) // bass
        assertEquals(0, byId.getValue(1).current) // mid
        assertEquals(-9, byId.getValue(2).current) // treble (0xf7)
        assertTrue(bands.all { it.min == -10 && it.max == 10 })

        // Synthetic: same groups in a different order must be keyed by bandId,
        // not by group position (r02 §2 rule 2).
        val reordered = byteArrayOf(
            0xF6.toByte(), 0x0A, 0xF7.toByte(), 0x02, // treble -9 first
            0xF6.toByte(), 0x0A, 0x05, 0x00, // bass +5
            0xF6.toByte(), 0x0A, 0x00, 0x01, // mid 0
        )
        val reorderedBands = BmapParsers.eqBands(reordered)!!.associateBy { it.bandId }
        assertEquals(5, reorderedBands.getValue(0).current)
        assertEquals(0, reorderedBands.getValue(1).current)
        assertEquals(-9, reorderedBands.getValue(2).current)

        // Synthetic: per-group min/max validation (r02 §2 rule 8).
        assertNull(
            BmapParsers.eqBands(
                byteArrayOf(0xF6.toByte(), 0x0A, 0x0B, 0x00), // current 11 > max 10
            ),
        )
        assertNull(
            BmapParsers.eqBands(
                byteArrayOf(0xF6.toByte(), 0x0A, 0xF5.toByte(), 0x00), // current -11 < min -10
            ),
        )
        assertNull(
            BmapParsers.eqBands(
                byteArrayOf(0x0A, 0xF6.toByte(), 0x00, 0x00), // min > max
            ),
        )

        // Independently derived per-band write payloads (r02 §4.3):
        // -2 = 0xFE, +2 = 0x02, +1 = 0x01; band ids 0/1/2.
        assertEquals("fe00", hex(BmapEqBuilder.build(-2, BmapEqBuilder.BAND_BASS)))
        assertEquals("0201", hex(BmapEqBuilder.build(2, BmapEqBuilder.BAND_MID)))
        assertEquals("0102", hex(BmapEqBuilder.build(1, BmapEqBuilder.BAND_TREBLE)))
        assertEquals("f702", hex(BmapEqBuilder.build(-9, BmapEqBuilder.BAND_TREBLE)))
    }

    // ------------------------------------------------------------------ L04

    @Test
    fun l04_identityGateAcceptsEdithAndRejectsWrongModelChannelAndInsufficientIdentity() {
        // Synthetic peer identity built from the published edith facts
        // (r01 §5; r02 §5.1); the wrong-model/wrong-channel cases are
        // synthetic negative cases.
        // Correct identity: edith 0x4062, name, version.
        Fixture().let { f ->
            f.connect()
            assertEquals(listOf("test-device"), f.callback.connected)
            assertEquals(0, f.callback.disconnectedCount)
            val identity = f.adapterIdentity()
            assertEquals(0x4062, identity.first)
            assertEquals("Bose QuietComfort Ultra Earbuds (2nd Gen)", identity.second)
            assertEquals("1.2.0", identity.third)
            assertTrue(f.adapter.currentCapabilities.awarenessControl)
            assertTrue(f.adapter.currentCapabilities.eqControl)
            assertFalse(f.adapter.currentCapabilities.eqAffectsAmbientKnown)
            // Capability query is harmless and read-only except the [9.2]
            // subscription, which is the first and only write after the gate.
            val writes = f.nonReadFrames()
            assertTrue(writes.isNotEmpty())
            assertTrue(writes.all { it.fblock == 9 && it.function == 2 })
        }

        // Wrong model: wolverine 0x4082. No setting change may be issued.
        Fixture(configure = {
            productId = 0x4082
            productName = "Bose QuietComfort Ultra Headphones (2nd Gen)"
        }).let { f ->
            f.connect()
            assertTrue(f.callback.connected.isEmpty())
            assertEquals(1, f.callback.disconnectedCount)
            assertTrue(f.adapter.unsupported)
            assertTrue("no writes before identity", f.nonReadFrames().isEmpty())
            f.adapter.requestWrite(1, 1, ProfileChange(mode = Mode.AWARENESS, attenuation = 5))
            assertFalse(f.callback.writes.single().success)
            assertTrue("no writes after rejected identity", f.nonReadFrames().isEmpty())
        }

        // Wrong channel: unbonded/unsecure answers error 20 InsecureTransport
        // for [1.2] (r01 §3). No write, unsupported-equivalent cause.
        Fixture(configure = { errorOnName = BmapErrorCode.INSECURE_TRANSPORT }).let { f ->
            f.connect()
            assertTrue(f.callback.connected.isEmpty())
            assertTrue(f.adapter.unsupported)
            assertTrue(f.nonReadFrames().isEmpty())
            assertTrue(f.adapter.lastFailure!!.contains("InsecureTransport"))
        }

        // Insufficient identity: empty product name / malformed product id.
        Fixture(configure = { productName = null }).let { f ->
            f.connect()
            assertTrue(f.callback.connected.isEmpty())
            assertTrue(f.nonReadFrames().isEmpty())
        }
        Fixture(configure = { productId = null }).let { f ->
            f.connect()
            assertTrue(f.callback.connected.isEmpty())
            assertTrue(f.nonReadFrames().isEmpty())
        }
    }

    private fun Fixture.adapterIdentity(): Triple<Int, String, String> {
        val identity = adapter.currentIdentity ?: error("identity gate did not run")
        return Triple(identity.productId, identity.productName, identity.version)
    }

    // ------------------------------------------------------------------ L05

    @Test
    fun l05_realReadPathModeAttenuationEqAndCompleteBaseline() {
        // Synthetic state, published formats: [31.3] mode 1 = Aware (r02 §3.2),
        // [31.10] 5-byte register, [1.7] B04 groups (NOTES.md:L283).
        val f = Fixture(configure = {
            mode = 1
            cnc = 6
            autoCnc = 1
            spatial = 2
            wind = 1
            anc = 1
            eq[0] = 5
            eq[1] = 0
            eq[2] = -9
        })
        f.connect()
        val baseline = readBaseline(f)
        assertEquals(Mode.AWARENESS, baseline.mode)
        assertEquals(6, baseline.attenuation)
        assertEquals(
            mapOf(EqBand.BASS to 5, EqBand.MID to 0, EqBand.TREBLE to -9),
            baseline.eq,
        )
        assertEquals(ProfileKind.PERSONAL_MUSIC, baseline.kind)
        assertEquals("test-device", baseline.deviceId)

        // The baseline is complete and saved before any change.
        val saved = f.adapter.baselineSnapshot
        assertNotNull(saved)
        assertEquals(baseline, saved)
        assertTrue(f.adapter.lastAppliedChange == null)

        // Read path issued exactly the three evidenced GETs and no writes.
        val readFrames = f.sentFrames().takeLast(3)
        assertEquals(listOf(31 to 3, 31 to 10, 1 to 7), readFrames.map { it.fblock to it.function })
        assertTrue(readFrames.all { it.op == 1 })
        writeEvidence("l05", f.peer.transcript)
    }

    // ------------------------------------------------------------------ L06

    @Test
    fun l06_evidencedMidLevelChangeBytesAndReadBackConfirmation() {
        // [31.10] read state mirrors the edith push shape (r02 §3.4 [E]
        // `0a01000001`) plus synthetic spatial/wind values to prove RMW.
        val f = Fixture(configure = {
            mode = 0
            cnc = 10
            autoCnc = 1
            spatial = 2
            wind = 1
            anc = 1
            eq[0] = 0
            eq[1] = 0
            eq[2] = 0
        })
        f.connect()
        val generation = f.generation()
        f.adapter.requestRead(1, generation)
        assertNotNull(f.callback.reads.last().reading)
        f.clearSent()

        val change = ProfileChange(mode = Mode.AWARENESS, attenuation = 6)
        assertTrue(write(f, 2, generation, change))
        assertTrue(f.callback.writes.single().success)

        // START [31.3] [1,0] (r02 §3.2) then RMW [31.10]:
        // cnc 6, autoCNC 0 ALWAYS, spatial/wind/anc exactly as read.
        val starts = startFrames(f.sentFrames())
        assertEquals(listOf("1f0305020100"), starts.map { it.hex() })
        val settings = settingsFrames(f.sentFrames())
        assertEquals(listOf("1f0a02050600020101"), settings.map { it.hex() })
        assertTrue("no EQ write for an empty eq change", eqFrames(f.sentFrames()).isEmpty())

        // Read-back confirmation is what makes the write confirmed.
        f.adapter.requestRead(3, generation)
        val reading = f.callback.reads.last().reading!!
        assertEquals(Mode.AWARENESS, reading.mode)
        assertEquals(6, reading.attenuation)
        assertEquals(ProfileKind.AWARENESS, reading.kind)
        assertEquals(Mode.AWARENESS, f.adapter.lastAppliedChange?.mode)
        assertEquals(6, f.adapter.lastAppliedChange?.attenuation)
        writeEvidence("l06", f.peer.transcript)
    }

    // ------------------------------------------------------------------ L07

    @Test
    fun l07_physicalEndpointsMonotonicDirectionAndMidScaleRestore() {
        // Synthetic state: personal baseline is mid-scale aware (cnc 5),
        // not music; endpoint values use the r02 §3.3 identity mapping.
        val f = Fixture(configure = {
            mode = 1
            cnc = 5
            autoCnc = 1
            spatial = 0
            wind = 0
            anc = 1
        })
        f.connect()
        val generation = f.generation()
        f.adapter.requestRead(1, generation)
        val baseline = f.callback.reads.last().reading!!
        assertEquals(5, baseline.attenuation)
        assertEquals(ProfileKind.PERSONAL_MUSIC, baseline.kind)
        f.clearSent()

        assertTrue(write(f, 2, generation, ProfileChange(mode = Mode.AWARENESS, attenuation = 1)))
        assertTrue(write(f, 3, generation, ProfileChange(mode = Mode.AWARENESS, attenuation = 10)))
        // Logical zero: restore the personal mid-scale state (r02 §3.3 identity map).
        assertTrue(
            write(
                f,
                4,
                generation,
                ProfileChange(mode = Mode.AWARENESS, attenuation = 5, eq = baseline.eq),
            ),
        )

        val cncValues = settingsFrames(f.sentFrames()).map { it.payload[0].toInt() and 0xFF }
        assertEquals(listOf(1, 10, 5), cncValues)
        assertTrue(cncValues[0] < cncValues[1]) // monotone direction
        assertTrue("already aware: no mode START needed", startFrames(f.sentFrames()).isEmpty())

        f.adapter.requestRead(5, generation)
        val restored = f.callback.reads.last().reading!!
        assertEquals(5, restored.attenuation)
        assertEquals(ProfileKind.PERSONAL_MUSIC, restored.kind)
        assertNull(f.adapter.lastAppliedChange)
    }

    // ------------------------------------------------------------------ L08

    @Test
    fun l08_spracheEqPerBandReadBackRestoreAndRuntimeError() {
        // Synthetic state; [1.7] per-band SETGET and Runtime error 8 are
        // the evidenced formats/codes (r02 §4.3, §1.1).
        val f = Fixture(configure = {
            mode = 1
            cnc = 5
            autoCnc = 1
            eq[0] = 0
            eq[1] = 0
            eq[2] = 0
        })
        f.connect()
        val generation = f.generation()
        f.adapter.requestRead(1, generation)
        val baseline = f.callback.reads.last().reading!!
        f.clearSent()

        val sprache = ProfileChange(eq = EqProfile.SPRACHE.bands)
        assertTrue(write(f, 2, generation, sprache))
        assertEquals(
            listOf("fe00", "0201", "0102"),
            eqFrames(f.sentFrames()).map { hex(it.payload) },
        )
        f.adapter.requestRead(3, generation)
        assertEquals(EqProfile.SPRACHE.bands, f.callback.reads.last().reading!!.eq)

        // Restore the personal EQ per band.
        f.clearSent()
        assertTrue(write(f, 4, generation, ProfileChange(eq = baseline.eq)))
        assertEquals(
            listOf("0000", "0001", "0002"),
            eqFrames(f.sentFrames()).map { hex(it.payload) },
        )
        f.adapter.requestRead(5, generation)
        assertEquals(baseline.eq, f.callback.reads.last().reading!!.eq)

        // Negative device answer: Runtime error 8 on the mid band. The write
        // must NOT be confirmed (no invented success), even though the other
        // bands were accepted.
        f.peer.errorOnEqBand[1] = BmapErrorCode.RUNTIME
        f.clearSent()
        assertFalse(write(f, 6, generation, sprache))
        assertFalse(f.callback.writes.last { it.requestId == 6L }.success)
        assertTrue(f.adapter.lastFailure!!.contains("Runtime"))
        assertEquals(
            "mid band was not written",
            0,
            f.peer.eq[1],
        )
        assertNull("failed write is not the app's last-applied state", f.adapter.lastAppliedChange)
    }

    // ------------------------------------------------------------------ L09

    @Test
    fun l09_tileStatePathToCodedChangeAndOffTileCodedRevert() {
        // Synthetic personal state: music mode 0, cnc 10, B04 EQ.
        val f = Fixture(configure = {
            mode = 0
            cnc = 10
            autoCnc = 1
            spatial = 0
            wind = 0
            anc = 1
            eq[0] = 5
            eq[1] = 0
            eq[2] = -9
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = Controller(f.adapter, scope, debounceMs = 300)
        val writeTargets = CopyOnWriteArrayList<String>()
        controller.writeObserver = { writeTargets.add(it) }
        f.adapter.setCallback(controller)
        f.adapter.connect()

        // This is the exact entry point used by the level slider / ambient tile.
        f.clearSent()
        controller.onSetLevel(7)
        assertEquals("7N", controller.intentLabel)
        assertEquals("7N", controller.deviceProfileLabel)
        assertTrue(writeTargets.contains("7N"))
        assertEquals(listOf("1f0305020100"), startFrames(f.sentFrames()).map { it.hex() })
        assertEquals(
            listOf("1f0a02050700000001"),
            settingsFrames(f.sentFrames()).map { it.hex() },
        )
        assertEquals(
            listOf("0000", "0001", "0002"),
            eqFrames(f.sentFrames()).map { hex(it.payload) },
        )

        // Off-tile / slider-zero path: OFF_CHECK read, restore mode, [31.10]
        // back to the baseline cnc and per-band EQ back to the personal state.
        f.clearSent()
        controller.onOff()
        assertEquals("0N", controller.intentLabel)
        assertEquals("M", controller.deviceProfileLabel)
        assertTrue(writeTargets.contains("M"))
        assertEquals(listOf("1f0305020000"), startFrames(f.sentFrames()).map { it.hex() })
        assertEquals(
            listOf("1f0a02050a00000001"),
            settingsFrames(f.sentFrames()).map { it.hex() },
        )
        assertEquals(
            listOf("0500", "0001", "f702"),
            eqFrames(f.sentFrames()).map { hex(it.payload) },
        )
        assertNull(f.adapter.lastAppliedChange)
    }

    // ------------------------------------------------------------------ L10

    @Test
    fun l10_missingPrematureDelayedResponsesAndWrongReadBack() {
        // Synthetic transport faults; BMAP addresses/operators are the
        // published ones. (a) Missing ack + an unrelated [2.2] battery frame:
        // the read-back decides that the write landed (client timeout rule).
        val f = Fixture(configure = { mode = 1; cnc = 5 })
        f.connect()
        val generation = f.generation()
        f.adapter.requestRead(1, generation)
        f.clearSent()
        f.peer.extraBeforeNextResponse = testFrame(
            2, 2, 3,
            byteArrayOf(0x64, 0xFF.toByte(), 0xFF.toByte(), 0x04),
        ).encode()
        f.peer.dropAudioAckOnce = true
        assertTrue(write(f, 2, generation, ProfileChange(mode = Mode.AWARENESS, attenuation = 6)))
        assertTrue(f.callback.writes.single().success)
        f.adapter.requestRead(3, generation)
        assertEquals(6, f.callback.reads.last().reading!!.attenuation)

        // (b) Delayed ack: the ack arrives after the write timeout, but the
        // read-back is authoritative and the delayed frame must not corrupt
        // the following read.
        val delayed = Fixture(configure = { mode = 1; cnc = 5 })
        delayed.connect()
        val delayedGen = delayed.generation()
        delayed.adapter.requestRead(1, delayedGen)
        delayed.peer.delayAudioAckOnceMs = 500
        assertTrue(
            write(
                delayed,
                2,
                delayedGen,
                ProfileChange(mode = Mode.AWARENESS, attenuation = 6),
            ),
        )
        Thread.sleep(650)
        delayed.adapter.requestRead(3, delayedGen)
        assertEquals(6, delayed.callback.reads.last().reading!!.attenuation)

        // (c) A premature/stale STATUS delivered while no request is in flight
        // is a push, not a reply to the next request.
        val premature = Fixture(configure = { mode = 1; cnc = 5 })
        premature.connect()
        val prematureGen = premature.generation()
        premature.adapter.requestRead(1, prematureGen)
        premature.channel.deliver(
            testFrame(31, 10, 3, byteArrayOf(5, 1, 0, 0, 1)).encode(),
        )
        assertTrue(
            write(
                premature,
                2,
                prematureGen,
                ProfileChange(mode = Mode.AWARENESS, attenuation = 6),
            ),
        )

        // (d) GATT/link success with a WRONG read-back is not confirmed.
        val wrong = Fixture(configure = { mode = 1; cnc = 5; applyWrites = false })
        wrong.connect()
        val wrongGen = wrong.generation()
        wrong.adapter.requestRead(1, wrongGen)
        assertFalse(
            write(
                wrong,
                2,
                wrongGen,
                ProfileChange(mode = Mode.AWARENESS, attenuation = 6),
            ),
        )
        assertFalse(wrong.callback.writes.single().success)
        assertEquals(5, wrong.peer.cnc)
    }

    // ------------------------------------------------------------------ L11

    @Test
    fun l11_controlChannelRebuildOnlyAndAudioReconnectWithoutReactivation() {
        // Synthetic control-channel rebuild and audio-route pushes; [5.1]
        // and [4.4] are the published AudioManagement/DeviceManagement
        // addresses (r02 §9 / BmapConnection.kt).
        val f = Fixture(configure = { mode = 0; cnc = 10 })
        f.connect()
        val generation = f.generation()
        f.adapter.requestRead(1, generation)
        assertTrue(write(f, 2, generation, ProfileChange(mode = Mode.AWARENESS, attenuation = 6)))
        assertEquals(1, f.peer.mode)

        // Control-channel rebuild: disconnect/reconnect performs identity and
        // subscription only. It must not re-apply the activation write.
        f.adapter.disconnect()
        assertEquals(1, f.callback.disconnectedCount)
        f.clearSent()
        f.connect()
        assertEquals(2, f.callback.connected.size)
        val afterReconnect = f.sentFrames()
        assertTrue(afterReconnect.any { it.fblock == 9 && it.function == 2 && it.op == 2 })
        assertTrue(
            "no mode/audio/EQ write during rebuild",
            afterReconnect.none { frame ->
                (frame.op == 2 || frame.op == 5 || frame.op == 0) &&
                    !(frame.fblock == 9 && frame.function == 2)
            },
        )

        // Real audio disconnect/reconnect while the control channel persists:
        // [5.1] active-source and [4.4] device-list pushes are ignored for
        // control; a [31.3] mode push is forwarded, never answered by a write.
        f.clearSent()
        val notificationsBefore = f.callback.notifications.size
        f.channel.deliver(
            testFrame(
                5, 1, 3,
                byteArrayOf(0, 1, 1, 0, 0, 0, 0, 0, 0),
            ).encode(),
        )
        f.channel.deliver(
            testFrame(
                4, 4, 3,
                byteArrayOf(1, 0, 0, 0, 0, 0, 0),
            ).encode(),
        )
        f.channel.deliver(testFrame(31, 3, 3, byteArrayOf(0)).encode())
        assertTrue("no reactivation write", f.sentFrames().isEmpty())
        assertEquals("control channel stays up", 1, f.callback.disconnectedCount)
        assertTrue(f.callback.notifications.size > notificationsBefore)
        assertEquals(Mode.MUSIC, f.callback.notifications.last().mode)
    }

    // ------------------------------------------------------------------ L12

    @Test
    fun l12_offDuringInflightWritePartialRestoreAndForeignValuePreserved() {
        val f = Fixture(configure = {
            mode = 0
            cnc = 10
            autoCnc = 1
            spatial = 0
            wind = 0
            anc = 1
            eq[0] = 5
            eq[1] = 4
            eq[2] = -9
            // Restore-only fault: the mode START to music happens before the
            // EQ writes, so these conditions only fire during the restore.
            errorOnEqBandWhenMusic[1] = BmapErrorCode.RUNTIME
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = Controller(f.adapter, scope, debounceMs = 300)
        f.adapter.setCallback(controller)
        f.adapter.connect()

        f.peer.blockAudioAckOnce = true
        val executor = Executors.newFixedThreadPool(2)
        try {
            val activation = executor.submit {
                controller.onSetLevel(6)
            }
            assertTrue(
                "activation write reached the device",
                f.peer.audioAckArrived.await(2, TimeUnit.SECONDS),
            )
            // Arm the concurrent foreign value only now: the restore's EQ
            // pre-read runs in music mode, while the OFF_CHECK read still sees
            // the aware mode and must not be contaminated.
            f.peer.foreignTrebleWhenMusicRead = 7

            // OFF arrives while the activation write is still in flight.
            val off = executor.submit {
                controller.onOff()
            }
            Thread.sleep(100)
            f.peer.releaseAudioAck.countDown()
            activation.get(3, TimeUnit.SECONDS)
            off.get(3, TimeUnit.SECONDS)
        } finally {
            f.peer.releaseAudioAck.countDown()
            executor.shutdownNow()
        }

        // The restore was attempted, the mid band failed, and the concurrent
        // foreign treble value was not overwritten.
        assertEquals("0N!", controller.intentLabel)
        assertTrue(
            "mid-band SETGET was answered with ERROR Runtime 8",
            f.peer.transcript.any { it == "RX 0107040108" },
        )
        assertEquals(5, f.peer.eq[0]) // bass restored
        assertEquals(0, f.peer.eq[1]) // mid restore failed (Runtime 8)
        assertEquals(7, f.peer.eq[2]) // foreign value preserved
        assertEquals(0, f.peer.mode) // mode restore did happen

        // No write after the failed restore may target the foreign band.
        val lastEqWrites = eqFrames(f.sentFrames()).takeLast(3).map { hex(it.payload) }
        assertFalse(lastEqWrites.contains("f702"))
        writeEvidence("l12", f.peer.transcript)
    }
}