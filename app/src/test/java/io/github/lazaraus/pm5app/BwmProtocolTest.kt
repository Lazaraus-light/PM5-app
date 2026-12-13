package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.ble.BwmProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BwmProtocolTest {

    @Test fun uuidsExpandFrom16Bit() {
        assertEquals(UUID.fromString("0000ae86-0000-1000-8000-00805f9b34fb"), BwmProtocol.SERVICE_UUID)
        assertEquals(UUID.fromString("0000ae88-0000-1000-8000-00805f9b34fb"), BwmProtocol.DATA_UUID)
        assertEquals(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"), BwmProtocol.CCCD_UUID)
    }

    @Test fun payloadSizeIsMtuMinusAttHeader() {
        assertEquals(20, BwmProtocol.payloadSize(23))   // default ATT MTU
        assertEquals(244, BwmProtocol.payloadSize(247)) // common negotiated MTU
        assertEquals(514, BwmProtocol.payloadSize(517)) // Android 14+ requested MTU
        assertEquals(1, BwmProtocol.payloadSize(0))     // never zero-sized writes
    }

    @Test fun chunkingPreservesBytesAndOrder() {
        for (mtu in listOf(23, 185, 247, 517)) {
            for (size in listOf(1, 19, 20, 21, 300, 4064 + 10)) {
                val data = ByteArray(size) { (it * 7).toByte() }
                val chunks = BwmProtocol.chunk(data, mtu)
                assertTrue("mtu=$mtu size=$size", chunks.all { it.size in 1..BwmProtocol.payloadSize(mtu) })
                assertArrayEquals(data, chunks.fold(ByteArray(0)) { acc, c -> acc + c })
            }
        }
        assertTrue(BwmProtocol.chunk(ByteArray(0), 23).isEmpty())
    }

    @Test fun scanMatchesDefaultAndRenamedBwm() {
        assertTrue(BwmProtocol.looksLikeBwm("Proxmark5", advertisesService = false))
        assertTrue(BwmProtocol.looksLikeBwm("proxmark5-lab", advertisesService = false))
        // Renamed with `pm5 bwm name --set`: only the AE86 service identifies it.
        assertTrue(BwmProtocol.looksLikeBwm("MyBadgeTool", advertisesService = true))
        assertTrue(BwmProtocol.looksLikeBwm(null, advertisesService = true))
        assertFalse(BwmProtocol.looksLikeBwm("Galaxy Buds", advertisesService = false))
        assertFalse(BwmProtocol.looksLikeBwm(null, advertisesService = false))
    }
}
