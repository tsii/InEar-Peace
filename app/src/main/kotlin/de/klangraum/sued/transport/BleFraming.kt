package de.klangraum.sued.transport

/** Segments are indexed by one nibble each, so at most 16 per message (r01 §2.1). */
const val BLE_MAX_SEGMENTS = 16

/**
 * Usable BMAP bytes per ATT write/notification at a given MTU: 3 ATT bytes
 * plus the 1 segmentation byte (r01 §2.1; BleFraming.kt:L17).
 */
fun bleChunkSize(mtu: Int): Int = (mtu - 4).coerceAtLeast(1)

/**
 * BLE segmentation layer (r01 §2.1; BleFraming.kt:L20-38).
 *
 * Every ATT payload is `[seg] + chunk`, `seg = (lastIndex shl 4) | index`.
 * `0x00` is the common single-frame case; `0x10,0x11` a two-segment message.
 * A message needing more than 16 segments is rejected.
 */
object BleSegmentation {
    fun segment(message: ByteArray, mtu: Int): List<ByteArray> {
        val chunk = bleChunkSize(mtu)
        val count = if (message.isEmpty()) 1 else (message.size + chunk - 1) / chunk
        require(count <= BLE_MAX_SEGMENTS) {
            "BMAP message of ${message.size}B needs $count segments at MTU $mtu"
        }
        val last = (count - 1).coerceAtLeast(0)
        return (0 until count).map { index ->
            val from = index * chunk
            val to = minOf(from + chunk, message.size)
            val body = if (from < message.size) message.copyOfRange(from, to) else ByteArray(0)
            ByteArray(1 + body.size).also { frame ->
                frame[0] = ((last shl 4) or index).toByte()
                body.copyInto(frame, 1)
            }
        }
    }
}

/**
 * Reassembles `[seg]+chunk` notifications into complete BMAP messages
 * (r01 §2.2; BleFraming.kt class BleReassembler).
 *
 * Rules:
 *  - `index != expectedIndex`: clear the buffer; a non-zero index is a stray
 *    tail segment and is dropped immediately (B03);
 *  - index 0 in that situation restarts cleanly (new 0x00/0x10 mid-message
 *    never splices two messages);
 *  - `index == last` completes the message.
 *
 * Not thread-safe: feed from one place (the GATT callback thread).
 */
class BleReassembler {
    private val segments = mutableListOf<ByteArray>()
    private var expectedIndex = 0

    /** @return a complete reassembled BMAP message, or null while incomplete/dropped. */
    fun accept(frame: ByteArray): ByteArray? {
        if (frame.isEmpty()) return null
        val header = frame[0].toInt() and 0xFF
        val last = header ushr 4
        val index = header and 0x0F
        val body = frame.copyOfRange(1, frame.size)

        if (index != expectedIndex) {
            segments.clear()
            if (index != 0) {
                // Stray tail (e.g. B03): drop, resynchronise on the next index 0.
                expectedIndex = 0
                return null
            }
            // index == 0: clean restart, no splicing.
        }

        segments.add(body)
        if (index == last) {
            val message = when (segments.size) {
                1 -> segments[0]
                else -> {
                    val size = segments.sumOf { it.size }
                    ByteArray(size).also { out ->
                        var pos = 0
                        for (segment in segments) {
                            segment.copyInto(out, pos)
                            pos += segment.size
                        }
                    }
                }
            }
            segments.clear()
            expectedIndex = 0
            return message
        }
        expectedIndex = index + 1
        return null
    }

    fun reset() {
        segments.clear()
        expectedIndex = 0
    }
}