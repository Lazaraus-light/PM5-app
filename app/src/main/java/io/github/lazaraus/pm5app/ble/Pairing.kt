package io.github.lazaraus.pm5app.ble

import java.security.SecureRandom
import java.util.Random

/**
 * BWM pairing rules, kept free of Android types so they can be unit-tested.
 *
 * Upstream behaviour (client/src/cmdbwm.c, `pm5 bwm ble …`):
 *  - pairing is off by default: anyone in range can connect;
 *  - `pairing --on -k <6 digits>` requires LE Secure Connections pairing with
 *    a static passkey (factory 123456) and restarts the BWM's BLE stack, which
 *    drops the connected client;
 *  - `forget` removes bonded devices from the module.
 */
object Pairing {
    const val FACTORY_PASSKEY = "123456"
    const val PASSKEY_LENGTH = 6

    const val STATUS_COMMAND = "pm5 bwm ble status"
    const val FORGET_ALL_COMMAND = "pm5 bwm ble forget --all"
    const val DISABLE_COMMAND = "pm5 bwm ble pairing --off"

    /** Lines the client prints after `pm5 bwm ble pairing`. */
    const val OUTPUT_RESTARTING = "The BLE stack is restarting"
    val OUTPUT_ERRORS = listOf(
        "firmware built without the BWM link",
        "module refused or did not answer",
        "command timeout",
        "the passkey must be exactly 6 digits",
    )

    /**
     * HCI / GATT status codes that mean the link's stored keys were rejected:
     * 5 authentication failure / insufficient authentication, 6 PIN or key
     * missing, 15 insufficient encryption, 61 (0x3D) MIC failure, 137 GATT_AUTH_FAIL.
     */
    val AUTH_FAILURE_STATUSES = setOf(5, 6, 15, 61, 137)

    /** Drops after a successful connect, before the pipe was ready, that point to a stale bond. */
    const val STALE_BOND_DROPS = 2

    fun isValidPasskey(s: String) = s.length == PASSKEY_LENGTH && s.all { it in '0'..'9' }

    /** Factory key, one repeated digit, or a run like 012345 / 987654. */
    fun isWeakPasskey(s: String): Boolean {
        if (!isValidPasskey(s)) return true
        if (s == FACTORY_PASSKEY || s.toSet().size == 1) return true
        val steps = s.zipWithNext { a, b -> b - a }.toSet()
        return steps == setOf(1) || steps == setOf(-1)
    }

    fun generatePasskey(random: Random = SecureRandom()): String {
        while (true) {
            val s = (0 until PASSKEY_LENGTH).joinToString("") { random.nextInt(10).toString() }
            if (!isWeakPasskey(s)) return s
        }
    }

    fun enablePairingCommand(passkey: String): String {
        require(isValidPasskey(passkey)) { "passkey must be $PASSKEY_LENGTH digits" }
        return "pm5 bwm ble pairing --on -k $passkey"
    }

    /**
     * True when the phone holds a bond for the PM5 that the PM5 no longer
     * accepts (its bond list was cleared, the BWM was reflashed, …). Only
     * failures *after* a connection was established count: a PM5 that is off or
     * out of range never gets that far, so it is never mistaken for a stale bond.
     */
    fun isStaleBond(phoneBonded: Boolean, status: Int, dropsAfterConnect: Int): Boolean =
        phoneBonded && (status in AUTH_FAILURE_STATUSES || dropsAfterConnect >= STALE_BOND_DROPS)

    /** What the client printed after a `pairing` command, newest output last. */
    sealed interface CommandOutcome {
        data object Pending : CommandOutcome
        data object Accepted : CommandOutcome
        data class Failed(val line: String) : CommandOutcome
    }

    fun commandOutcome(transcriptSinceCommand: String): CommandOutcome {
        if (transcriptSinceCommand.contains(OUTPUT_RESTARTING)) return CommandOutcome.Accepted
        val err = transcriptSinceCommand.lineSequence()
            .firstOrNull { line -> OUTPUT_ERRORS.any { line.contains(it, ignoreCase = true) } }
        return if (err != null) CommandOutcome.Failed(err.trim()) else CommandOutcome.Pending
    }
}
