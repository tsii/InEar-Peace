package de.klangraum.sued.sim

import de.klangraum.sued.app.SimFault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimProtocolTest {

    private val identity = SimIdentity(
        deviceId = "sim-headphone",
        manufacturer = "Klangraum",
        model = "KS-SIM-HEADPHONE",
        firmware = "1.2.0-sim",
        supported = true,
        capabilities = SimCapabilities(
            awarenessControl = true,
            eqControl = true,
            mediaVolumeFixed = true,
        ),
    )

    @Test
    fun `command wire format is stable and round-trips`() {
        val read = SimCommand.ReadState(requestId = 7, generation = 3, responseDelayMs = 25)
        assertEquals("C|READ|7|3|25", SimProtocol.encode(read))
        assertEquals(read, SimProtocol.decodeCommand("C|READ|7|3|25"))

        val write = SimCommand.WriteProfile(
            requestId = 8,
            generation = 3,
            change = SimProfileChange(
                mode = SimMode.AWARENESS,
                attenuation = 6,
                eq = SimEqState(-2, 2, 1),
            ),
        )
        assertEquals("C|WRITE|8|3|0|AWARENESS|6|1|-2|2|1", SimProtocol.encode(write))
        assertEquals(write, SimProtocol.decodeCommand("C|WRITE|8|3|0|AWARENESS|6|1|-2|2|1"))

        val empty = SimCommand.WriteProfile(9, 3, SimProfileChange())
        assertEquals("C|WRITE|9|3|0|-|-|0|0|0|0", SimProtocol.encode(empty))
        assertEquals(empty, SimProtocol.decodeCommand("C|WRITE|9|3|0|-|-|0|0|0|0"))

        val fault = SimCommand.InjectFault(4, 2, SimFault.DELAYED_RESPONSE, 250)
        assertEquals("C|FAULT|4|2|0|DELAYED_RESPONSE|250", SimProtocol.encode(fault))
        assertEquals(fault, SimProtocol.decodeCommand("C|FAULT|4|2|0|DELAYED_RESPONSE|250"))

        val commands = listOf(
            SimCommand.Connect(1, 0),
            SimCommand.Disconnect(2, 1),
            SimCommand.SetGeneration(3, 2),
            SimCommand.Identify(4, 2),
            SimCommand.ReadState(5, 2, 10),
            SimCommand.WriteProfile(6, 2, SimProfileChange(SimMode.MUSIC, null, SimEqState.PERSONAL)),
            SimCommand.InjectFault(7, 2, SimFault.FAILED_RESTORE),
            SimCommand.ClearFault(8, 2, SimFault.NO_EQ),
            SimCommand.ClearFault(9, 2, null),
            SimCommand.EmitState(10, 2, 5),
        )
        commands.forEach { command ->
            assertEquals(command, SimProtocol.decodeCommand(SimProtocol.encode(command)))
        }
    }

    @Test
    fun `event wire format is stable and round-trips`() {
        val connected = SimEvent.Connected(1, 0, identity)
        val connectedWire =
            "E|CONNECTED|1|0|sim-headphone|Klangraum|KS-SIM-HEADPHONE|1.2.0-sim|1|1|1|1"
        assertEquals(connectedWire, SimProtocol.encode(connected))
        assertEquals(connected, SimProtocol.decodeEvent(connectedWire))

        val writeOk = SimEvent.WriteResult(9, 2, success = true, error = null)
        assertEquals("E|WRITE|9|2|1|-", SimProtocol.encode(writeOk))
        assertEquals(writeOk, SimProtocol.decodeEvent("E|WRITE|9|2|1|-"))

        val writeFailed = SimEvent.WriteResult(
            9,
            2,
            success = false,
            error = SimError(SimErrorCode.WRITE_REJECTED),
        )
        assertEquals("E|WRITE|9|2|0|WRITE_REJECTED", SimProtocol.encode(writeFailed))
        assertEquals(writeFailed, SimProtocol.decodeEvent("E|WRITE|9|2|0|WRITE_REJECTED"))

        val state = SimDeviceState(
            identity = identity,
            mode = SimMode.AWARENESS,
            attenuation = 6,
            eq = SimEqState(-2, 2, 1),
            mediaVolume = 7,
        )
        val notify = SimEvent.StateChanged(0, 4, state)
        val notifyWire =
            "E|NOTIFY|0|4|sim-headphone|Klangraum|KS-SIM-HEADPHONE|1.2.0-sim|1|1|1|1|" +
                "AWARENESS|6|-2|2|1|7"
        assertEquals(notifyWire, SimProtocol.encode(notify))
        assertEquals(notify, SimProtocol.decodeEvent(notifyWire))

        val readOk = SimEvent.StateRead(3, 1, state.copy(mode = SimMode.MUSIC, attenuation = null,
            eq = SimEqState.PERSONAL), identity, null)
        val readWire =
            "E|READ|3|1|1|-|sim-headphone|Klangraum|KS-SIM-HEADPHONE|1.2.0-sim|1|1|1|1|" +
                "MUSIC|-|1|0|-1|7"
        assertEquals(readWire, SimProtocol.encode(readOk))
        assertEquals(readOk, SimProtocol.decodeEvent(readWire))

        val events = listOf(
            SimEvent.Disconnected(2, 1, SimDisconnectReason.FAULT_INJECTED),
            SimEvent.IdentityRead(1, 0, identity),
            SimEvent.IdentityChanged(1, 0, identity.copy(supported = false)),
            SimEvent.StateRead(
                4,
                1,
                state = null,
                identity = identity.copy(supported = false),
                error = SimError(SimErrorCode.WRONG_MODEL),
            ),
            SimEvent.FaultInjected(5, 1, SimFault.NO_EQ, active = true),
            notify,
        )
        events.forEach { event ->
            assertEquals(event, SimProtocol.decodeEvent(SimProtocol.encode(event)))
        }
    }

    @Test
    fun `fragmented frames are reassembled across arbitrary boundaries`() {
        val decoder = SimFrameDecoder()
        assertEquals(emptyList<SimFrame>(), decoder.accept("E|WR"))
        assertEquals(emptyList<SimFrame>(), decoder.accept("ITE|9|2|1|-"))
        assertEquals(
            listOf(
                SimFrame.EventFrame(
                    SimEvent.WriteResult(9, 2, success = true, error = null),
                ),
            ),
            decoder.accept("\n"),
        )

        val two = decoder.accept(
            "E|WRITE|1|1|1|-\nE|DISCONNECTED|2|1|LOCAL_REQUEST\n",
        )
        assertEquals(
            listOf(
                SimFrame.EventFrame(SimEvent.WriteResult(1, 1, true, null)),
                SimFrame.EventFrame(
                    SimEvent.Disconnected(2, 1, SimDisconnectReason.LOCAL_REQUEST),
                ),
            ),
            two,
        )
    }

    @Test
    fun `delayed responses fire only when the injectable clock advances`() {
        val clock = ManualSimClock()
        val engine = SimEngine(InMemorySimSettingsStore(), clock)
        val events = mutableListOf<SimEvent>()
        engine.eventSink = { events += it }

        engine.execute(SimCommand.ReadState(requestId = 11, generation = 0, responseDelayMs = 50))
        assertTrue(events.isEmpty())
        clock.advanceBy(49)
        assertTrue(events.isEmpty())
        clock.advanceBy(1)
        assertEquals(1, events.size)
        assertEquals(11L, events.single().requestId)
    }

    @Test
    fun `duplicate state events are emitted as separate protocol events`() {
        val engine = SimEngine(InMemorySimSettingsStore(), ManualSimClock())
        val events = mutableListOf<SimEvent>()
        engine.eventSink = { events += it }
        engine.execute(SimCommand.Connect(1, 0))
        engine.execute(SimCommand.EmitState(2, 0))
        engine.execute(SimCommand.EmitState(3, 0))

        val pushes = events.filterIsInstance<SimEvent.StateChanged>()
        assertEquals(2, pushes.size)
        assertEquals(pushes[0].state, pushes[1].state)
    }
}