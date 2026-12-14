package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.ble.Pairing
import io.github.lazaraus.pm5app.ble.Pairing.CommandOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PairingTest {

    @Test fun passkeyValidation() {
        assertTrue(Pairing.isValidPasskey("482913"))
        assertTrue(Pairing.isValidPasskey("000017"))
        for (bad in listOf("", "12345", "1234567", "12a456", " 48291", "４８２９１３")) {
            assertFalse("'$bad' accepted", Pairing.isValidPasskey(bad))
        }
    }

    @Test fun weakPasskeysAreRejected() {
        for (weak in listOf("123456", "000000", "999999", "012345", "234567", "987654", "543210", "12345")) {
            assertTrue("'$weak' not flagged", Pairing.isWeakPasskey(weak))
        }
        for (ok in listOf("482913", "135792", "112233", "123457")) {
            assertFalse("'$ok' flagged", Pairing.isWeakPasskey(ok))
        }
    }

    @Test fun generatedPasskeysAreValidStrongAndVaried() {
        val rnd = Random(42)
        val keys = List(500) { Pairing.generatePasskey(rnd) }
        keys.forEach { assertTrue(it, Pairing.isValidPasskey(it) && !Pairing.isWeakPasskey(it)) }
        assertTrue("too few distinct keys", keys.toSet().size > 490)
        // Leading zeros are allowed and kept.
        assertTrue(keys.any { it.startsWith("0") })
    }

    @Test fun enableCommandRequiresAValidPasskey() {
        assertEquals("pm5 bwm ble pairing --on -k 000917", Pairing.enablePairingCommand("000917"))
        assertThrows(IllegalArgumentException::class.java) { Pairing.enablePairingCommand("12345") }
        // Nothing can be smuggled onto the client's command line.
        assertThrows(IllegalArgumentException::class.java) { Pairing.enablePairingCommand("1;hw r") }
    }

    @Test fun staleBondNeedsAnEstablishedConnectionAndAPhoneBond() {
        // PM5 off / out of range: connects never succeed, so no stale-bond verdict.
        assertFalse(Pairing.isStaleBond(phoneBonded = true, status = 133, dropsAfterConnect = 0))
        // Key rejected by the PM5.
        for (status in listOf(5, 6, 15, 61, 137)) {
            assertTrue("status $status", Pairing.isStaleBond(phoneBonded = true, status = status, dropsAfterConnect = 0))
        }
        // Repeated drops right after connecting.
        assertFalse(Pairing.isStaleBond(true, 19, 1))
        assertTrue(Pairing.isStaleBond(true, 19, Pairing.STALE_BOND_DROPS))
        // No bond on the phone: the app pairs normally instead.
        assertFalse(Pairing.isStaleBond(phoneBonded = false, status = 5, dropsAfterConnect = 5))
    }

    @Test fun commandOutcomeFromClientOutput() {
        assertEquals(CommandOutcome.Pending, Pairing.commandOutcome(""))
        assertEquals(CommandOutcome.Pending, Pairing.commandOutcome("[usb|socket] pm3 --> pm5 bwm ble pairing --on -k 482913\n"))
        val ok = """
            [usb|socket] pm3 --> pm5 bwm ble pairing --on -k 482913
            [=] BLE................ on
            [=] Pairing............. required, passkey 482913
            [=] The BLE stack is restarting, a connected client is dropped
        """.trimIndent()
        assertEquals(CommandOutcome.Accepted, Pairing.commandOutcome(ok))
        assertEquals(
            CommandOutcome.Failed("[!] firmware built without the BWM link"),
            Pairing.commandOutcome("pm3 --> pm5 bwm ble pairing --on -k 482913\n  [!] firmware built without the BWM link\n"),
        )
        assertEquals(
            CommandOutcome.Failed("[-] module refused or did not answer (timeout)"),
            Pairing.commandOutcome("[-] module refused or did not answer (timeout)"),
        )
        assertEquals(CommandOutcome.Failed("[!] command timeout"), Pairing.commandOutcome("[!] command timeout"))
    }
}
