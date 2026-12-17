package de.klangraum.sued.transport

import java.io.IOException
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Byte-level test transport for the live path (test source only).
 *
 * It records every BMAP message the production code sends and delivers raw
 * bytes back. It deliberately knows nothing about DeviceReading, ProfileChange
 * or codec objects: the productive codec/parsers/adapter must do that work.
 */
class TestByteChannel : ByteChannel {
    @Volatile
    private var listener: ByteChannel.Listener? = null

    @Volatile
    var connected: Boolean = false
        private set

    @Volatile
    var peer: TestBosePeer? = null

    val sent: MutableList<ByteArray> = Collections.synchronizedList(mutableListOf())

    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "test-byte-channel").apply { isDaemon = true }
    }

    override val isConnected: Boolean
        get() = connected

    override fun setListener(listener: ByteChannel.Listener?) {
        this.listener = listener
    }

    override fun connect() {
        connected = true
    }

    override fun send(bytes: ByteArray) {
        if (!connected) throw IOException("test channel is closed")
        val copy = bytes.copyOf()
        sent.add(copy)
        peer?.onBytes(copy)
    }

    override fun close() {
        connected = false
        scheduler.shutdownNow()
    }

    /** Delivers one complete BMAP message (already link-reassembled). */
    fun deliver(bytes: ByteArray) {
        listener?.onBytes(bytes)
    }

    fun deliverDelayed(bytes: ByteArray, delayMs: Long) {
        scheduler.schedule({ listener?.onBytes(bytes) }, delayMs, TimeUnit.MILLISECONDS)
    }

    fun dropConnection(cause: String) {
        connected = false
        listener?.onDisconnected(cause)
    }

    fun clearSent() {
        sent.clear()
    }

    fun sentHex(): List<String> = synchronized(sent) { sent.map(::hex) }
}

internal fun hex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it) }

internal fun unhex(value: String): ByteArray {
    require(value.length % 2 == 0) { "odd hex length: ${value.length}" }
    return ByteArray(value.length / 2) { index ->
        value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

/** Independent test-side frame representation; no production codec use. */
internal data class TestFrame(
    val fblock: Int,
    val function: Int,
    val op: Int,
    val payload: ByteArray,
) {
    fun encode(): ByteArray {
        val out = ByteArray(4 + payload.size)
        out[0] = fblock.toByte()
        out[1] = function.toByte()
        out[2] = op.toByte()
        out[3] = payload.size.toByte()
        payload.copyInto(out, 4)
        return out
    }

    fun hex(): String = de.klangraum.sued.transport.hex(encode())

    companion object {
        fun parseAll(bytes: ByteArray): List<TestFrame> {
            val frames = mutableListOf<TestFrame>()
            var pos = 0
            while (pos + 4 <= bytes.size) {
                val length = bytes[pos + 3].toInt() and 0xFF
                if (pos + 4 + length > bytes.size) break
                frames.add(
                    TestFrame(
                        fblock = bytes[pos].toInt() and 0xFF,
                        function = bytes[pos + 1].toInt() and 0xFF,
                        op = bytes[pos + 2].toInt() and 0x0F,
                        payload = bytes.copyOfRange(pos + 4, pos + 4 + length),
                    ),
                )
                pos += 4 + length
            }
            return frames
        }
    }
}

internal fun testFrame(fblock: Int, function: Int, op: Int, payload: ByteArray = ByteArray(0)) =
    TestFrame(fblock, function, op, payload)

internal fun ascii(value: String): ByteArray = value.toByteArray(Charsets.US_ASCII)