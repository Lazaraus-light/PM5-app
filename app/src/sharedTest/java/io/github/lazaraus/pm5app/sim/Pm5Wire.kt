package io.github.lazaraus.pm5app.sim

import java.io.ByteArrayOutputStream

/**
 * Proxmark3 "NG" wire format (include/pm3_cmd.h), as spoken between the client
 * and a Proxmark5 over USB, FPC, and the BWM's BLE/Wi-Fi bridge.
 *
 *   command  (host -> PM):  u32 magic "PM3a" | u16 len:15,ng:1 | u16 cmd | data | u16 crc-or-"a3"
 *   response (PM -> host):  u32 magic "PM3b" | u16 len:15,ng:1 | i8 status | i8 reason | u16 cmd | data | u16 crc-or-"b3"
 *
 * All integers little-endian. The postamble is CRC_14443_A over preamble+data
 * stored as (first << 8) + second, or the magic placeholder when CRCs are off.
 * UpstreamContractTest checks these constants against the C headers.
 */
object Pm5Wire {
    const val COMMANDNG_PREAMBLE_MAGIC = 0x61334d50 // "PM3a"
    const val COMMANDNG_POSTAMBLE_MAGIC = 0x3361    // "a3"
    const val RESPONSENG_PREAMBLE_MAGIC = 0x62334d50 // "PM3b"
    const val RESPONSENG_POSTAMBLE_MAGIC = 0x3362    // "b3"
    const val CMD_PREAMBLE_SIZE = 8
    const val RESP_PREAMBLE_SIZE = 10
    const val POSTAMBLE_SIZE = 2

    const val CMD_DEBUG_PRINT_STRING = 0x0100
    const val CMD_VERSION = 0x0107
    const val CMD_PING = 0x0109
    const val CMD_CAPABILITIES = 0x0112
    const val CMD_PM5_BWM_BLE_NAME = 0x017F
    const val CMD_PM5_BWM_POWERSAVE = 0x0181
    const val CMD_PM5_BWM_GET_BATTERY = 0x0184
    const val CMD_PM5_BWM_BLE = 0x0183
    const val BWM_BLE_ACTION_STATUS = 0
    const val BWM_BLE_ACTION_ENABLE = 1
    const val BWM_BLE_ACTION_PAIRING = 2
    const val BWM_BLE_ACTION_KEY = 3
    const val BWM_BLE_ACTION_FORGET = 4

    const val PM3_SUCCESS = 0
    const val PM3_ENOTIMPL = -6

    /** ISO/IEC 14443-3 CRC_A, returned as the client's `(first << 8) + second`. */
    fun crcA(data: ByteArray, off: Int = 0, len: Int = data.size - off): Int {
        var crc = 0x6363
        for (i in off until off + len) {
            var b = (data[i].toInt() xor crc) and 0xFF
            b = (b xor (b shl 4)) and 0xFF
            crc = ((crc shr 8) xor (b shl 8) xor (b shl 3) xor (b shr 4)) and 0xFFFF
        }
        val first = crc and 0xFF
        val second = (crc shr 8) and 0xFF
        return (first shl 8) + second
    }

    data class Command(val cmd: Int, val data: ByteArray, val ng: Boolean, val hadCrc: Boolean)

    fun encodeCommand(cmd: Int, data: ByteArray = ByteArray(0), withCrc: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.le32(COMMANDNG_PREAMBLE_MAGIC)
        out.le16((data.size and 0x7FFF) or 0x8000)
        out.le16(cmd)
        out.write(data)
        val body = out.toByteArray()
        out.le16(if (withCrc) crcA(body) else COMMANDNG_POSTAMBLE_MAGIC)
        return out.toByteArray()
    }

    fun encodeResponse(cmd: Int, status: Int, data: ByteArray = ByteArray(0), withCrc: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.le32(RESPONSENG_PREAMBLE_MAGIC)
        out.le16((data.size and 0x7FFF) or 0x8000)
        out.write(status and 0xFF)
        out.write(0) // reason
        out.le16(cmd)
        out.write(data)
        val body = out.toByteArray()
        out.le16(if (withCrc) crcA(body) else RESPONSENG_POSTAMBLE_MAGIC)
        return out.toByteArray()
    }

    /**
     * Incremental decoder for the host -> device stream. BLE delivers frames in
     * arbitrary fragments, so bytes are buffered until a whole frame is present.
     */
    class CommandDecoder(private val onCommand: (Command) -> Unit, private val onError: (String) -> Unit) {
        private var buf = ByteArray(0)
        var crcErrors = 0; private set

        fun feed(bytes: ByteArray) {
            buf += bytes
            while (true) {
                if (buf.size < CMD_PREAMBLE_SIZE) return
                val magic = buf.le32(0)
                if (magic != COMMANDNG_PREAMBLE_MAGIC) {
                    // Resynchronise on the next magic.
                    onError("bad magic %08x".format(magic))
                    buf = buf.copyOfRange(1, buf.size)
                    continue
                }
                val lenNg = buf.le16(4)
                val len = lenNg and 0x7FFF
                val total = CMD_PREAMBLE_SIZE + len + POSTAMBLE_SIZE
                if (buf.size < total) return
                val cmd = buf.le16(6)
                val data = buf.copyOfRange(CMD_PREAMBLE_SIZE, CMD_PREAMBLE_SIZE + len)
                val post = buf.le16(CMD_PREAMBLE_SIZE + len)
                val hadCrc = post != COMMANDNG_POSTAMBLE_MAGIC
                if (hadCrc && post != crcA(buf, 0, CMD_PREAMBLE_SIZE + len)) {
                    crcErrors++
                    onError("CRC mismatch on cmd %04x".format(cmd))
                } else {
                    onCommand(Command(cmd, data, (lenNg and 0x8000) != 0, hadCrc))
                }
                buf = buf.copyOfRange(total, buf.size)
            }
        }
    }

    private fun ByteArrayOutputStream.le16(v: Int) { write(v and 0xFF); write((v shr 8) and 0xFF) }
    private fun ByteArrayOutputStream.le32(v: Int) { le16(v and 0xFFFF); le16((v ushr 16) and 0xFFFF) }
    fun ByteArray.le16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
    fun ByteArray.le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
}
