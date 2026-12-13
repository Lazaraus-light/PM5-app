package io.github.lazaraus.pm5app.bridge

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.util.Log
import java.io.IOException
import java.security.SecureRandom

/**
 * Byte pipe between the proxmark3 client process and the BLE link.
 *
 * The client natively supports `-p socket:<name>`, which connects to an
 * abstract-namespace unix socket: exactly what [LocalServerSocket] provides.
 * Only peers with our own uid (i.e. the client we spawned) are accepted, so
 * other apps on the phone cannot talk to the Proxmark through this bridge.
 */
class ClientBridge(private val toDevice: (ByteArray) -> Unit) {

    companion object { private const val TAG = "ClientBridge" }

    val socketName: String = "pm5app." + ByteArray(8).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    /** Port argument for the proxmark3 client. */
    val clientPort: String get() = "socket:$socketName"

    private val server = LocalServerSocket(socketName)
    private val lock = Any()
    @Volatile private var peer: LocalSocket? = null
    @Volatile private var closed = false

    private val acceptThread = Thread({ acceptLoop() }, "bridge-accept").apply { isDaemon = true; start() }

    private fun acceptLoop() {
        while (!closed) {
            val s = try { server.accept() } catch (e: IOException) { if (!closed) Log.w(TAG, "accept: $e"); return }
            if (closed) { runCatching { s.close() }; return }
            val uid = runCatching { s.peerCredentials.uid }.getOrDefault(-1)
            if (uid != Process.myUid()) {
                Log.w(TAG, "rejected connection from uid $uid")
                runCatching { s.close() }
                continue
            }
            synchronized(lock) {
                peer?.let { runCatching { it.close() } } // a restarted client replaces the old one
                peer = s
            }
            Thread({ readLoop(s) }, "bridge-rx").apply { isDaemon = true; start() }
        }
    }

    private fun readLoop(s: LocalSocket) {
        val buf = ByteArray(4096)
        try {
            val input = s.inputStream
            while (!closed) {
                val n = input.read(buf)
                if (n <= 0) break
                toDevice(buf.copyOf(n))
            }
        } catch (_: IOException) {
        } finally {
            synchronized(lock) { if (peer === s) peer = null }
            runCatching { s.close() }
        }
    }

    /** Bytes from the Proxmark to the client. */
    fun toClient(data: ByteArray) {
        synchronized(lock) {
            val p = peer ?: return
            try { p.outputStream.write(data) } catch (e: IOException) { Log.w(TAG, "write to client: $e") }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        synchronized(lock) { peer?.let { runCatching { it.close() } }; peer = null }
        // LocalServerSocket.close() does not unblock accept() on all Android
        // versions: poke it with a throwaway connection first.
        runCatching { LocalSocket().use { it.connect(LocalSocketAddress(socketName)) } }
        runCatching { server.close() }
        acceptThread.interrupt()
    }
}
