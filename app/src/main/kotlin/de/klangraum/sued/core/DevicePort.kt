package de.klangraum.sued.core

/**
 * Minimal transport-agnostic port to the earbuds. The later BMAP/BLE adapter
 * implements this interface; the core controller only ever talks to it.
 *
 * Contract:
 *  - every connection/session requests a fresh generation via [createGeneration];
 *    every request is answered through [Callback] carrying that generation;
 *  - responses for unknown or already-completed request ids, and responses from
 *    old generations, are ignored by the controller;
 *  - [requestWrite] carries per-field granularity (mode, attenuation, EQ bands
 *    separately), so mode/attenuation and EQ restores are separable;
 *  - write results are reported exactly once through [Callback.onWriteResult]
 *    (success or failure); the controller confirms every write by reading back.
 */
interface DevicePort {

    fun setCallback(callback: Callback)

    /** Establish (or re-establish) a connection; must trigger [Callback.onConnected]. */
    fun connect()

    /** Drop the connection; must trigger [Callback.onDisconnected]. */
    fun disconnect()

    /** Fresh session generation id for the current connection. */
    fun createGeneration(): Int

    /** Read the current device profile; answer via [Callback.onReadResult]. */
    fun requestRead(requestId: Long, generation: Int)

    /** Write one logical profile change; answer via [Callback.onWriteResult]. */
    fun requestWrite(requestId: Long, generation: Int, change: ProfileChange)

    interface Callback {
        /** Connection established to [deviceId]. */
        fun onConnected(deviceId: String)

        /** Connection lost (DOWN). */
        fun onDisconnected()

        /**
         * Answer to a read. [reading] is null if the read failed (device did not
         * answer); the controller keeps its previous confirmed state then.
         */
        fun onReadResult(requestId: Long, generation: Int, reading: DeviceReading?)

        /** Confirmation of a write attempt (success or failure). */
        fun onWriteResult(requestId: Long, generation: Int, change: ProfileChange, success: Boolean)

        /**
         * Unsolicited state push (duplicate notifications, external changes,
         * late landings of transmitted writes). [deviceId] lets the controller
         * filter unrelated devices; [generation] lets it filter stale pushes.
         */
        fun onNotification(generation: Int, deviceId: String, reading: DeviceReading)
    }
}
