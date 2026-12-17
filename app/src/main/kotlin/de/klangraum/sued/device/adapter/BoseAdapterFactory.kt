package de.klangraum.sued.device.adapter

import android.content.Context
import de.klangraum.sued.device.DevicePortResult
import de.klangraum.sued.device.DevicePortSource
import de.klangraum.sued.device.DeviceTarget
import de.klangraum.sued.device.TargetSupport
import de.klangraum.sued.transport.BmapTiming
import de.klangraum.sued.transport.BluetoothGattChannel
import de.klangraum.sued.transport.ByteChannel

/**
 * WS5b integration seam for the live transport (docs/APP-CONTRACT.md).
 *
 * WS5b installs one instance on `SessionBus.devicePortSource`:
 *
 * ```
 * SessionBus.getInstance(context).devicePortSource =
 *     BoseAdapterFactory(context.applicationContext)
 * ```
 *
 * [portFor] performs the harmless identity/status probe before returning
 * [DevicePortResult.Success]; the probe leaves the channel open and the
 * subsequent [BoseAdapter.connect] reuses it. A wrong model, missing identity
 * or an insecure/unbonded channel returns [DevicePortResult.Unsupported] and
 * closes the channel without writing anything. Transport failures return
 * [DevicePortResult.Unavailable].
 *
 * The primary constructor is pure Kotlin and takes a channel factory, so JVM
 * tests can supply a byte-level test channel; the [Context] constructor is the
 * production binding.
 */
class BoseAdapterFactory(
    private val channelFactory: (DeviceTarget) -> ByteChannel,
    private val timing: BmapTiming = BmapTiming(),
    private val identityPolicy: IdentityPolicy = IdentityPolicy(),
) : DevicePortSource {

    constructor(
        context: Context,
        timing: BmapTiming = BmapTiming(),
        identityPolicy: IdentityPolicy = IdentityPolicy(),
    ) : this(
        channelFactory = { target ->
            BluetoothGattChannel(context.applicationContext, target.address, timing)
        },
        timing = timing,
        identityPolicy = identityPolicy,
    )

    override fun portFor(target: DeviceTarget): DevicePortResult {
        if (target.support == TargetSupport.UNSUPPORTED) {
            return DevicePortResult.Unsupported(
                target.supportCause ?: "Unsupported device model",
            )
        }
        val adapter = BoseAdapter(
            deviceId = target.id,
            channel = channelFactory(target),
            timing = timing,
            identityPolicy = identityPolicy,
        )
        return when (val result = adapter.probe()) {
            is ProbeResult.Success -> DevicePortResult.Success(
                port = adapter,
                capabilities = result.capabilities,
            )
            is ProbeResult.Unsupported -> {
                adapter.close()
                DevicePortResult.Unsupported(result.cause)
            }
            is ProbeResult.Unavailable -> {
                adapter.close()
                DevicePortResult.Unavailable(result.cause)
            }
        }
    }
}