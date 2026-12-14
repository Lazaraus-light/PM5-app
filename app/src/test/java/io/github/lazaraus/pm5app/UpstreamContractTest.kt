package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.ble.BwmProtocol
import io.github.lazaraus.pm5app.ble.Pairing
import io.github.lazaraus.pm5app.sim.BwmBleStatus
import io.github.lazaraus.pm5app.sim.Pm5Capabilities
import io.github.lazaraus.pm5app.sim.Pm5Wire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Pins the app's assumptions about the Proxmark5 / BWM to the proxmark3 sources
 * in third_party/proxmark3, so bumping the submodule cannot silently break PM5
 * support. Part 1 reads the sources; part 2 compiles tools/pm3-contract/contract.c
 * with the host C compiler and compares struct layouts, IDs and CRCs byte for byte.
 */
class UpstreamContractTest {

    companion object {
        private lateinit var pm3: File
        private lateinit var repo: File
        private var contract: Map<String, String>? = null

        @BeforeClass @JvmStatic
        fun setUp() {
            pm3 = File(System.getProperty("pm3.root") ?: error("pm3.root not set"))
            repo = File(System.getProperty("repo.root") ?: error("repo.root not set"))
            assertTrue("missing submodule: run git submodule update --init", File(pm3, "include/pm3_cmd.h").exists())
            contract = runContractTool()
        }

        private fun runContractTool(): Map<String, String>? {
            val cc = listOf("cc", "clang", "gcc").firstOrNull { tool ->
                runCatching { ProcessBuilder(tool, "--version").start().waitFor(10, TimeUnit.SECONDS) }.getOrDefault(false)
            } ?: return null
            val out = File.createTempFile("pm3-contract", "")
            val compile = ProcessBuilder(
                cc, "-std=gnu11", "-w",
                "-I", File(pm3, "include").path, "-I", File(pm3, "common").path,
                "-o", out.path,
                File(repo, "tools/pm3-contract/contract.c").path,
                File(pm3, "common/crc16.c").path, File(pm3, "common/commonutil.c").path,
            ).redirectErrorStream(true).start()
            val log = compile.inputStream.bufferedReader().readText()
            check(compile.waitFor() == 0) { "contract.c failed to compile:\n$log" }
            val run = ProcessBuilder(out.path).start()
            val lines = run.inputStream.bufferedReader().readLines()
            check(run.waitFor() == 0)
            out.delete()
            return lines.associate { it.substringBefore('=') to it.substringAfter('=') }
        }

        private fun src(path: String) = File(pm3, path).readText()
    }

    // ---- part 1: source-level facts the app depends on --------------------------

    @Test fun bwmGattProfileMatchesUpstream() {
        assertTrue(Regex("""#define\s+BLE_SPP_CHR_UUID16\s+0x([0-9A-Fa-f]{4})""").find(src("client/src/uart/ble_posix.h"))!!
            .groupValues[1].toInt(16) == BwmProtocol.DATA_UUID16)
        val macSvc = Regex("""bwm_service_uuid\s*=\s*@"([0-9A-Fa-f]{4})"""").find(src("client/src/uart/ble_macos.m"))!!.groupValues[1]
        assertEquals(BwmProtocol.SERVICE_UUID16, macSvc.toInt(16))
        val bridge = src("client/pm5_ble_bridge.py")
        assertEquals("ae86", Regex("""DEF_SVC\s*=\s*"(\w+)"""").find(bridge)!!.groupValues[1])
        assertEquals("ae88", Regex("""DEF_CHR\s*=\s*"(\w+)"""").find(bridge)!!.groupValues[1])
        assertEquals(BwmProtocol.DEFAULT_NAME, Regex("""DEF_NAME\s*=\s*"(\w+)"""").find(bridge)!!.groupValues[1])
    }

    @Test fun clientSupportsAbstractSocketTransport() {
        // The app bridges BLE to the client via `-p socket:<name>` (abstract unix socket).
        val uart = src("client/src/uart/uart_posix.c")
        assertTrue(uart.contains("""memcmp(prefix, "socket:", 7)"""))
        assertTrue(uart.contains("""remote.sun_path[0] = '\0';  // abstract namespace"""))
    }

    @Test fun pm5BwmCommandTreeExists() {
        assertTrue(Regex("""\{"pm5",\s*CmdPm5""").containsMatchIn(src("client/src/cmdmain.c")))
        assertTrue(Regex("""\{"bwm",\s*CmdBwm,\s*IfBwm""").containsMatchIn(src("client/src/cmdpm5.c")))
        val bwm = src("client/src/cmdbwm.c")
        // Subcommands offered in the app's quick-command list.
        for (sub in listOf("ble", "name", "idle", "powersave", "wifi")) {
            assertTrue("pm5 bwm $sub missing", Regex("""\{"$sub",\s*\w+,\s*IfBwm""").containsMatchIn(bwm))
        }
        // IfBwm gates on the capabilities bit the simulator sets.
        assertTrue(src("client/src/cmdparser.c").contains("return g_pm3_capabilities.compiled_with_bwm;"))
    }

    @Test fun pairingCommandsMatchUpstream() {
        val bwm = src("client/src/cmdbwm.c")
        // Subcommands the pairing wizard and help screen use.
        for (sub in listOf("pairing", "forget", "status", "on", "off")) {
            assertTrue("pm5 bwm ble $sub missing", Regex("""\{"$sub",\s*\w+,\s*IfBwm""").containsMatchIn(bwm))
        }
        val pairing = bwm.substringAfter("static int CmdBwmBlePairing").substringBefore("static int CmdBwmBleForget")
        assertTrue(pairing.contains("""arg_lit0(NULL, "on","""))
        assertTrue(pairing.contains("""arg_lit0(NULL, "off","""))
        assertTrue(pairing.contains("""arg_str0("k", "key","""))
        assertTrue("passkey length", pairing.contains("keylen == ${Pairing.PASSKEY_LENGTH}"))
        // The wizard watches for these lines to see whether the PM5 took the command.
        assertTrue(pairing.contains(Pairing.OUTPUT_RESTARTING))
        assertTrue(pairing.contains("the passkey must be exactly 6 digits"))
        val bleAction = bwm.substringAfter("static int ble_action").substringBefore("static int CmdBwmBleStatus")
        for (line in listOf("firmware built without the BWM link", "module refused or did not answer", "command timeout")) {
            assertTrue("client no longer prints '$line'", bleAction.contains(line))
            assertTrue(Pairing.OUTPUT_ERRORS.contains(line))
        }
        // Factory passkey the wizard and help text quote.
        assertTrue(bwm.contains("""memcmp(st->passkey, "${Pairing.FACTORY_PASSKEY}", 6)"""))
        val forget = bwm.substringAfter("static int CmdBwmBleForget").substringBefore("static int CmdBwmBleTxPower")
        assertTrue(forget.contains("""arg_lit0(NULL, "all","""))
        assertTrue(forget.contains("""arg_int0("i", "idx","""))
        // Every command the app types must parse the way it is written.
        assertEquals("pm5 bwm ble pairing --on -k 482913", Pairing.enablePairingCommand("482913"))
        assertTrue(pairing.contains(Pairing.DISABLE_COMMAND))
        assertTrue(forget.contains(Pairing.FORGET_ALL_COMMAND))
        assertTrue(bwm.contains(Pairing.STATUS_COMMAND))
    }

    // ---- part 2: compiled layout / IDs / CRC ----------------------------------------

    private fun c(key: String): String {
        val m = contract
        assumeTrue("no host C compiler; skipping compiled contract checks", m != null)
        return m!![key] ?: error("contract tool did not print $key")
    }

    @Test fun capabilitiesLayoutMatchesC() {
        assertEquals(Pm5Capabilities.pm5WithBwm().version.toString(), c("CAPABILITIES_VERSION"))
        assertEquals(Pm5Capabilities.SIZE.toString(), c("sizeof_capabilities"))
        val kotlin = Pm5Capabilities.pm5WithBwm().encode().joinToString("") { "%02x".format(it) }
        assertEquals(c("pm5_bwm_capabilities"), kotlin)
        assertEquals(Pm5Capabilities.pm5WithBwm().maxCmdDataSize.toString(), c("PM3_FPC_MAX_DATA"))
    }

    @Test fun framingConstantsMatchC() {
        assertEquals(Pm5Wire.CMD_PREAMBLE_SIZE.toString(), c("sizeof_cmd_preamble"))
        assertEquals(Pm5Wire.RESP_PREAMBLE_SIZE.toString(), c("sizeof_resp_preamble"))
        assertEquals("%08x".format(Pm5Wire.COMMANDNG_PREAMBLE_MAGIC), c("COMMANDNG_PREAMBLE_MAGIC"))
        assertEquals("%04x".format(Pm5Wire.COMMANDNG_POSTAMBLE_MAGIC), c("COMMANDNG_POSTAMBLE_MAGIC"))
        assertEquals("%08x".format(Pm5Wire.RESPONSENG_PREAMBLE_MAGIC), c("RESPONSENG_PREAMBLE_MAGIC"))
        assertEquals("%04x".format(Pm5Wire.RESPONSENG_POSTAMBLE_MAGIC), c("RESPONSENG_POSTAMBLE_MAGIC"))
    }

    @Test fun bwmBleStatusLayoutMatchesC() {
        assertEquals(BwmBleStatus.SIZE.toString(), c("sizeof_bwm_ble_status"))
        assertEquals(BwmBleStatus.BONDED_MAX.toString(), c("BWM_BLE_BONDED_MAX"))
        mapOf(
            "BWM_BLE_ACTION_STATUS" to Pm5Wire.BWM_BLE_ACTION_STATUS,
            "BWM_BLE_ACTION_ENABLE" to Pm5Wire.BWM_BLE_ACTION_ENABLE,
            "BWM_BLE_ACTION_PAIRING" to Pm5Wire.BWM_BLE_ACTION_PAIRING,
            "BWM_BLE_ACTION_KEY" to Pm5Wire.BWM_BLE_ACTION_KEY,
            "BWM_BLE_ACTION_FORGET" to Pm5Wire.BWM_BLE_ACTION_FORGET,
        ).forEach { (name, v) -> assertEquals(name, v.toString(), c(name)) }
        val sample = BwmBleStatus(
            bonding = true, passkey = "482913",
            bonded = listOf(byteArrayOf(1, 2, 3, 4, 5, 6, 1)),
        ).encode().joinToString("") { "%02x".format(it) }
        assertEquals(c("bwm_ble_status_sample"), sample)
    }

    @Test fun commandIdsMatchC() {
        mapOf(
            "CMD_PING" to Pm5Wire.CMD_PING,
            "CMD_CAPABILITIES" to Pm5Wire.CMD_CAPABILITIES,
            "CMD_VERSION" to Pm5Wire.CMD_VERSION,
            "CMD_DEBUG_PRINT_STRING" to Pm5Wire.CMD_DEBUG_PRINT_STRING,
            "CMD_PM5_BWM_BLE_NAME" to Pm5Wire.CMD_PM5_BWM_BLE_NAME,
            "CMD_PM5_BWM_POWERSAVE" to Pm5Wire.CMD_PM5_BWM_POWERSAVE,
            "CMD_PM5_BWM_GET_BATTERY" to Pm5Wire.CMD_PM5_BWM_GET_BATTERY,
            "CMD_PM5_BWM_BLE" to Pm5Wire.CMD_PM5_BWM_BLE,
        ).forEach { (name, id) -> assertEquals(name, "%04x".format(id), c(name)) }
        assertEquals("0", c("BWM_BLE_NAME_ACTION_GET"))
        assertEquals("0", c("BWM_POWERSAVE_ACTION_GET"))
        assertEquals(Pm5Wire.PM3_ENOTIMPL.toString(), c("PM3_ENOTIMPL"))
    }

    @Test fun crcMatchesC() {
        assertEquals(c("crc_a_0000"), "%04x".format(Pm5Wire.crcA(byteArrayOf(0, 0))))
        assertEquals(c("crc_a_1234"), "%04x".format(Pm5Wire.crcA(byteArrayOf(0x12, 0x34))))
        val pre = byteArrayOf('P'.code.toByte(), 'M'.code.toByte(), '3'.code.toByte(), 'a'.code.toByte(), 0x00, 0x80.toByte(), 0x09, 0x01)
        assertEquals(c("crc_a_ping_preamble"), "%04x".format(Pm5Wire.crcA(pre)))
    }
}
