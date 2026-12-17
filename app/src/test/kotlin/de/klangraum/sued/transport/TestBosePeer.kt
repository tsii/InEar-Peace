package de.klangraum.sued.transport

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Scripted byte-level Bose peer for JVM tests (test source only).
 *
 * It parses/builds raw BMAP bytes independently of the production codec and
 * never creates a DeviceReading/ProfileChange. The productive adapter must do
 * all interpretation. State is intentionally small and synthetic; cases that
 * use it are marked synthetic in the tests. Published vectors/facts are used
 * where cited.
 */
class TestBosePeer(
    private val channel: TestByteChannel,
) {
    var version: String = "1.2.0"
    var productName: String? = "Bose QuietComfort Ultra Earbuds (2nd Gen)"
    var productId: Int? = 0x4062
    var variant: Int = 1

    var mode: Int = 0
    var cnc: Int = 10
    var autoCnc: Int = 1
    var spatial: Int = 0
    var wind: Int = 0
    var anc: Int = 1

    var eqMin: Int = -10
    var eqMax: Int = 10
    val eq: MutableMap<Int, Int> = mutableMapOf(0 to 0, 1 to 0, 2 to 0)

    var subscribedMask: Long = 0

    /** When false, writes are acknowledged but do not change state (l10). */
    var applyWrites: Boolean = true

    var errorOnVersion: Int? = null
    var errorOnName: Int? = null
    var errorOnProductId: Int? = null
    var errorOnAudioWrite: Int? = null
    var errorOnAudioWriteWhenMusic: Int? = null
    var errorOnModeStart: Int? = null
    var errorOnSubscribe: Int? = null
    val errorOnEqBand: MutableMap<Int, Int> = mutableMapOf()
    val errorOnEqBandWhenMusic: MutableMap<Int, Int> = mutableMapOf()

    var dropAudioAckOnce: Boolean = false
    var dropModeResultOnce: Boolean = false
    /** l10: delay only the [31.10] SETGET ack, one shot. */
    var delayAudioAckOnceMs: Long? = null

    var responseDelayMs: Long = 0
    var extraBeforeNextResponse: ByteArray? = null

    /** l12: block the first [31.10] write until the test releases it. */
    var blockAudioAckOnce: Boolean = false
    val audioAckArrived = CountDownLatch(1)
    val releaseAudioAck = CountDownLatch(1)

    /** l12: a foreign value lands when the restore reads EQ in music mode. */
    var foreignTrebleWhenMusicRead: Int? = null

    val transcript: MutableList<String> = Collections.synchronizedList(mutableListOf())

    fun onBytes(bytes: ByteArray) {
        transcript.add("TX " + hex(bytes))
        val frames = TestFrame.parseAll(bytes)
        for (frame in frames) handle(frame)
    }

    private fun handle(frame: TestFrame) {
        when (frame.op) {
            0 -> respondError(frame, 5) // SET not used by the live path
            1 -> handleGet(frame)
            2 -> handleSetGet(frame)
            5 -> handleStart(frame)
            else -> respondError(frame, 5)
        }
    }

    private fun handleGet(frame: TestFrame) {
        when (frame.fblock to frame.function) {
            0 to 1 -> {
                val error = errorOnVersion
                if (error != null) respondError(frame, error)
                else respond(testFrame(0, 1, 3, ascii(version)))
            }
            1 to 2 -> {
                val error = errorOnName
                val name = productName
                when {
                    error != null -> respondError(frame, error)
                    name == null -> respond(testFrame(1, 2, 3, byteArrayOf(0)))
                    else -> respond(testFrame(1, 2, 3, byteArrayOf(0) + ascii(name)))
                }
            }
            0 to 3 -> {
                val error = errorOnProductId
                val id = productId
                when {
                    error != null -> respondError(frame, error)
                    id == null -> respond(testFrame(0, 3, 3, byteArrayOf(0)))
                    else -> respond(
                        testFrame(
                            0, 3, 3,
                            byteArrayOf(
                                ((id ushr 8) and 0xFF).toByte(),
                                (id and 0xFF).toByte(),
                                variant.toByte(),
                            ),
                        ),
                    )
                }
            }
            4 to 5 -> {
                val id = productId ?: 0
                val name = productName.orEmpty()
                val payload = ByteArray(10) + ascii(name)
                // bytes 0..5 MAC, byte 6 flags (bit2 = isBoseProduct),
                // bytes 7..8 product id BE, byte 9 variant (Parsers.kt:L245-274)
                payload[6] = 0x04
                payload[7] = ((id ushr 8) and 0xFF).toByte()
                payload[8] = (id and 0xFF).toByte()
                payload[9] = variant.toByte()
                respond(testFrame(4, 5, 3, payload))
            }
            31 to 3 -> respond(testFrame(31, 3, 3, byteArrayOf(mode.toByte())))
            31 to 10 -> respond(testFrame(31, 10, 3, audioPayload()))
            1 to 7 -> {
                if (mode == 0) {
                    foreignTrebleWhenMusicRead?.let { value ->
                        eq[2] = value
                        foreignTrebleWhenMusicRead = null
                    }
                }
                respond(testFrame(1, 7, 3, eqPayload()))
            }
            9 to 2 -> respond(testFrame(9, 2, 3, maskPayload()))
            else -> respondError(frame, 4)
        }
    }

    private fun handleSetGet(frame: TestFrame) {
        when (frame.fblock to frame.function) {
            9 to 2 -> {
                val error = errorOnSubscribe
                if (error != null) {
                    respondError(frame, error)
                    return
                }
                if (frame.payload.size >= 5) {
                    var mask = 0L
                    for (i in 1..4) mask = (mask shl 8) or (frame.payload[i].toLong() and 0xFF)
                    subscribedMask = mask
                }
                respond(testFrame(9, 2, 3, maskPayload()))
            }
            31 to 10 -> {
                if (blockAudioAckOnce) {
                    blockAudioAckOnce = false
                    audioAckArrived.countDown()
                    releaseAudioAck.await(2, TimeUnit.SECONDS)
                }
                val error = errorOnAudioWrite ?: if (mode == 0) errorOnAudioWriteWhenMusic else null
                if (error != null) {
                    respondError(frame, error)
                    return
                }
                if (frame.payload.size < 5) {
                    respondError(frame, 1)
                    return
                }
                if (applyWrites) {
                    cnc = frame.payload[0].toInt() and 0xFF
                    autoCnc = frame.payload[1].toInt() and 0xFF
                    spatial = frame.payload[2].toInt() and 0xFF
                    wind = frame.payload[3].toInt() and 0xFF
                    anc = frame.payload[4].toInt() and 0xFF
                }
                val delayedAck = delayAudioAckOnceMs
                if (delayedAck != null) {
                    delayAudioAckOnceMs = null
                    val bytes = testFrame(31, 10, 3, audioPayload()).encode()
                    transcript.add("RX " + hex(bytes))
                    channel.deliverDelayed(bytes, delayedAck)
                    return
                }
                if (dropAudioAckOnce) {
                    dropAudioAckOnce = false
                    return
                }
                respond(testFrame(31, 10, 3, audioPayload()))
            }
            1 to 7 -> {
                if (frame.payload.size < 2) {
                    respondError(frame, 1)
                    return
                }
                val value = frame.payload[0].toInt()
                val band = frame.payload[1].toInt() and 0xFF
                if (band !in eq) {
                    respondError(frame, 6)
                    return
                }
                val error = errorOnEqBand[band]
                    ?: if (mode == 0) errorOnEqBandWhenMusic[band] else null
                if (error != null) {
                    respondError(frame, error)
                    return
                }
                if (value < eqMin || value > eqMax) {
                    respondError(frame, 6)
                    return
                }
                if (applyWrites) eq[band] = value
                respond(testFrame(1, 7, 3, eqPayload()))
            }
            else -> respondError(frame, 4)
        }
    }

    private fun handleStart(frame: TestFrame) {
        if (frame.fblock to frame.function != 31 to 3) {
            respondError(frame, 4)
            return
        }
        val error = errorOnModeStart
        if (error != null) {
            respondError(frame, error)
            return
        }
        if (frame.payload.isEmpty()) {
            respondError(frame, 1)
            return
        }
        if (applyWrites) mode = frame.payload[0].toInt() and 0xFF
        // Push first, then the RESULT ack (PROTOCOL.md:L280-293 [E]).
        respond(testFrame(31, 3, 3, byteArrayOf(mode.toByte())))
        if (dropModeResultOnce) {
            dropModeResultOnce = false
            return
        }
        respond(testFrame(31, 3, 6, byteArrayOf(mode.toByte())))
    }

    private fun audioPayload(): ByteArray = byteArrayOf(
        cnc.toByte(),
        autoCnc.toByte(),
        spatial.toByte(),
        wind.toByte(),
        anc.toByte(),
    )

    private fun eqPayload(): ByteArray {
        val out = ByteArray(12)
        for (band in 0..2) {
            val offset = band * 4
            out[offset] = eqMin.toByte()
            out[offset + 1] = eqMax.toByte()
            out[offset + 2] = (eq[band] ?: 0).toByte()
            out[offset + 3] = band.toByte()
        }
        return out
    }

    private fun maskPayload(): ByteArray = byteArrayOf(
        ((subscribedMask ushr 24) and 0xFF).toByte(),
        ((subscribedMask ushr 16) and 0xFF).toByte(),
        ((subscribedMask ushr 8) and 0xFF).toByte(),
        (subscribedMask and 0xFF).toByte(),
    )

    private fun respondError(frame: TestFrame, code: Int) {
        respond(testFrame(frame.fblock, frame.function, 4, byteArrayOf(code.toByte())))
    }

    private fun respond(frame: TestFrame) {
        extraBeforeNextResponse?.let {
            extraBeforeNextResponse = null
            emit(it)
        }
        emit(frame.encode())
    }

    private fun emit(bytes: ByteArray) {
        transcript.add("RX " + hex(bytes))
        if (responseDelayMs > 0) {
            channel.deliverDelayed(bytes, responseDelayMs)
        } else {
            channel.deliver(bytes)
        }
    }
}

