package io.github.lazaraus.pm5app.sim

import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_CAPABILITIES
import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_PING
import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_PM5_BWM_BLE_NAME
import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_PM5_BWM_POWERSAVE
import io.github.lazaraus.pm5app.sim.Pm5Wire.PM3_ENOTIMPL
import io.github.lazaraus.pm5app.sim.Pm5Wire.PM3_SUCCESS
import java.util.concurrent.CopyOnWriteArrayList

/**
 * `capabilities_t` (include/pm3_cmd.h, CAPABILITIES_VERSION 13): 18 packed bytes.
 * Bitfields are packed LSB-first in declaration order starting at byte 9.
 * UpstreamContractTest compares [encode] with the C compiler's layout.
 */
data class Pm5Capabilities(
    val version: Int = 13,
    val baudrate: Int = 115200,
    val bigbufSize: Int = 0x10000,
    val flags: Set<String>,
    val maxCmdDataSize: Int = 2048,
    val emSize: Int = 4096,
    val emAllocated: Boolean = false,
    val compiledWithBwm: Boolean = true,
    val compiledWithCep: Boolean = true,
) {
    companion object {
        const val SIZE = 18

        /** Declaration order of the leading bitfields in capabilities_t. */
        val FLAG_ORDER = listOf(
            "via_fpc", "via_usb",
            "compiled_with_flash", "compiled_with_smartcard", "compiled_with_fpc_usart",
            "compiled_with_fpc_usart_dev", "compiled_with_fpc_usart_host",
            "compiled_with_lf", "compiled_with_hitag", "compiled_with_em4x50", "compiled_with_em4x70",
            "compiled_with_zx8211",
            "compiled_with_hfsniff", "compiled_with_hfplot", "compiled_with_iso14443a",
            "compiled_with_iso14443b", "compiled_with_iso15693", "compiled_with_felica",
            "compiled_with_legicrf", "compiled_with_iclass", "compiled_with_seos",
            "compiled_with_nfcbarcode", "compiled_with_lcd",
            "hw_available_flash", "hw_available_smartcard", "is_rdv4",
            "hw_available_fpga_flash", "hw_available_i2c_eeprom", "is_pm5", "is_pm5_std_ant",
        )

        /** A Proxmark5 with the BWM fitted, as seen over the BWM (FPC) link. */
        fun pm5WithBwm() = Pm5Capabilities(
            flags = setOf(
                "via_fpc", "compiled_with_fpc_usart",
                "compiled_with_lf", "compiled_with_hitag", "compiled_with_em4x50", "compiled_with_em4x70",
                "compiled_with_hfsniff", "compiled_with_iso14443a", "compiled_with_iso14443b",
                "compiled_with_iso15693", "compiled_with_felica", "compiled_with_legicrf",
                "compiled_with_iclass", "compiled_with_seos",
                "hw_available_fpga_flash", "hw_available_i2c_eeprom", "is_pm5", "is_pm5_std_ant",
            ),
        )
    }

    init {
        require(flags.all { it in FLAG_ORDER }) { "unknown flag in ${flags - FLAG_ORDER.toSet()}" }
    }

    fun encode(): ByteArray {
        val b = ByteArray(SIZE)
        fun le16(at: Int, v: Int) { b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte() }
        fun le32(at: Int, v: Int) { le16(at, v and 0xFFFF); le16(at + 2, v ushr 16) }
        b[0] = version.toByte()
        le32(1, baudrate)
        le32(5, bigbufSize)
        FLAG_ORDER.forEachIndexed { bit, name ->
            if (name in flags) b[9 + bit / 8] = (b[9 + bit / 8].toInt() or (1 shl (bit % 8))).toByte()
        }
        le16(13, maxCmdDataSize)
        le16(15, emSize)
        var tail = 0
        if (emAllocated) tail = tail or 1
        if (compiledWithBwm) tail = tail or 2
        if (compiledWithCep) tail = tail or 4
        b[17] = tail.toByte()
        return b
    }
}

/**
 * A simulated Proxmark5 + Battery Wireless Module at the byte-stream level:
 * what arrives over the BWM's BLE characteristic (or its Wi-Fi TCP server).
 * Enough of the firmware to satisfy the client's connection handshake and
 * to exercise the BWM-specific `pm5 bwm` commands end to end.
 */
class FakePm5Bwm(
    @Volatile var bleName: String = "Proxmark5",
    private val capabilities: ByteArray = Pm5Capabilities.pm5WithBwm().encode(),
    private val respondWithCrc: Boolean = true,
) {
    /** Bytes the "device" sends back to the host, one whole response frame per call. */
    @Volatile var output: (ByteArray) -> Unit = {}

    @Volatile var powersave: Int = 1
    val received = CopyOnWriteArrayList<Int>()
    val errors = CopyOnWriteArrayList<String>()

    private val decoder = Pm5Wire.CommandDecoder(::handle) { errors += it }
    val crcErrors get() = decoder.crcErrors

    @Synchronized
    fun feed(bytes: ByteArray) = decoder.feed(bytes)

    private fun handle(c: Pm5Wire.Command) {
        received += c.cmd
        val (status, data) = when (c.cmd) {
            CMD_PING -> PM3_SUCCESS to c.data
            CMD_CAPABILITIES -> PM3_SUCCESS to capabilities
            CMD_PM5_BWM_BLE_NAME -> when (c.data.firstOrNull()?.toInt()) {
                0 -> PM3_SUCCESS to bleName.toByteArray()                       // GET
                1 -> { bleName = String(c.data, 1, c.data.size - 1); PM3_SUCCESS to ByteArray(0) } // SET
                else -> PM3_ENOTIMPL to ByteArray(0)
            }
            CMD_PM5_BWM_POWERSAVE -> {
                if (c.data.firstOrNull()?.toInt() == 1 && c.data.size >= 2) powersave = c.data[1].toInt()
                PM3_SUCCESS to byteArrayOf(powersave.toByte())
            }
            else -> PM3_ENOTIMPL to ByteArray(0)
        }
        output(Pm5Wire.encodeResponse(c.cmd, status, data, respondWithCrc))
    }
}
