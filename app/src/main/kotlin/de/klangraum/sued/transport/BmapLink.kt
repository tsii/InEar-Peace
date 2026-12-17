package de.klangraum.sued.transport

import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Result of one request/response exchange. */
sealed interface BmapReply {
    data class Frame(val frame: BmapFrame) : BmapReply
    data object Timeout : BmapReply
    data class LinkLost(val cause: String) : BmapReply
}

/**
 * Serialized BMAP request/response engine over a [ByteChannel].
 *
 * - one request is in flight at a time (r01 §4: requests are serialized);
 * - the receive buffer may contain several back-to-back frames
 *   ([BmapFrame.parseAll]);
 * - replies are matched by address + operator semantics
 *   ([BmapFrame.answersRequest]); non-matching frames are pushes and are
 *   forwarded to [onPush] instead of being mis-parsed as the reply
 *   (r02 §1.2; PROTOCOL.md:L280-293 [E]);
 * - a STATUS arriving after a START is a push; the START waits for
 *   RESULT/ERROR;
 * - the inbox is drained before each request so a stale frame cannot be
 *   consumed as the new request's answer (r01 §4).
 *
 * The link itself has no timer thread; the caller may block in [request].
 */
class BmapLink(
    private val channel: ByteChannel,
    private val timing: BmapTiming = BmapTiming(),
) {
    @Volatile
    var onPush: ((BmapFrame) -> Unit)? = null

    @Volatile
    var onLinkLost: ((String) -> Unit)? = null

    private val requestLock = ReentrantLock()
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()
    private val inbox = ArrayDeque<BmapFrame>()

    @Volatile
    private var waitingForReply = false

    @Volatile
    private var closed = false

    @Volatile
    private var linkLostCause: String? = null

    fun connect() {
        closed = false
        linkLostCause = null
        channel.setListener(object : ByteChannel.Listener {
            override fun onBytes(bytes: ByteArray) {
                // ByteChannel contract: bytes are one complete, link-reassembled
                // BMAP message (BluetoothGattChannel does BLE reassembly).
                val frames = BmapFrame.parseAll(bytes)
                if (frames.isNotEmpty()) acceptFrames(frames)
            }

            override fun onDisconnected(cause: String) {
                handleLinkLost(cause)
            }
        })
        channel.connect()
    }

    fun close() {
        closed = true
        lock.withLock { condition.signalAll() }
        channel.setListener(null)
        channel.close()
    }

    /**
     * Sends [request] and waits for its address-matched reply.
     *
     * Non-matching frames (including STATUS-after-START) are delivered to
     * [onPush]. Returns [BmapReply.Timeout] when no matching reply arrives
     * within [timeoutMs]; the caller must then re-read before deciding
     * whether the write landed (client confirmation rule).
     */
    fun request(request: BmapFrame, timeoutMs: Long = timing.firstResponseTimeoutMs): BmapReply {
        if (closed) return BmapReply.LinkLost("link closed")
        requestLock.withLock {
            if (closed) return BmapReply.LinkLost("link closed")
            linkLostCause?.let { return BmapReply.LinkLost(it) }

            // Drain frames left over from the previous exchange as pushes.
            drainInboxAsPushes()

            lock.withLock { waitingForReply = true }
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            try {
                try {
                    channel.send(request.encode())
                } catch (error: Exception) {
                    return BmapReply.LinkLost(error.message ?: "send failed")
                }

                while (true) {
                    var match: BmapFrame? = null
                    var pushes: List<BmapFrame> = emptyList()
                    var lost: String? = null
                    var timedOut = false
                    lock.withLock {
                        lost = linkLostCause
                        if (lost == null && closed) lost = "link closed"
                        if (lost == null) {
                            val collected = mutableListOf<BmapFrame>()
                            match = takeReplyLocked(request, collected)
                            pushes = collected
                            if (match == null && pushes.isEmpty()) {
                                val remaining = deadline - System.nanoTime()
                                if (remaining <= 0L) {
                                    timedOut = true
                                } else {
                                    condition.awaitNanos(remaining)
                                }
                            }
                        }
                    }
                    // Never invoke callbacks while holding the inbox lock:
                    // a push consumer may synchronously issue another request.
                    for (push in pushes) onPush?.invoke(push)
                    if (lost != null) return BmapReply.LinkLost(lost)
                    if (match != null) return BmapReply.Frame(match)
                    if (timedOut) return BmapReply.Timeout
                }
            } finally {
                lock.withLock { waitingForReply = false }
            }
        }
    }

    /** Called for frames that do not answer the in-flight request. */
    private fun takeReplyLocked(request: BmapFrame, pushes: MutableList<BmapFrame>): BmapFrame? {
        val iterator = inbox.iterator()
        while (iterator.hasNext()) {
            val frame = iterator.next()
            if (BmapFrame.answersRequest(request, frame)) {
                iterator.remove()
                return frame
            }
            iterator.remove()
            pushes.add(frame)
        }
        return null
    }

    private fun drainInboxAsPushes() {
        val pushes = lock.withLock {
            if (inbox.isEmpty()) return
            val drained = mutableListOf<BmapFrame>()
            while (inbox.isNotEmpty()) drained.add(inbox.removeFirst())
            drained
        }
        for (push in pushes) onPush?.invoke(push)
    }

    private fun acceptFrames(frames: List<BmapFrame>) {
        val pushes = mutableListOf<BmapFrame>()
        lock.withLock {
            if (waitingForReply) {
                for (frame in frames) inbox.addLast(frame)
                condition.signalAll()
            } else {
                pushes.addAll(frames)
            }
        }
        for (push in pushes) onPush?.invoke(push)
    }

    private fun handleLinkLost(cause: String) {
        linkLostCause = cause
        lock.withLock { condition.signalAll() }
        onLinkLost?.invoke(cause)
    }
}