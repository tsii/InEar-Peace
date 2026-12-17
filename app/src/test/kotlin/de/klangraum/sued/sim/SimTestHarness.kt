package de.klangraum.sued.sim

import de.klangraum.sued.core.DevicePort
import de.klangraum.sued.core.DeviceReading
import de.klangraum.sued.core.ProfileChange

/** Records every callback so tests can observe the port, not engine internals. */
class RecordingCallback : DevicePort.Callback {
    data class ReadAnswer(val requestId: Long, val generation: Int, val reading: DeviceReading?)
    data class WriteAnswer(
        val requestId: Long,
        val generation: Int,
        val change: ProfileChange,
        val success: Boolean,
    )
    data class Push(
        val generation: Int,
        val deviceId: String,
        val reading: DeviceReading,
    )

    val connected = mutableListOf<String>()
    var disconnectedCount = 0
        private set
    val reads = mutableListOf<ReadAnswer>()
    val writes = mutableListOf<WriteAnswer>()
    val notifications = mutableListOf<Push>()

    override fun onConnected(deviceId: String) {
        connected += deviceId
    }

    override fun onDisconnected() {
        disconnectedCount++
    }

    override fun onReadResult(requestId: Long, generation: Int, reading: DeviceReading?) {
        reads += ReadAnswer(requestId, generation, reading)
    }

    override fun onWriteResult(
        requestId: Long,
        generation: Int,
        change: ProfileChange,
        success: Boolean,
    ) {
        writes += WriteAnswer(requestId, generation, change, success)
    }

    override fun onNotification(generation: Int, deviceId: String, reading: DeviceReading) {
        notifications += Push(generation, deviceId, reading)
    }
}

/** Fresh engine + port + callback with a virtual clock and in-memory store. */
class SimHarness {
    val clock = ManualSimClock()
    val store = InMemorySimSettingsStore()
    val engine = SimEngine(store, clock)
    val port = SimPort(engine)
    val callback = RecordingCallback()

    init {
        port.setCallback(callback)
    }

    /** Connects and binds a fresh generation, mirroring the core controller. */
    fun connect(): Int {
        port.connect()
        return port.createGeneration()
    }
}