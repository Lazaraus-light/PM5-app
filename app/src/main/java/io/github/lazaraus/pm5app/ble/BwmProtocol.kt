package io.github.lazaraus.pm5app.ble

import java.util.UUID

/**
 * The Proxmark5 Battery Wireless Module (BWM) BLE profile, as implemented by
 * upstream's native transports (client/src/uart/ble_posix.h, ble_macos.m) and
 * client/pm5_ble_bridge.py. UpstreamContractTest checks these values against
 * the pinned proxmark3 sources.
 */
object BwmProtocol {
    const val SERVICE_UUID16 = 0xAE86
    const val DATA_UUID16 = 0xAE88
    const val CCCD_UUID16 = 0x2902

    /** Factory advertising name; users can change it with `pm5 bwm name --set`. */
    const val DEFAULT_NAME = "Proxmark5"

    /** ATT header bytes per Write Command / Notification (opcode + handle). */
    const val ATT_OVERHEAD = 3
    const val DEFAULT_MTU = 23
    const val DESIRED_MTU = 517

    val SERVICE_UUID: UUID = uuid16(SERVICE_UUID16)
    val DATA_UUID: UUID = uuid16(DATA_UUID16)
    val CCCD_UUID: UUID = uuid16(CCCD_UUID16)

    fun uuid16(short: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(short))

    /** Largest payload one GATT write can carry at this ATT MTU. */
    fun payloadSize(mtu: Int): Int = (mtu - ATT_OVERHEAD).coerceAtLeast(1)

    /** Split a byte stream into GATT-write-sized pieces, preserving order. */
    fun chunk(data: ByteArray, mtu: Int): List<ByteArray> {
        val size = payloadSize(mtu)
        if (data.isEmpty()) return emptyList()
        return (data.indices step size).map { data.copyOfRange(it, minOf(it + size, data.size)) }
    }

    /**
     * Whether a scan result is (probably) a BWM: it advertises the AE86 service,
     * or carries a Proxmark name. The name alone is not enough to rely on because
     * it is user-configurable, and the service UUID may only be in the scan response.
     */
    fun looksLikeBwm(name: String?, advertisesService: Boolean): Boolean =
        advertisesService || (name?.startsWith("Proxmark", ignoreCase = true) == true)
}
