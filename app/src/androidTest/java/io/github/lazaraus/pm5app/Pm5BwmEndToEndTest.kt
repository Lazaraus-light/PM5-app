package io.github.lazaraus.pm5app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lazaraus.pm5app.ble.BwmProtocol
import io.github.lazaraus.pm5app.ble.Pairing
import io.github.lazaraus.pm5app.bridge.ClientBridge
import io.github.lazaraus.pm5app.client.ClientRuntime
import io.github.lazaraus.pm5app.sim.BwmBleStatus
import io.github.lazaraus.pm5app.sim.FakePm5Bwm
import io.github.lazaraus.pm5app.sim.Pm5Capabilities
import io.github.lazaraus.pm5app.sim.Pm5Wire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * End-to-end: the real bundled Iceman client, started exactly like the app
 * starts it, talks through the app's real [ClientBridge] to a simulated
 * Proxmark5 + BWM. Device replies are cut into BLE-notification-sized pieces
 * (MTU 23 / 247 / 517) the way the BWM's GATT characteristic delivers them.
 *
 * Only the Android GATT calls themselves are not covered here; see
 * docs/hardware-test-checklist.md for the on-device check with a real PM5.
 */
@RunWith(AndroidJUnit4::class)
class Pm5BwmEndToEndTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private val commands = "hw ping; hw ping --len 1000; pm5 bwm name; pm5 bwm powersave"

    @Before fun prepareClientFiles() = ClientRuntime.ensureAssets(ctx)

    // ---- BLE path (via ClientBridge) -------------------------------------------------

    @Test fun bleMtu23() = bleRoundTrip(23)
    @Test fun bleMtu247() = bleRoundTrip(247)
    @Test fun bleMtu517() = bleRoundTrip(517)

    private fun bleRoundTrip(mtu: Int) {
        val pm5 = FakePm5Bwm(bleName = "Proxmark5")
        val bridge = ClientBridge { pm5.feed(it) }
        pm5.output = { frame -> BwmProtocol.chunk(frame, mtu).forEach(bridge::toClient) }
        try {
            val (code, out) = runClient(bridge.clientPort, commands)
            assertBwmSession(pm5, code, out)
        } finally {
            bridge.close()
        }
    }

    // ---- Wi-Fi path (BWM TCP server, tcp:host:port) ------------------------------------

    @Test fun wifiTcp() {
        val pm5 = FakePm5Bwm(bleName = "Proxmark5")
        // Not getLoopbackAddress(): on Android that is ::1, and the client dials 127.0.0.1.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val serverThread = thread(name = "fake-bwm-tcp") {
                try {
                    server.accept().use { s ->
                        val out = s.getOutputStream()
                        pm5.output = { synchronized(out) { out.write(it); out.flush() } }
                        val buf = ByteArray(4096)
                        val input = s.getInputStream()
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            pm5.feed(buf.copyOf(n))
                        }
                    }
                } catch (_: IOException) {
                }
            }
            val (code, out) = runClient("tcp:127.0.0.1:${server.localPort}", commands)
            assertBwmSession(pm5, code, out)
            serverThread.join(2000)
        }
    }

    // ---- gating: no BWM fitted -> no BWM traffic ----------------------------------------

    @Test fun pm5WithoutBwmHidesBwmCommands() {
        val caps = Pm5Capabilities.pm5WithBwm().copy(compiledWithBwm = false).encode()
        val pm5 = FakePm5Bwm(capabilities = caps)
        val bridge = ClientBridge { pm5.feed(it) }
        pm5.output = { frame -> BwmProtocol.chunk(frame, 247).forEach(bridge::toClient) }
        try {
            val (_, out) = runClient(bridge.clientPort, "hw ping; pm5 bwm name")
            assertTrue(out, out.contains("Ping response received"))
            assertFalse("BWM command must not reach a PM5 without BWM\n$out", Pm5Wire.CMD_PM5_BWM_BLE_NAME in pm5.received)
        } finally {
            bridge.close()
        }
    }

    // ---- pairing: the commands the pairing wizard types, through the real client ---------

    @Test fun pairingWizardCommandsAgainstRealClient() {
        val pm5 = FakePm5Bwm(bleName = "Proxmark5")
        pm5.ble = BwmBleStatus(bonded = listOf(byteArrayOf(1, 2, 3, 4, 5, 6, 1), byteArrayOf(7, 8, 9, 10, 11, 12, 0)))
        var restarts = 0
        pm5.onBleRestart = { restarts++ }
        val bridge = ClientBridge { pm5.feed(it) }
        pm5.output = { frame -> BwmProtocol.chunk(frame, 247).forEach(bridge::toClient) }
        try {
            val passkey = "482913"
            val (code, out) = runClient(
                bridge.clientPort,
                "${Pairing.STATUS_COMMAND}; ${Pairing.enablePairingCommand(passkey)}; ${Pairing.STATUS_COMMAND}; ${Pairing.FORGET_ALL_COMMAND}",
            )
            assertEquals(out, 0, code)
            val st = pm5.ble!!
            assertTrue("pairing not enabled\n$out", st.bonding)
            assertEquals(passkey, st.passkey)
            assertTrue("bonds not forgotten\n$out", st.bonded.isEmpty())
            assertEquals("BLE stack restarts", 1, restarts)
            // What the wizard sees in the terminal after sending the command.
            val afterCommand = out.substringAfter("pairing --on -k $passkey")
            assertEquals(out, Pairing.CommandOutcome.Accepted, Pairing.commandOutcome(afterCommand))
            assertTrue(out, Regex("Pairing\\.+ not required").containsMatchIn(out))
            assertTrue(out, Regex("Pairing\\.+ required, passkey $passkey").containsMatchIn(out))
            assertTrue(out, Regex("Bonded devices\\.+ 2").containsMatchIn(out))
            assertEquals(0, pm5.crcErrors)
        } finally {
            bridge.close()
        }
    }

    @Test fun pairingWizardSeesFirmwareWithoutBleCommands() {
        val pm5 = FakePm5Bwm(bleName = "Proxmark5")
        pm5.ble = null // older BWM firmware: CMD_PM5_BWM_BLE not implemented
        val bridge = ClientBridge { pm5.feed(it) }
        pm5.output = { frame -> BwmProtocol.chunk(frame, 247).forEach(bridge::toClient) }
        try {
            val (_, out) = runClient(bridge.clientPort, Pairing.enablePairingCommand("482913"))
            val outcome = Pairing.commandOutcome(out.substringAfter("pairing --on -k 482913"))
            assertTrue("expected a failure the wizard can show\n$out", outcome is Pairing.CommandOutcome.Failed)
        } finally {
            bridge.close()
        }
    }

    // ---- helpers ------------------------------------------------------------------------

    private fun assertBwmSession(pm5: FakePm5Bwm, code: Int, out: String) {
        val ctxMsg = "\n--- client output ---\n$out\n--- device saw: ${pm5.received.map { "%04x".format(it) }} errors=${pm5.errors}"
        assertTrue("handshake: PING$ctxMsg", Pm5Wire.CMD_PING in pm5.received)
        assertTrue("handshake: CAPABILITIES$ctxMsg", Pm5Wire.CMD_CAPABILITIES in pm5.received)
        assertEquals("ping replies$ctxMsg", 2, Regex("Ping response received").findAll(out).count())
        assertFalse("ping payload mismatch$ctxMsg", out.contains("Ping response length") || out.contains("mismatch"))
        assertTrue("pm5 bwm name$ctxMsg", Pm5Wire.CMD_PM5_BWM_BLE_NAME in pm5.received)
        assertTrue("pm5 bwm name output$ctxMsg", Regex("BLE name\\.*\\s+Proxmark5").containsMatchIn(out))
        assertTrue("pm5 bwm powersave$ctxMsg", Pm5Wire.CMD_PM5_BWM_POWERSAVE in pm5.received)
        assertEquals("CRC errors seen by device$ctxMsg", 0, pm5.crcErrors)
        assertTrue("framing errors$ctxMsg", pm5.errors.isEmpty())
        assertFalse("client reported CRC errors$ctxMsg", out.contains("invalid CRC"))
        assertEquals("client exit code$ctxMsg", 0, code)
    }

    private fun runClient(port: String, cmds: String, timeoutS: Long = 90): Pair<Int, String> {
        val pb = ProcessBuilder(ClientRuntime.executable(ctx).absolutePath, "-p", port, "-c", cmds)
            .directory(ClientRuntime.homeDir(ctx))
            .redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", ClientRuntime.homeDir(ctx).absolutePath)
            put("TMPDIR", ctx.cacheDir.absolutePath)
            put("TERM", "dumb")
        }
        val p = pb.start()
        val out = StringBuffer()
        val reader = thread { p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } }
        val finished = p.waitFor(timeoutS, TimeUnit.SECONDS)
        if (!finished) p.destroyForcibly()
        reader.join(5000)
        val text = out.toString().replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")
        assertTrue("client did not finish in ${timeoutS}s:\n$text", finished)
        return p.exitValue() to text
    }
}
