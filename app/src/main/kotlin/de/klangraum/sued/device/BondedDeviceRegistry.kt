package de.klangraum.sued.device

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.security.MessageDigest

/** Identity/model classification derived from bonded-device metadata only. */
enum class DeviceModel {
    QC_ULTRA_EARBUDS_2,
    OTHER_BOSE,
    UNKNOWN,
}

enum class TargetSupport {
    /** Identity is sufficient to attempt a connection (model may still be verified by WS4). */
    SUPPORTED,

    /** Wrong model or insufficient identity: no setting changes may be issued. */
    UNSUPPORTED,
}

/**
 * A bonded device target. [address] is kept in memory only for the transport;
 * persistence uses [identityHash]. [label] is for on-screen display only and
 * must never be written to diagnostics.
 */
data class DeviceTarget(
    val address: String,
    val displayName: String,
    val alias: String?,
    val identityHash: String,
    val majorDeviceClass: Int?,
    val deviceClass: Int?,
    val deviceType: Int,
    val bondState: Int,
    val model: DeviceModel,
    val support: TargetSupport,
    val supportCause: String?,
) {
    val id: String get() = identityHash
    val label: String get() = alias?.takeIf { it.isNotBlank() } ?: displayName
}

sealed class RegistryResult {
    data class Success(val targets: List<DeviceTarget>) : RegistryResult()
    object MissingPermission : RegistryResult()
    object BluetoothOff : RegistryResult()
    object NoAdapter : RegistryResult()
}

/**
 * Read-only bonded-device registry (WS5b).
 *
 * It never scans, never starts discovery, and never changes pairing. The only
 * Bluetooth query is [BluetoothAdapter.getBondedDevices], gated by
 * BLUETOOTH_CONNECT. Model verification beyond metadata is the transport's job
 * (WS4 identity/status query); a target classified [TargetSupport.UNSUPPORTED]
 * here must not be sent setting changes.
 */
class BondedDeviceRegistry(
    context: Context,
    private val adapterProvider: () -> BluetoothAdapter? = {
        context.applicationContext
            .getSystemService(BluetoothManager::class.java)
            ?.adapter
    },
    private val permissionChecker: () -> Boolean = {
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(
                context.applicationContext,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
    },
) {
    fun hasConnectPermission(): Boolean = permissionChecker()

    fun bondedTargets(): RegistryResult {
        if (!hasConnectPermission()) return RegistryResult.MissingPermission
        val adapter = adapterProvider() ?: return RegistryResult.NoAdapter
        val enabled = try {
            adapter.isEnabled
        } catch (_: SecurityException) {
            return RegistryResult.MissingPermission
        }
        if (!enabled) return RegistryResult.BluetoothOff
        val bonded = try {
            adapter.bondedDevices
        } catch (_: SecurityException) {
            return RegistryResult.MissingPermission
        } ?: emptySet()
        return RegistryResult.Success(
            bonded.map(::toTarget).sortedBy { it.label.lowercase() },
        )
    }

    fun findTarget(identityHash: String): DeviceTarget? =
        (bondedTargets() as? RegistryResult.Success)
            ?.targets
            ?.firstOrNull { it.identityHash == identityHash }

    private fun toTarget(device: BluetoothDevice): DeviceTarget {
        val address = runCatching { device.address }.getOrNull().orEmpty()
        val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
        val alias = if (Build.VERSION.SDK_INT >= 31) {
            runCatching { device.alias }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val bondState = runCatching { device.bondState }
            .getOrDefault(BluetoothDevice.BOND_NONE)
        val deviceType = runCatching { device.type }
            .getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)
        val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        val deviceClass = runCatching { device.bluetoothClass?.deviceClass }.getOrNull()
        val model = classifyModel(name)
        val label = alias ?: name
        val (support, cause) = classifySupport(address, label, bondState, majorClass, model)
        return DeviceTarget(
            address = address,
            displayName = name.orEmpty(),
            alias = alias,
            identityHash = DeviceIdentityHash.of(address),
            majorDeviceClass = majorClass,
            deviceClass = deviceClass,
            deviceType = deviceType,
            bondState = bondState,
            model = model,
            support = support,
            supportCause = cause,
        )
    }

    private fun classifyModel(name: String?): DeviceModel {
        if (name == null) return DeviceModel.UNKNOWN
        val normalized = name.lowercase()
        if (!normalized.contains("bose")) return DeviceModel.UNKNOWN
        val isUltraEarbuds = normalized.contains("qcue") || (
            normalized.contains("earbud") && (
                normalized.contains("quietcomfort ultra") ||
                    (normalized.contains("qc") && normalized.contains("ultra"))
                )
            )
        return if (isUltraEarbuds) {
            DeviceModel.QC_ULTRA_EARBUDS_2
        } else {
            DeviceModel.OTHER_BOSE
        }
    }

    private fun classifySupport(
        address: String,
        label: String?,
        bondState: Int,
        majorClass: Int?,
        model: DeviceModel,
    ): Pair<TargetSupport, String?> = when {
        address.isBlank() || bondState != BluetoothDevice.BOND_BONDED ->
            TargetSupport.UNSUPPORTED to "Device identity is incomplete"
        label == null ->
            TargetSupport.UNSUPPORTED to "Device identity is incomplete"
        model == DeviceModel.OTHER_BOSE ->
            TargetSupport.UNSUPPORTED to "Unsupported Bose model"
        majorClass != null && majorClass != BluetoothClass.Device.Major.AUDIO_VIDEO ->
            TargetSupport.UNSUPPORTED to "Unsupported device model"
        // A user-renamed audio device cannot be model-classified from bonded
        // metadata. It stays a target; the WS4 identity query is authoritative
        // and must reject it before any setting write.
        else -> TargetSupport.SUPPORTED to null
    }
}

/** SHA-256 identity hash; the raw Bluetooth address is never persisted. */
object DeviceIdentityHash {
    fun of(address: String): String {
        if (address.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(address.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                append((byte.toInt() and 0xff).toString(16).padStart(2, '0'))
            }
        }
    }
}