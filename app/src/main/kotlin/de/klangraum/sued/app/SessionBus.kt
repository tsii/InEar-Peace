package de.klangraum.sued.app

import android.content.Context
import de.klangraum.sued.device.DevicePortSource
import de.klangraum.sued.device.UnavailableDevicePortSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Aggregated outcome of the API-33+ system add-tile flow for both tiles. */
enum class TileAddOutcome {
    /** At least one tile was added; both tiles are present afterwards. */
    ADDED,

    /** Both tiles were already present; the system showed no prompt. */
    ALREADY_ADDED,

    /** The user declined a system prompt; do not prompt again. */
    DECLINED,

    /** The system reported an error (1000–1005) or the flow could not start. */
    FAILED,
}

/**
 * Activity-bound launcher for the API-33+ add-tile flow (amendment 2026-12-17).
 *
 * Implemented by [KlangraumApplication]: `requestAddTileService` requires the
 * calling app to be foreground and must be invoked from the Activity context.
 */
fun interface TileAddLauncher {
    /** Starts the system flow for both tiles; false = no foreground activity. */
    fun requestAddTiles(onResult: (TileAddOutcome) -> Unit): Boolean
}

/**
 * Process-wide command bus (activity + both tiles share one AppViewModel).
 *
 * Guarantees:
 *  - commands are serialized;
 *  - rapid level changes coalesce to the latest pending value;
 *  - OFF is prioritized: pending level/normal commands are dropped and a
 *    running level/normal command is cancelled so OFF reaches the controller
 *    immediately (the controller itself makes OFF win against in-flight writes);
 *  - mode switches are serialized barriers;
 *  - every command has a bounded timeout and an explicit retry budget;
 *  - cancellation is available for process/test teardown.
 */
class SessionBus internal constructor(
    internal val scope: CoroutineScope,
) {
    enum class Priority { NORMAL, LEVEL, OFF, MODE }

    class Command internal constructor(
        internal val priority: Priority,
        internal val coalesceKey: String?,
        internal val tag: String,
        internal val timeoutMs: Long,
        internal val maxRetries: Int,
        internal val block: suspend () -> Unit,
    )

    private val lock = Any()
    private val queue = ArrayDeque<Command>()
    private val signal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var worker: Job? = null

    @Volatile
    private var current: Job? = null

    @Volatile
    private var currentPriority: Priority? = null

    @Volatile
    private var accepting = true

    /** Set by AppViewModel to surface terminal command failures. */
    @Volatile
    var failureHandler: ((Command, Throwable) -> Unit)? = null

    /** WS4 installs the real transport here; default is honest unavailability. */
    @Volatile
    var devicePortSource: DevicePortSource = UnavailableDevicePortSource()

    /** WS5c installs the simulator port provider here. */
    @Volatile
    var simPortProvider: SimPortProvider? = null

    /** WS5c installs the diagnostics collector/exporter here. */
    @Volatile
    var diagnosticsExporter: DiagnosticsExporter? = null

    /** KlangraumApplication installs the Activity-bound add-tile flow here. */
    @Volatile
    var tileAddLauncher: TileAddLauncher? = null

    fun submit(command: Command) {
        var cancelRunning: Job? = null
        synchronized(lock) {
            if (!accepting) return
            when (command.priority) {
                Priority.LEVEL -> {
                    queue.removeAll { it.priority == Priority.LEVEL }
                    queue.addLast(command)
                    if (currentPriority == Priority.LEVEL) cancelRunning = current
                }
                Priority.OFF -> {
                    queue.removeAll {
                        (it.priority == Priority.LEVEL || it.priority == Priority.NORMAL) &&
                            it.tag != "session-started"
                    }
                    if (queue.none { it.priority == Priority.OFF }) {
                        queue.addFirst(command)
                    }
                    if (currentPriority == Priority.LEVEL || currentPriority == Priority.NORMAL) {
                        cancelRunning = current
                    }
                }
                Priority.MODE -> {
                    queue.removeAll {
                        it.priority == Priority.MODE ||
                            it.priority == Priority.LEVEL ||
                            it.priority == Priority.NORMAL
                    }
                    queue.addLast(command)
                    if (currentPriority == Priority.LEVEL || currentPriority == Priority.NORMAL) {
                        cancelRunning = current
                    }
                }
                Priority.NORMAL -> {
                    if (command.coalesceKey != null) {
                        queue.removeAll { it.coalesceKey == command.coalesceKey }
                    }
                    queue.addLast(command)
                }
            }
        }
        cancelRunning?.cancel()
        ensureWorker()
        signal.trySend(Unit)
    }

    fun cancelAll() {
        accepting = false
        val running = synchronized(lock) {
            queue.clear()
            current
        }
        running?.cancel()
        worker?.cancel()
        worker = null
    }

    private fun ensureWorker() {
        if (worker != null || !accepting) return
        synchronized(lock) {
            if (worker != null || !accepting) return
            worker = scope.launch { runLoop() }
        }
    }

    private suspend fun runLoop() {
        while (scope.isActive) {
            signal.receive()
            while (true) {
                val command = synchronized(lock) {
                    if (queue.isEmpty()) null else queue.removeFirst()
                } ?: break
                currentPriority = command.priority
                val job = scope.launch { runWithPolicy(command) }
                current = job
                job.join()
                current = null
                currentPriority = null
            }
        }
    }

    private suspend fun runWithPolicy(command: Command) {
        var attempt = 0
        while (true) {
            val completed = try {
                withTimeoutOrNull(command.timeoutMs) {
                    command.block()
                    true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (attempt < command.maxRetries) {
                    attempt++
                    continue
                }
                failureHandler?.invoke(command, error)
                return
            }
            if (completed == true) return
            if (attempt < command.maxRetries) {
                attempt++
                continue
            }
            failureHandler?.invoke(
                command,
                CommandTimeoutException("Command '${command.tag}' timed out"),
            )
            return
        }
    }

    class CommandTimeoutException(message: String) : RuntimeException(message)

    companion object {
        @Volatile
        private var instance: SessionBus? = null

        @JvmStatic
        fun getInstance(@Suppress("UNUSED_PARAMETER") context: Context): SessionBus =
            getInstance()

        @JvmStatic
        fun getInstance(): SessionBus =
            instance ?: synchronized(this) {
                instance ?: SessionBus(
                    CoroutineScope(SupervisorJob() + Dispatchers.Default),
                ).also { instance = it }
            }

        /** The one AppViewModel shared by activity and both tiles. */
        @JvmStatic
        fun appViewModel(context: Context): AppViewModel =
            AppViewModel.getInstance(context)

        internal fun createForTest(scope: CoroutineScope): SessionBus = SessionBus(scope)
    }
}

/** Convenience factories; keeps call sites in AppViewModel readable. */
internal fun normalCommand(
    tag: String,
    timeoutMs: Long = 5_000L,
    maxRetries: Int = 0,
    block: suspend () -> Unit,
): SessionBus.Command = SessionBus.Command(
    priority = SessionBus.Priority.NORMAL,
    coalesceKey = null,
    tag = tag,
    timeoutMs = timeoutMs,
    maxRetries = maxRetries,
    block = block,
)

internal fun levelCommand(
    timeoutMs: Long = 5_000L,
    block: suspend () -> Unit,
): SessionBus.Command = SessionBus.Command(
    priority = SessionBus.Priority.LEVEL,
    coalesceKey = "level",
    tag = "level",
    timeoutMs = timeoutMs,
    maxRetries = 0,
    block = block,
)

internal fun offCommand(
    timeoutMs: Long = 10_000L,
    block: suspend () -> Unit,
): SessionBus.Command =
    SessionBus.Command(
        priority = SessionBus.Priority.OFF,
        coalesceKey = null,
        tag = "off",
        timeoutMs = timeoutMs,
        maxRetries = 0,
        block = block,
    )

internal fun modeCommand(
    tag: String,
    timeoutMs: Long = 20_000L,
    block: suspend () -> Unit,
): SessionBus.Command = SessionBus.Command(
    priority = SessionBus.Priority.MODE,
    coalesceKey = "mode",
    tag = tag,
    timeoutMs = timeoutMs,
    maxRetries = 0,
    block = block,
)