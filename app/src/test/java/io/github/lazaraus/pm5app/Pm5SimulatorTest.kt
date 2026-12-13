package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.ble.BwmProtocol
import io.github.lazaraus.pm5app.sim.FakePm5Bwm
import io.github.lazaraus.pm5app.sim.Pm5Capabilities
import io.github.lazaraus.pm5app.sim.Pm5Wire
import io.github.lazaraus.pm5app.sim.Pm5Wire.le16
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wire codec and simulator behaviour, independent of Android. */
class Pm5SimulatorTest {

    @Test fun crcMatchesIso14443Vectors() {
        // ISO/IEC 14443-3 Annex B examples: 00 00 -> A0 1E, 12 34 -> 26 CF.
        assertEquals(0xA01E, Pm5Wire.crcA(byteArrayOf(0x00, 0x00)))
        assertEquals(0x26CF, Pm5Wire.crcA(byteArrayOf(0x12, 0x34)))
    }

    @Test fun commandsSurviveArbitraryBleFragmentation() {
        val frames = listOf(
            Pm5Wire.encodeCommand(Pm5Wire.CMD_PING, ByteArray(32) { it.toByte() }, withCrc = false),
            Pm5Wire.encodeCommand(Pm5Wire.CMD_CAPABILITIES, withCrc = false),
            Pm5Wire.encodeCommand(Pm5Wire.CMD_PING, ByteArray(2000) { (it * 3).toByte() }, withCrc = true),
        )
        val stream = frames.fold(ByteArray(0)) { a, f -> a + f }
        for (mtu in listOf(23, 247, 517)) {
            val got = mutableListOf<Pm5Wire.Command>()
            val dec = Pm5Wire.CommandDecoder({ got += it }, { throw AssertionError(it) })
            BwmProtocol.chunk(stream, mtu).forEach(dec::feed)
            assertEquals(listOf(Pm5Wire.CMD_PING, Pm5Wire.CMD_CAPABILITIES, Pm5Wire.CMD_PING), got.map { it.cmd })
            assertEquals(2000, got[2].data.size)
            assertTrue(got[2].hadCrc)
            assertEquals(0, dec.crcErrors)
        }
    }

    @Test fun corruptedFrameIsRejected() {
        val f = Pm5Wire.encodeCommand(Pm5Wire.CMD_PING, ByteArray(8), withCrc = true)
        f[10] = (f[10].toInt() xor 0x55).toByte()
        val got = mutableListOf<Pm5Wire.Command>()
        val dec = Pm5Wire.CommandDecoder({ got += it }, {})
        dec.feed(f)
        assertTrue(got.isEmpty())
        assertEquals(1, dec.crcErrors)
    }

    @Test fun simulatedBwmAnswersHandshakeAndBwmCommands() {
        val sim = FakePm5Bwm(bleName = "Proxmark5")
        val replies = mutableListOf<ByteArray>()
        sim.output = { replies += it }

        sim.feed(Pm5Wire.encodeCommand(Pm5Wire.CMD_PING, byteArrayOf(1, 2, 3), withCrc = false))
        sim.feed(Pm5Wire.encodeCommand(Pm5Wire.CMD_CAPABILITIES, withCrc = false))
        sim.feed(Pm5Wire.encodeCommand(Pm5Wire.CMD_PM5_BWM_BLE_NAME, byteArrayOf(0)))
        sim.feed(Pm5Wire.encodeCommand(0x7777))

        assertEquals(4, replies.size)
        fun status(r: ByteArray) = r[6].toInt()
        fun cmd(r: ByteArray) = r.le16(8)
        fun payload(r: ByteArray) = r.copyOfRange(Pm5Wire.RESP_PREAMBLE_SIZE, r.size - Pm5Wire.POSTAMBLE_SIZE)
        replies.forEach { r ->
            // every reply carries a valid CRC, like the BWM's FPC link
            assertEquals(Pm5Wire.crcA(r, 0, r.size - 2), r.le16(r.size - 2))
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), payload(replies[0]))
        assertEquals(Pm5Capabilities.SIZE, payload(replies[1]).size)
        assertEquals("Proxmark5", String(payload(replies[2])))
        assertEquals(0x7777, cmd(replies[3]))
        assertEquals(Pm5Wire.PM3_ENOTIMPL, status(replies[3]))
    }

    @Test fun capabilitiesAdvertisePm5AndBwm() {
        val b = Pm5Capabilities.pm5WithBwm().encode()
        val isPm5Bit = Pm5Capabilities.FLAG_ORDER.indexOf("is_pm5")
        assertTrue(b[9 + isPm5Bit / 8].toInt() and (1 shl (isPm5Bit % 8)) != 0)
        assertTrue(b[17].toInt() and 0x02 != 0) // compiled_with_bwm
        assertEquals(1, b[9].toInt() and 1)       // via_fpc: the BWM is an FPC link
    }
}
