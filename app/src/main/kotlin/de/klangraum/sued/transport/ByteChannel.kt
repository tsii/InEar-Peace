package de.klangraum.sued.transport

import java.io.IOException

/**
 * Minimal byte transport below the BMAP codec.
 *
 * A message passed to [send] is one complete BMAP message (one or more
 * concatenated BMAP frames); the channel is responsible for any link-specific
 * framing. [BluetoothGattChannel] adds BLE segmentation and reassembly, while
 * the JVM test transport passes bytes through unchanged.
 *
 * Synchronous/blocking operation is allowed: the adapter is called off the UI
 * thread by WS5b. Implementations must serialize their own writes.
 */
interface ByteChannel {
    interface Listener {
        /** One complete, link-reassembled BMAP message. */
        fun onBytes(bytes: ByteArray)

        /** The link is gone; [cause] is concrete and safe for diagnostics. */
        fun onDisconnected(cause: String)
    }

    val isConnected: Boolean

    fun setListener(listener: Listener?)

    /** Establishes the byte link. @throws IOException on failure. */
    @Throws(IOException::class)
    fun connect()

    /** Sends one complete BMAP message. @throws IOException on failure. */
    @Throws(IOException::class)
    fun send(bytes: ByteArray)

    /** Releases the link. Must be safe to call more than once. */
    fun close()
}

/**
 * Transport timing facts from r01 §4 (GattTransport.kt:L37-44,L299-315;
 * DeviceRepository.kt:L70,L370-396; PROTOCOL.md:L746-770 [E]).
 *
 * Kept in one value so tests can shorten waits without changing semantics.
 */
data class BmapTiming(
    val connectTimeoutMs: Long = 20_000,
    val setupTimeoutMs: Long = 10_000,
    val firstResponseTimeoutMs: Long = 3_000,
    val drainSilenceMs: Long = 500,
    val writeTimeoutMs: Long = 5_000,
    val keepaliveIntervalMs: Long = 20_000,
    val connectRounds: Int = 3,
    val connectRetryDelayMs: Long = 1_200,
    val requestedMtu: Int = 247,
)