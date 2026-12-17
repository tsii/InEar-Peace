package de.klangraum.sued.transport

/**
 * BMAP frame codec (transport-independent).
 *
 * Wire layout: `[fblock_id, function_id, flags, payload_length, payload...]`.
 * The frame length is `payload_length + 4`; the length byte is at offset 3 and
 * covers the payload only (r02 §1.1, NOTES.md:L92-94; pybmap protocol.py:L15-49;
 * depau Protocol.kt:L42-56).
 *
 * flags = (device_id << 6) | (port_num << 4) | (operator & 0x0F)
 * (r02 §1.1; Protocol.kt:L1-7). All requests built here use device 0 / port 0.
 */
class BmapFrame(
    val fblock: Int,
    val function: Int,
    val operator: Int,
    val payload: ByteArray = ByteArray(0),
    val deviceId: Int = 0,
    val port: Int = 0,
) {
    init {
        require(fblock in 0..0xFF) { "fblock out of byte range: $fblock" }
        require(function in 0..0xFF) { "function out of byte range: $function" }
        require(operator in 0..0x0F) { "operator out of nibble range: $operator" }
        require(deviceId in 0..0x03) { "deviceId out of range: $deviceId" }
        require(port in 0..0x03) { "port out of range: $port" }
        require(payload.size <= 0xFF) { "BMAP payload too long: ${payload.size}" }
    }

    val address: BmapAddress
        get() = BmapAddress(fblock, function)

    /** `(device_id << 6) | (port_num << 4) | (operator & 0x0F)`. */
    val flags: Int
        get() = (deviceId shl 6) or (port shl 4) or (operator and 0x0F)

    /** Encodes the bare BMAP frame (no BLE segmentation byte). */
    fun encode(): ByteArray {
        val out = ByteArray(4 + payload.size)
        out[0] = fblock.toByte()
        out[1] = function.toByte()
        out[2] = flags.toByte()
        out[3] = payload.size.toByte()
        payload.copyInto(out, 4)
        return out
    }

    override fun equals(other: Any?): Boolean =
        other is BmapFrame &&
            fblock == other.fblock &&
            function == other.function &&
            operator == other.operator &&
            deviceId == other.deviceId &&
            port == other.port &&
            payload.contentEquals(other.payload)

    override fun hashCode(): Int {
        var result = fblock
        result = 31 * result + function
        result = 31 * result + operator
        result = 31 * result + deviceId
        result = 31 * result + port
        result = 31 * result + payload.contentHashCode()
        return result
    }

    override fun toString(): String =
        "[%d.%d] op=%d len=%d %s".format(
            fblock,
            function,
            operator,
            payload.size,
            payload.joinToString("") { "%02x".format(it) },
        )

    companion object {
        /**
         * Strict single-frame parse. Returns null unless the complete frame
         * (`data[3] + 4` bytes) is present inside [data] at [offset].
         * A truncated length field or payload never yields a partial frame
         * (r01 §2.4 B05; Protocol.kt:L42-51).
         */
        fun parse(data: ByteArray, offset: Int = 0): BmapFrame? {
            if (offset < 0 || offset > data.size) return null
            if (data.size - offset < 4) return null
            val payloadLength = data[offset + 3].toInt() and 0xFF
            if (payloadLength > data.size - offset - 4) return null
            val flags = data[offset + 2].toInt() and 0xFF
            return BmapFrame(
                fblock = data[offset].toInt() and 0xFF,
                function = data[offset + 1].toInt() and 0xFF,
                operator = flags and 0x0F,
                payload = data.copyOfRange(offset + 4, offset + 4 + payloadLength),
                deviceId = (flags ushr 6) and 0x03,
                port = (flags ushr 4) and 0x03,
            )
        }

        /**
         * Splits a reassembled buffer that may hold several back-to-back BMAP
         * frames (r02 §1.2; Protocol.kt:L77-85). Stops at the first truncated
         * frame; trailing bytes that cannot form a complete frame are dropped.
         */
        fun parseAll(data: ByteArray): List<BmapFrame> {
            val frames = mutableListOf<BmapFrame>()
            var pos = 0
            while (pos + 4 <= data.size) {
                val frame = parse(data, pos) ?: break
                frames.add(frame)
                pos += 4 + frame.payload.size
            }
            return frames
        }

        /**
         * Address-based reply correlation. BMAP has no transaction id
         * (r02 §1.2):
         *  - START is answered by RESULT or ERROR, never STATUS;
         *  - GET / SETGET are answered by STATUS or ERROR;
         *  - STATUS after START is the push, not the ack
         *    (Protocol.kt:L57-70; PROTOCOL.md:L280-293 [E]).
         */
        fun answersRequest(request: BmapFrame, reply: BmapFrame): Boolean {
            if (request.address != reply.address) return false
            return when (request.operator) {
                BmapOperator.START ->
                    reply.operator == BmapOperator.RESULT || reply.operator == BmapOperator.ERROR
                BmapOperator.GET, BmapOperator.SETGET ->
                    reply.operator == BmapOperator.STATUS || reply.operator == BmapOperator.ERROR
                else ->
                    reply.operator == BmapOperator.STATUS ||
                        reply.operator == BmapOperator.RESULT ||
                        reply.operator == BmapOperator.ERROR
            }
        }
    }
}

/** `(fblock, function)` address; replies are correlated on it (r02 §1.2). */
data class BmapAddress(val fblock: Int, val function: Int) {
    override fun toString(): String = "[$fblock.$function]"
}

/** BMAP operators (r02 §1.1; pybmap constants.py:L4-11; Protocol.kt:L9-18). */
object BmapOperator {
    const val SET = 0
    const val GET = 1
    const val SETGET = 2
    const val STATUS = 3
    const val ERROR = 4
    const val START = 5
    const val RESULT = 6
    const val PROCESSING = 7
}

/** BMAP error codes carried in ERROR payload byte 0 (r02 §1.1; NOTES.md:L609-624). */
object BmapErrorCode {
    const val UNKNOWN = 0
    const val LENGTH = 1
    const val CHECKSUM = 2
    const val FBLOCK_NOT_SUPPORTED = 3
    const val FUNCTION_NOT_SUPPORTED = 4
    const val OPERATOR_NOT_SUPPORTED = 5
    const val INVALID_DATA = 6
    const val DATA_UNAVAILABLE = 7
    const val RUNTIME = 8
    const val TIMEOUT = 9
    const val INVALID_STATE = 10
    const val INVALID_TRANSITION = 15
    const val INSECURE_TRANSPORT = 20

    fun name(code: Int): String = when (code) {
        UNKNOWN -> "Unknown"
        LENGTH -> "Length"
        CHECKSUM -> "Chksum"
        FBLOCK_NOT_SUPPORTED -> "FblockNotSupp"
        FUNCTION_NOT_SUPPORTED -> "FuncNotSupp"
        OPERATOR_NOT_SUPPORTED -> "OpNotSupp(auth)"
        INVALID_DATA -> "InvalidData"
        DATA_UNAVAILABLE -> "DataUnavail"
        RUNTIME -> "Runtime"
        TIMEOUT -> "Timeout"
        INVALID_STATE -> "InvalidState"
        INVALID_TRANSITION -> "InvalidTransition"
        INSECURE_TRANSPORT -> "InsecureTransport"
        else -> "Error$code"
    }
}