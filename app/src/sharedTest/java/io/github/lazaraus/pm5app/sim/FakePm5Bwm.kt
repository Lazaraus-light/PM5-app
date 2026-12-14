package io.github.lazaraus.pm5app.sim

import io.github.lazaraus.pm5app.sim.Pm5Wire.BWM_BLE_ACTION_ENABLE
import io.github.lazaraus.pm5app.sim.Pm5Wire.BWM_BLE_ACTION_FORGET
import io.github.lazaraus.pm5app.sim.Pm5Wire.BWM_BLE_ACTION_KEY
import io.github.lazaraus.pm5app.sim.Pm5Wire.BWM_BLE_ACTION_PAIRING
import io.github.lazaraus.pm5app.sim.Pm5Wire.BWM_BLE_ACTION_STATUS
import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_CAPABILITIES
import io.github.lazaraus.pm5app.sim.Pm5Wire.CMD_PM5_BWM_BLE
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
 * `bwm_ble_status_t` (include/pm3_cmd.h): the reply to every CMD_PM5_BWM_BLE
 * action. 90 packed bytes; UpstreamContractTest compares [encode] with C.
 */
data class BwmBleStatus(
    val enabled: Boolean = true,
    val state: Int = 2,
    val bonding: Boolean = false,
    val passkey: String = "123456",
    val txpAdv: Int = 9,
    val txpConn: Int = 9,
    val address: ByteArray = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x00, 0x11, 0x22),
    val name: String = "Proxmark5",
    val bonded: List<ByteArray> = emptyList(),
) {
    companion object {
        const val SIZE = 90
        const val BONDED_MAX = 8
    }

    fun encode(): ByteArray {
        val b = ByteArray(SIZE)
        b[0] = if (enabled) 1 else 0
        b[1] = state.toByte()
        b[2] = if (bonding) 1 else 0
        passkey.toByteArray(Charsets.US_ASCII).copyInto(b, 3, 0, 6)
        b[9] = txpAdv.toByte()
        b[10] = txpConn.toByte()
        address.copyInto(b, 11, 0, 6)
        name.toByteArray(Charsets.US_ASCII).let { it.copyInto(b, 17, 0, minOf(it.size, 16)) }
        b[33] = bonded.size.toByte()
        bonded.take(BONDED_MAX).forEachIndexed { i, peer -> peer.copyInto(b, 34 + 7 * i, 0, 7) }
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
    /** BWM BLE settings (`pm5 bwm ble …`). Null simulates firmware without the BWM BLE commands. */
    @Volatile var ble: BwmBleStatus? = BwmBleStatus(name = bleName)
    /** Called when a pairing on/off change restarts the BLE stack (a real BWM drops the client). */
    @Volatile var onBleRestart: () -> Unit = {}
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
            CMD_PM5_BWM_BLE -> handleBle(c.data)
            else -> PM3_ENOTIMPL to ByteArray(0)
        }
        output(Pm5Wire.encodeResponse(c.cmd, status, data, respondWithCrc))
        if (c.cmd == CMD_PM5_BWM_BLE && c.data.firstOrNull()?.toInt() == BWM_BLE_ACTION_PAIRING) onBleRestart()
    }

    private fun handleBle(d: ByteArray): Pair<Int, ByteArray> {
        val st = ble ?: return PM3_ENOTIMPL to ByteArray(0)
        val arg = d.copyOfRange(minOf(1, d.size), d.size)
        val next = when (d.firstOrNull()?.toInt()) {
            BWM_BLE_ACTION_STATUS -> st
            BWM_BLE_ACTION_ENABLE -> st.copy(enabled = arg.first().toInt() != 0)
            BWM_BLE_ACTION_PAIRING -> st.copy(bonding = arg.first().toInt() != 0)
            BWM_BLE_ACTION_KEY -> st.copy(passkey = String(arg, 0, 6, Charsets.US_ASCII))
            BWM_BLE_ACTION_FORGET -> {
                val idx = arg.first().toInt() and 0xFF
                st.copy(bonded = if (idx == 0xFF) emptyList() else st.bonded.filterIndexed { i, _ -> i != idx })
            }
            else -> return PM3_ENOTIMPL to ByteArray(0)
        }
        ble = next
        return PM3_SUCCESS to next.encode()
    }
}
