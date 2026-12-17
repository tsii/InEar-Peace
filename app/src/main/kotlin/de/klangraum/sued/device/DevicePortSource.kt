package de.klangraum.sued.device

import de.klangraum.sued.app.DeviceCapabilities
import de.klangraum.sued.core.DevicePort

/** Result of asking the transport layer for a port to [DeviceTarget]. */
sealed interface DevicePortResult {
    /** A real port. [capabilities] must come from the harmless identity/status query. */
    data class Success(
        val port: DevicePort,
        val capabilities: DeviceCapabilities = DeviceCapabilities(),
    ) : DevicePortResult

    /** No transport available; [cause] is concrete and safe for diagnostics. */
    data class Unavailable(val cause: String) : DevicePortResult

    /** Transport identified the target as the wrong model / insufficient identity. */
    data class Unsupported(val cause: String) : DevicePortResult
}

/**
 * WS5b integration seam for WS4.
 *
 * WS4 supplies the real BMAP/BLE implementation as another [DevicePort] through
 * this interface. Until then, [UnavailableDevicePortSource] is the production
 * binding: requestConnect surfaces its concrete cause instead of faking success.
 */
fun interface DevicePortSource {
    fun portFor(target: DeviceTarget): DevicePortResult
}

/** Honest default binding: no real transport is installed yet. */
class UnavailableDevicePortSource : DevicePortSource {
    override fun portFor(target: DeviceTarget): DevicePortResult =
        DevicePortResult.Unavailable(
            "No device transport adapter is installed (WS4)",
        )
}