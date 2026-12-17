package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault

/** Operating mode of the simulated headphone. */
enum class SimMode { MUSIC, AWARENESS }

/** EQ bands of the simulated headphone. */
enum class SimEqBand { BASS, MID, TREBLE }

/** Immutable three-band EQ state of the simulated headphone. */
data class SimEqState(val bass: Int, val mid: Int, val treble: Int) {
    fun valueOf(band: SimEqBand): Int = when (band) {
        SimEqBand.BASS -> bass
        SimEqBand.MID -> mid
        SimEqBand.TREBLE -> treble
    }

    fun toMap(): Map<SimEqBand, Int> = linkedMapOf(
        SimEqBand.BASS to bass,
        SimEqBand.MID to mid,
        SimEqBand.TREBLE to treble,
    )

    companion object {
        /** Personal music state "M" of the simulated headphone. */
        val PERSONAL = SimEqState(1, 0, -1)

        /** Foreign music state "X" used by the EXTERNAL_CHANGE fault. */
        val FOREIGN = SimEqState(0, 1, 0)

        val NEUTRAL = SimEqState(0, 0, 0)
    }
}

/**
 * One logical write in the simulator's own command protocol.
 *
 * A null field means "leave this field unchanged", exactly like the core
 * [de.klangraum.sued.core.ProfileChange]. The simulator protocol is transport
 * independent; [SimPort] translates to/from the core model.
 */
data class SimProfileChange(
    val mode: SimMode? = null,
    val attenuation: Int? = null,
    val eq: SimEqState? = null,
)

/** Capabilities reported by the simulated headphone. */
data class SimCapabilities(
    val awarenessControl: Boolean,
    val eqControl: Boolean,
    val mediaVolumeFixed: Boolean,
)

/**
 * Identity of the simulated headphone. [supported] is false in WRONG_MODEL
 * mode; the identity check then fails and no setting changes are allowed.
 */
data class SimIdentity(
    val deviceId: String,
    val manufacturer: String,
    val model: String,
    val firmware: String,
    val supported: Boolean,
    val capabilities: SimCapabilities,
)

/** Complete, queryable state of the simulated headphone. */
data class SimDeviceState(
    val identity: SimIdentity,
    val mode: SimMode,
    val attenuation: Int?,
    val eq: SimEqState,
    val mediaVolume: Int,
)

/** Error codes of the simulator protocol (success/error responses). */
enum class SimErrorCode {
    WRONG_MODEL,
    EQ_UNSUPPORTED,
    NOT_CONNECTED,
    WRITE_REJECTED,
}

/** Error payload of a failed simulator response. */
data class SimError(val code: SimErrorCode)

/** Why a simulated connection went down. */
enum class SimDisconnectReason {
    LOCAL_REQUEST,
    FAULT_INJECTED,
    RECONNECT,
}

/**
 * Commands of the simulator's own protocol. Every command carries a request id
 * and the session generation it belongs to. [responseDelayMs] is an optional
 * per-command delay applied to the response event.
 */
sealed interface SimCommand {
    val requestId: Long
    val generation: Int
    val responseDelayMs: Long

    data class Connect(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class Disconnect(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    /** Binds the engine's notification generation to the port session. */
    data class SetGeneration(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class Identify(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class ReadState(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class WriteProfile(
        override val requestId: Long,
        override val generation: Int,
        val change: SimProfileChange,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class InjectFault(
        override val requestId: Long,
        override val generation: Int,
        val fault: SimFault,
        /** Fault parameter; for DELAYED_RESPONSE the delay in milliseconds. */
        val parameter: Long = 0,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    data class ClearFault(
        override val requestId: Long,
        override val generation: Int,
        val fault: SimFault? = null,
        override val responseDelayMs: Long = 0,
    ) : SimCommand

    /** Diagnostic ping that produces an unsolicited state event (duplicates testable). */
    data class EmitState(
        override val requestId: Long,
        override val generation: Int,
        override val responseDelayMs: Long = 0,
    ) : SimCommand
}

/** Events emitted by the simulator engine. */
sealed interface SimEvent {
    val requestId: Long
    val generation: Int

    data class Connected(
        override val requestId: Long,
        override val generation: Int,
        val identity: SimIdentity,
    ) : SimEvent

    data class Disconnected(
        override val requestId: Long,
        override val generation: Int,
        val reason: SimDisconnectReason,
    ) : SimEvent

    data class IdentityRead(
        override val requestId: Long,
        override val generation: Int,
        val identity: SimIdentity,
    ) : SimEvent

    data class IdentityChanged(
        override val requestId: Long,
        override val generation: Int,
        val identity: SimIdentity,
    ) : SimEvent

    data class StateRead(
        override val requestId: Long,
        override val generation: Int,
        val state: SimDeviceState?,
        val identity: SimIdentity,
        val error: SimError?,
    ) : SimEvent

    data class WriteResult(
        override val requestId: Long,
        override val generation: Int,
        val success: Boolean,
        val error: SimError?,
    ) : SimEvent

    /** Unsolicited state push (write echo, external change, diagnostic ping). */
    data class StateChanged(
        override val requestId: Long,
        override val generation: Int,
        val state: SimDeviceState,
    ) : SimEvent

    data class FaultInjected(
        override val requestId: Long,
        override val generation: Int,
        val fault: SimFault,
        val active: Boolean,
    ) : SimEvent
}

/** One decoded protocol frame. */
sealed interface SimFrame {
    data class CommandFrame(val command: SimCommand) : SimFrame
    data class EventFrame(val event: SimEvent) : SimFrame
}

/**
 * Newline-delimited, pipe-separated protocol codec.
 *
 * The codec exists so the simulator protocol can be exercised as a real
 * round-trip (including fragmented frames) without any Android or transport
 * dependency. String values are percent-escaped; all other values are enum
 * names or numbers.
 */
object SimProtocol {
    const val FORMAT_VERSION = 1
    private const val NULL = "-"

    fun encode(command: SimCommand): String {
        val b = StringBuilder("C|")
        when (command) {
            is SimCommand.Connect -> b.append("CONNECT|")
            is SimCommand.Disconnect -> b.append("DISCONNECT|")
            is SimCommand.SetGeneration -> b.append("SETGEN|")
            is SimCommand.Identify -> b.append("IDENTIFY|")
            is SimCommand.ReadState -> b.append("READ|")
            is SimCommand.WriteProfile -> b.append("WRITE|")
            is SimCommand.InjectFault -> b.append("FAULT|")
            is SimCommand.ClearFault -> b.append("CLEARFAULT|")
            is SimCommand.EmitState -> b.append("EMIT|")
        }
        b.append(command.requestId).append('|').append(command.generation)
            .append('|').append(command.responseDelayMs)
        when (command) {
            is SimCommand.Connect,
            is SimCommand.Disconnect,
            is SimCommand.SetGeneration,
            is SimCommand.Identify,
            is SimCommand.ReadState,
            is SimCommand.EmitState -> Unit
            is SimCommand.WriteProfile -> {
                val c = command.change
                b.append('|').append(c.mode?.name ?: NULL)
                b.append('|').append(c.attenuation?.toString() ?: NULL)
                if (c.eq == null) {
                    b.append("|0|0|0|0")
                } else {
                    b.append("|1|").append(c.eq.bass).append('|').append(c.eq.mid)
                        .append('|').append(c.eq.treble)
                }
            }
            is SimCommand.InjectFault ->
                b.append('|').append(command.fault.name).append('|').append(command.parameter)
            is SimCommand.ClearFault ->
                b.append('|').append(command.fault?.name ?: "*")
        }
        return b.toString()
    }

    fun decodeCommand(line: String): SimCommand {
        val p = line.split('|')
        require(p.size >= 5 && p[0] == "C") { "not a command frame: $line" }
        val type = p[1]
        val requestId = p[2].toLong()
        val generation = p[3].toInt()
        val delay = p[4].toLong()
        return when (type) {
            "CONNECT" -> SimCommand.Connect(requestId, generation, delay)
            "DISCONNECT" -> SimCommand.Disconnect(requestId, generation, delay)
            "SETGEN" -> SimCommand.SetGeneration(requestId, generation, delay)
            "IDENTIFY" -> SimCommand.Identify(requestId, generation, delay)
            "READ" -> SimCommand.ReadState(requestId, generation, delay)
            "EMIT" -> SimCommand.EmitState(requestId, generation, delay)
            "WRITE" -> {
                require(p.size == 11) { "bad WRITE frame: $line" }
                val mode = if (p[5] == NULL) null else SimMode.valueOf(p[5])
                val attenuation = if (p[6] == NULL) null else p[6].toInt()
                val eq = if (p[7] == "1") {
                    SimEqState(p[8].toInt(), p[9].toInt(), p[10].toInt())
                } else {
                    null
                }
                SimCommand.WriteProfile(
                    requestId,
                    generation,
                    SimProfileChange(mode, attenuation, eq),
                    delay,
                )
            }
            "FAULT" -> {
                require(p.size == 7) { "bad FAULT frame: $line" }
                SimCommand.InjectFault(
                    requestId,
                    generation,
                    SimFault.valueOf(p[5]),
                    p[6].toLong(),
                    delay,
                )
            }
            "CLEARFAULT" -> {
                require(p.size == 6) { "bad CLEARFAULT frame: $line" }
                SimCommand.ClearFault(
                    requestId,
                    generation,
                    if (p[5] == "*") null else SimFault.valueOf(p[5]),
                    delay,
                )
            }
            else -> throw IllegalArgumentException("unknown command $type")
        }
    }

    fun encode(event: SimEvent): String {
        val b = StringBuilder("E|")
        when (event) {
            is SimEvent.Connected -> b.append("CONNECTED|")
            is SimEvent.Disconnected -> b.append("DISCONNECTED|")
            is SimEvent.IdentityRead -> b.append("IDENTITY|")
            is SimEvent.IdentityChanged -> b.append("IDENTITY_CHANGED|")
            is SimEvent.StateRead -> b.append("READ|")
            is SimEvent.WriteResult -> b.append("WRITE|")
            is SimEvent.StateChanged -> b.append("NOTIFY|")
            is SimEvent.FaultInjected -> b.append("FAULT|")
        }
        b.append(event.requestId).append('|').append(event.generation)
        when (event) {
            is SimEvent.Connected -> appendIdentity(b, event.identity)
            is SimEvent.Disconnected -> b.append('|').append(event.reason.name)
            is SimEvent.IdentityRead -> appendIdentity(b, event.identity)
            is SimEvent.IdentityChanged -> appendIdentity(b, event.identity)
            is SimEvent.StateRead -> {
                b.append('|').append(if (event.state != null) "1" else "0")
                b.append('|').append(event.error?.code?.name ?: NULL)
                appendIdentity(b, event.identity)
                appendState(b, event.state)
            }
            is SimEvent.WriteResult -> {
                b.append('|').append(if (event.success) "1" else "0")
                b.append('|').append(event.error?.code?.name ?: NULL)
            }
            is SimEvent.StateChanged -> {
                appendIdentity(b, event.state.identity)
                appendState(b, event.state)
            }
            is SimEvent.FaultInjected ->
                b.append('|').append(event.fault.name).append('|').append(if (event.active) "1" else "0")
        }
        return b.toString()
    }

    fun decodeEvent(line: String): SimEvent {
        val p = line.split('|')
        require(p.size >= 4 && p[0] == "E") { "not an event frame: $line" }
        val type = p[1]
        val requestId = p[2].toLong()
        val generation = p[3].toInt()
        return when (type) {
            "CONNECTED" -> SimEvent.Connected(requestId, generation, decodeIdentity(p, 4))
            "DISCONNECTED" -> SimEvent.Disconnected(
                requestId,
                generation,
                SimDisconnectReason.valueOf(p[4]),
            )
            "IDENTITY" -> SimEvent.IdentityRead(requestId, generation, decodeIdentity(p, 4))
            "IDENTITY_CHANGED" ->
                SimEvent.IdentityChanged(requestId, generation, decodeIdentity(p, 4))
            "READ" -> {
                val ok = p[4] == "1"
                val error = if (p[5] == NULL) null else SimError(SimErrorCode.valueOf(p[5]))
                val identity = decodeIdentity(p, 6)
                val state = decodeState(p, 6 + IDENTITY_FIELDS, identity)
                SimEvent.StateRead(
                    requestId,
                    generation,
                    if (ok) state else null,
                    identity,
                    error,
                )
            }
            "WRITE" -> SimEvent.WriteResult(
                requestId,
                generation,
                p[4] == "1",
                if (p[5] == NULL) null else SimError(SimErrorCode.valueOf(p[5])),
            )
            "NOTIFY" -> {
                val identity = decodeIdentity(p, 4)
                SimEvent.StateChanged(
                    requestId,
                    generation,
                    decodeState(p, 4 + IDENTITY_FIELDS, identity),
                )
            }
            "FAULT" -> SimEvent.FaultInjected(
                requestId,
                generation,
                SimFault.valueOf(p[4]),
                p[5] == "1",
            )
            else -> throw IllegalArgumentException("unknown event $type")
        }
    }

    fun encodeFrame(frame: SimFrame): String = when (frame) {
        is SimFrame.CommandFrame -> encode(frame.command) + "\n"
        is SimFrame.EventFrame -> encode(frame.event) + "\n"
    }

    fun decodeFrame(line: String): SimFrame {
        val clean = line.removeSuffix("\r")
        return when {
            clean.startsWith("C|") -> SimFrame.CommandFrame(decodeCommand(clean))
            clean.startsWith("E|") -> SimFrame.EventFrame(decodeEvent(clean))
            else -> throw IllegalArgumentException("unknown frame: $line")
        }
    }

    private const val IDENTITY_FIELDS = 8

    private fun appendIdentity(b: StringBuilder, identity: SimIdentity) {
        b.append('|').append(escape(identity.deviceId))
        b.append('|').append(escape(identity.manufacturer))
        b.append('|').append(escape(identity.model))
        b.append('|').append(escape(identity.firmware))
        b.append('|').append(if (identity.supported) "1" else "0")
        b.append('|').append(if (identity.capabilities.awarenessControl) "1" else "0")
        b.append('|').append(if (identity.capabilities.eqControl) "1" else "0")
        b.append('|').append(if (identity.capabilities.mediaVolumeFixed) "1" else "0")
    }

    private fun decodeIdentity(p: List<String>, start: Int): SimIdentity = SimIdentity(
        deviceId = unescape(p[start]),
        manufacturer = unescape(p[start + 1]),
        model = unescape(p[start + 2]),
        firmware = unescape(p[start + 3]),
        supported = p[start + 4] == "1",
        capabilities = SimCapabilities(
            awarenessControl = p[start + 5] == "1",
            eqControl = p[start + 6] == "1",
            mediaVolumeFixed = p[start + 7] == "1",
        ),
    )

    private fun appendState(b: StringBuilder, state: SimDeviceState?) {
        if (state == null) {
            b.append("|MUSIC|-|0|0|0|0")
            return
        }
        b.append('|').append(state.mode.name)
        b.append('|').append(state.attenuation?.toString() ?: NULL)
        b.append('|').append(state.eq.bass)
        b.append('|').append(state.eq.mid)
        b.append('|').append(state.eq.treble)
        b.append('|').append(state.mediaVolume)
    }

    private fun decodeState(p: List<String>, start: Int, identity: SimIdentity): SimDeviceState {
        val mode = SimMode.valueOf(p[start])
        val attenuation = if (p[start + 1] == NULL) null else p[start + 1].toInt()
        return SimDeviceState(
            identity = identity,
            mode = mode,
            attenuation = attenuation,
            eq = SimEqState(p[start + 2].toInt(), p[start + 3].toInt(), p[start + 4].toInt()),
            mediaVolume = p[start + 5].toInt(),
        )
    }

    private fun escape(value: String): String =
        value.replace("%", "%25").replace("|", "%7C").replace("\r", "%0D").replace("\n", "%0A")

    private fun unescape(value: String): String {
        if (!value.contains('%')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '%' && i + 2 < value.length) {
                when (val code = value.substring(i + 1, i + 3)) {
                    "25" -> out.append('%')
                    "7C" -> out.append('|')
                    "0D" -> out.append('\r')
                    "0A" -> out.append('\n')
                    else -> out.append('%').append(code)
                }
                i += 3
            } else {
                out.append(value[i])
                i++
            }
        }
        return out.toString()
    }
}

/**
 * Reassembles newline-delimited protocol frames from arbitrary fragments.
 * A fragment may contain a partial frame, several frames, or both.
 */
class SimFrameDecoder {
    private val pending = StringBuilder()

    fun accept(fragment: String): List<SimFrame> {
        pending.append(fragment)
        val frames = mutableListOf<SimFrame>()
        while (true) {
            val newline = pending.indexOf("\n")
            if (newline < 0) break
            val line = pending.substring(0, newline)
            pending.delete(0, newline + 1)
            if (line.isNotEmpty()) frames += SimProtocol.decodeFrame(line)
        }
        return frames
    }
}