package de.klangraum.sued.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Real BLE/GATT byte channel for the Bose BMAP service (r01 §1–§4).
 *
 * - service `0000febe-0000-1000-8000-00805f9b34fb`;
 * - secure RWN characteristic `c65b8f2f-…` first, unsecure
 *   `d417c028-…` as fallback (r01 §1; GattTransport.kt:L344-346);
 * - `connectGatt(..., TRANSPORT_LE)` because the stack may otherwise pick
 *   BR/EDR (r01 §3; GattTransport.kt:L322);
 * - CCCD `00002902-…` enable, MTU 247 request (refusal is non-fatal);
 * - writes use WRITE_TYPE_DEFAULT and wait for the GATT ack, 5 s timeout
 *   (r01 §1; GattTransport.kt:L37-44);
 * - 3 connect rounds with 1.2 s delay on the post-teardown status-133 flake
 *   (r01 §4; GattTransport.kt:L299-315);
 * - keep-alive is a GET [0.1] every 20 s; it reads and changes nothing
 *   (r01 §4; DeviceRepository.kt:L70,L370-396);
 * - close disconnects before closing (r01 §4; GattTransport.close()).
 *
 * The caller holds BLUETOOTH_CONNECT; bonded devices only. No hidden APIs.
 */
@SuppressLint("MissingPermission")
class BluetoothGattChannel(
    context: Context,
    private val address: String,
    private val timing: BmapTiming = BmapTiming(),
) : ByteChannel {

    private val appContext = context.applicationContext

    private val callbackLock = Object()
    private val writeLock = ReentrantLock()
    private val reassemblerLock = Any()
    private val reassembler = BleReassembler()

    @Volatile
    private var listener: ByteChannel.Listener? = null

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var characteristic: BluetoothGattCharacteristic? = null

    @Volatile
    private var mtu: Int = 23

    @Volatile
    private var connected: Boolean = false

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var keepalive: ScheduledExecutorService? = null

    // Callback-thread state, guarded by callbackLock.
    private var connectionState = CONNECTION_IDLE
    private var lastGattStatus = -1
    private var servicesState = STEP_IDLE
    private var mtuState = STEP_IDLE
    private var descriptorState = STEP_IDLE
    private var writeState = STEP_IDLE
    private var writeStatus = -1
    private var pendingMtu = 23

    override val isConnected: Boolean
        get() = connected && !closed

    override fun setListener(listener: ByteChannel.Listener?) {
        this.listener = listener
    }

    override fun connect() {
        if (isConnected) return
        closed = false
        val manager = appContext.getSystemService(BluetoothManager::class.java)
            ?: throw IOException("BluetoothManager unavailable")
        val adapter = manager.adapter ?: throw IOException("No Bluetooth adapter")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (error: IllegalArgumentException) {
            throw IOException("Invalid Bluetooth address", error)
        }
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            // r01 §3: unbonded links answer almost everything with error 20.
            throw IOException("Device is not bonded; refusing an insecure BMAP channel")
        }

        var lastError: Exception? = null
        repeat(timing.connectRounds.coerceAtLeast(1)) { round ->
            if (round > 0) {
                try {
                    Thread.sleep(timing.connectRetryDelayMs)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Interrupted during connect retry", interrupted)
                }
            }
            try {
                connectRound(device)
                return
            } catch (error: Exception) {
                lastError = error
                closeGatt()
            }
        }
        throw IOException(
            "LE connect to $address failed after ${timing.connectRounds} rounds: " +
                (lastError?.message ?: "unknown"),
            lastError,
        )
    }

    private fun connectRound(device: BluetoothDevice) {
        synchronized(callbackLock) {
            connectionState = CONNECTION_CONNECTING
            servicesState = STEP_IDLE
            mtuState = STEP_IDLE
            descriptorState = STEP_IDLE
            writeState = STEP_IDLE
            lastGattStatus = -1
        }
        reassembler.reset()

        val newGatt = device.connectGatt(
            appContext,
            false,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
        ) ?: throw IOException("connectGatt() returned null")
        gatt = newGatt

        val connectedOk = waitFor(timing.connectTimeoutMs) {
            connectionState != CONNECTION_CONNECTING
        }
        if (!connectedOk || connectionState != CONNECTION_CONNECTED) {
            throw IOException("LE connect failed (status=$lastGattStatus)")
        }

        // MTU first (GattTransport.kt:L327-331). A refusal is not fatal.
        synchronized(callbackLock) { mtuState = STEP_WAITING }
        if (newGatt.requestMtu(timing.requestedMtu)) {
            val mtuOk = waitFor(timing.setupTimeoutMs) { mtuState != STEP_WAITING }
            mtu = if (mtuOk && mtuState == STEP_OK) pendingMtu.coerceAtLeast(23) else 23
        } else {
            mtu = 23
        }

        synchronized(callbackLock) { servicesState = STEP_WAITING }
        if (!newGatt.discoverServices()) {
            throw IOException("discoverServices() rejected")
        }
        val discovered = waitFor(timing.setupTimeoutMs) { servicesState != STEP_WAITING }
        if (!discovered || servicesState != STEP_OK) {
            throw IOException("GATT service discovery failed (status=$lastGattStatus)")
        }

        val service = newGatt.getService(BMAP_GATT_SERVICE)
            ?: throw IOException("Device exposes no BMAP GATT service")
        // Secure first: the unsecure characteristic answers only [0.1],
        // [0.2] and [4.14] without an encrypted link (r01 §1/§3).
        val selected = service.getCharacteristic(BMAP_RWN_SECURE)
            ?: service.getCharacteristic(BMAP_RWN_UNSECURE)
            ?: throw IOException("No BMAP RWN characteristic on the service")
        characteristic = selected

        if (!newGatt.setCharacteristicNotification(selected, true)) {
            throw IOException("Could not enable characteristic notifications")
        }
        selected.getDescriptor(CCCD)?.let { cccd ->
            synchronized(callbackLock) { descriptorState = STEP_WAITING }
            writeCccd(newGatt, cccd)
            val written = waitFor(timing.setupTimeoutMs) { descriptorState != STEP_WAITING }
            if (!written || descriptorState != STEP_OK) {
                throw IOException("CCCD write failed (status=$lastGattStatus)")
            }
        }

        connected = true
        closed = false
        startKeepalive()
    }

    override fun send(bytes: ByteArray) {
        val gattNow = gatt ?: throw IOException("GATT is not connected")
        val characteristicNow = characteristic ?: throw IOException("GATT characteristic missing")
        if (!isConnected) throw IOException("GATT is not connected")
        val segments = BleSegmentation.segment(bytes, mtu)
        writeLock.withLock {
            for (segment in segments) {
                writeSegment(gattNow, characteristicNow, segment)
            }
        }
    }

    private fun writeSegment(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        segment: ByteArray,
    ) {
        synchronized(callbackLock) {
            writeState = STEP_WAITING
            writeStatus = -1
        }
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(
                characteristic,
                segment,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                characteristic.value = segment
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                gatt.writeCharacteristic(characteristic)
            }
        }
        if (!started) throw IOException("writeCharacteristic() rejected")
        val completed = waitFor(timing.writeTimeoutMs) { writeState != STEP_WAITING }
        if (!completed) throw IOException("GATT write timed out after ${timing.writeTimeoutMs} ms")
        if (writeState != STEP_OK) {
            throw IOException("GATT write failed (status=$writeStatus)")
        }
    }

    override fun close() {
        closed = true
        connected = false
        keepalive?.shutdownNow()
        keepalive = null
        closeGatt()
        reassembler.reset()
    }

    private fun closeGatt() {
        val current = gatt
        gatt = null
        characteristic = null
        if (current != null) {
            try {
                current.disconnect()
            } catch (_: Throwable) {
            }
            try {
                current.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun startKeepalive() {
        keepalive?.shutdownNow()
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "bmap-gatt-keepalive").apply { isDaemon = true }
        }
        keepalive = executor
        // GET [0.1] only: reads the protocol version, changes no device state
        // (r01 §4; DeviceRepository.kt:L385-396).
        val keepaliveMessage = BmapRequests.get(BmapAddresses.VERSION).encode()
        executor.scheduleWithFixedDelay(
            {
                if (!isConnected) return@scheduleWithFixedDelay
                try {
                    val gattNow = gatt ?: return@scheduleWithFixedDelay
                    val characteristicNow = characteristic ?: return@scheduleWithFixedDelay
                    val segments = BleSegmentation.segment(keepaliveMessage, mtu)
                    writeLock.withLock {
                        for (segment in segments) {
                            writeSegment(gattNow, characteristicNow, segment)
                        }
                    }
                } catch (error: Exception) {
                    if (isConnected && !closed) {
                        listener?.onDisconnected(
                            "keepalive failed: ${error.message ?: "write error"}",
                        )
                    }
                }
            },
            timing.keepaliveIntervalMs,
            timing.keepaliveIntervalMs,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun writeCccd(gatt: BluetoothGatt, cccd: BluetoothGattDescriptor) {
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (gatt.writeDescriptor(cccd, value) != BluetoothGatt.GATT_SUCCESS) {
                throw IOException("writeDescriptor() rejected")
            }
        } else {
            @Suppress("DEPRECATION")
            run {
                cccd.value = value
                if (!gatt.writeDescriptor(cccd)) {
                    throw IOException("writeDescriptor() rejected")
                }
            }
        }
    }

    private inline fun waitFor(timeoutMs: Long, crossinline predicate: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        synchronized(callbackLock) {
            while (!predicate()) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) return false
                val millis = remaining / 1_000_000L
                val nanos = (remaining % 1_000_000L).toInt()
                try {
                    callbackLock.wait(millis, nanos)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return true
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(
            gatt: BluetoothGatt,
            status: Int,
            newState: Int,
        ) {
            val wasConnected = connected
            synchronized(callbackLock) {
                lastGattStatus = status
                connectionState = if (
                    status == BluetoothGatt.GATT_SUCCESS &&
                    newState == BluetoothProfile.STATE_CONNECTED
                ) {
                    CONNECTION_CONNECTED
                } else {
                    CONNECTION_FAILED
                }
                callbackLock.notifyAll()
            }
            if (newState == BluetoothProfile.STATE_DISCONNECTED && wasConnected) {
                connected = false
                keepalive?.shutdownNow()
                keepalive = null
                try {
                    gatt.close()
                } catch (_: Throwable) {
                }
                if (this@BluetoothGattChannel.gatt === gatt) {
                    this@BluetoothGattChannel.gatt = null
                    characteristic = null
                }
                listener?.onDisconnected("GATT disconnected (status=$status)")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            synchronized(callbackLock) {
                lastGattStatus = status
                servicesState = if (status == BluetoothGatt.GATT_SUCCESS) STEP_OK else STEP_FAILED
                callbackLock.notifyAll()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            synchronized(callbackLock) {
                lastGattStatus = status
                pendingMtu = mtu
                mtuState = if (status == BluetoothGatt.GATT_SUCCESS) STEP_OK else STEP_FAILED
                callbackLock.notifyAll()
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            synchronized(callbackLock) {
                lastGattStatus = status
                descriptorState = if (status == BluetoothGatt.GATT_SUCCESS) STEP_OK else STEP_FAILED
                callbackLock.notifyAll()
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            synchronized(callbackLock) {
                writeStatus = status
                writeState = if (status == BluetoothGatt.GATT_SUCCESS) STEP_OK else STEP_FAILED
                callbackLock.notifyAll()
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotification(value)
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                handleNotification(value)
            }
        }
    }

    private fun handleNotification(value: ByteArray) {
        val message = synchronized(reassemblerLock) { reassembler.accept(value) } ?: return
        listener?.onBytes(message)
    }

    companion object {
        private const val CONNECTION_IDLE = 0
        private const val CONNECTION_CONNECTING = 1
        private const val CONNECTION_CONNECTED = 2
        private const val CONNECTION_FAILED = 3

        private const val STEP_IDLE = 0
        private const val STEP_WAITING = 1
        private const val STEP_OK = 2
        private const val STEP_FAILED = 3

        /** r01 §1, GattTransport.kt:L29-33 / PROTOCOL.md:L592-608. */
        val BMAP_GATT_SERVICE: UUID =
            UUID.fromString("0000febe-0000-1000-8000-00805f9b34fb")
        val BMAP_RWN_SECURE: UUID =
            UUID.fromString("c65b8f2f-aee2-4c89-b758-bc4892d6f2d8")
        val BMAP_RWN_UNSECURE: UUID =
            UUID.fromString("d417c028-9818-4354-99d1-2ac09d074591")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}