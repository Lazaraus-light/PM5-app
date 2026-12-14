package io.github.lazaraus.pm5app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * BLE transport to the Proxmark5 Battery Wireless Module (BWM).
 *
 * The BWM exposes a Nordic-style "SPP over GATT" byte pipe (same profile the
 * upstream client's native Linux/macOS BLE transports use):
 *   service 0xAE86, characteristic 0xAE88 - write-without-response = host->PM5,
 *   notifications = PM5->host. Payload is the raw proxmark3 NG/MIX frame stream.
 *
 * All GATT state changes run on a private HandlerThread; outgoing bytes are
 * written by a dedicated thread that waits for each write's completion
 * callback (Android allows only one outstanding GATT operation).
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_CONNECT before use
class BwmBleLink(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onLinkState(state: State, detail: String)
        fun onLinkData(data: ByteArray)
        /** The link stopped retrying because of a pairing problem the user must fix. */
        fun onLinkProblem(problem: Problem) {}
    }

    enum class State { DISCONNECTED, CONNECTING, READY }

    enum class Problem {
        /** The phone has a bond the PM5 no longer accepts: forget it on the phone and pair again. */
        STALE_BOND,
        /** Pairing was cancelled or the passkey was wrong. */
        PAIRING_FAILED,
    }

    /**
     * How fast the BLE connection runs. HIGH (7.5-15 ms interval) is what bulk transfers need,
     * but keeps the phone's radio busy; LOW (100-125 ms, latency 2) is enough to notice the next
     * command. Mapped to Android's connection priorities, which the PM5 accepts or adjusts.
     */
    enum class Power(val priority: Int) {
        HIGH(BluetoothGatt.CONNECTION_PRIORITY_HIGH),
        BALANCED(BluetoothGatt.CONNECTION_PRIORITY_BALANCED),
        LOW(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER),
    }

    companion object {
        private const val TAG = "BwmBleLink"
        val SERVICE_UUID: UUID = BwmProtocol.SERVICE_UUID
        val DATA_UUID: UUID = BwmProtocol.DATA_UUID
        private val CCCD_UUID: UUID = BwmProtocol.CCCD_UUID
        private const val DESIRED_MTU = BwmProtocol.DESIRED_MTU
        private const val WRITE_TIMEOUT_MS = 3000L
        private const val MAX_RECONNECT_ATTEMPTS = 20
    }

    private val thread = HandlerThread("bwm-ble").apply { start() }
    private val handler = Handler(thread.looper)
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    @Volatile var state: State = State.DISCONNECTED; private set
    @Volatile var deviceAddress: String? = null; private set
    @Volatile var mtu: Int = BwmProtocol.DEFAULT_MTU; private set

    private var gatt: BluetoothGatt? = null
    private var dataChar: BluetoothGattCharacteristic? = null
    private var userDisconnect = false
    private var reconnectAttempts = 0
    private var bondReceiverRegistered = false
    private var cccdRetriedAfterBond = false
    private var connectedThisAttempt = false
    private var dropsAfterConnect = 0
    private var bondingStarted = false
    private var wantedPower = Power.HIGH
    private var appliedPower: Power? = null

    /** Ask for a connection speed. Applied now if ready, otherwise as soon as the link is. */
    fun setPower(power: Power) = handler.post {
        wantedPower = power
        applyPower()
    }

    private fun applyPower() {
        val g = gatt ?: return
        if (state != State.READY || appliedPower == wantedPower) return
        // Only one request may be pending in the stack; if it's refused, the next call retries.
        if (g.requestConnectionPriority(wantedPower.priority)) {
            appliedPower = wantedPower
            Log.i(TAG, "connection priority $wantedPower")
        }
    }

    // ---- TX path ----------------------------------------------------------
    private val txQueue = LinkedBlockingQueue<ByteArray>()
    private val writeDone = Semaphore(0)
    @Volatile private var lastWriteStatus = BluetoothGatt.GATT_SUCCESS
    @Volatile private var closed = false
    private val writer = Thread({ writerLoop() }, "bwm-ble-tx").apply { isDaemon = true; start() }

    /** Queue bytes for the PM5. Dropped (with a log line) when the link is not ready. */
    fun send(data: ByteArray) {
        if (state != State.READY) {
            Log.w(TAG, "dropping ${data.size} bytes: link not ready")
            return
        }
        txQueue.offer(data)
    }

    private fun writerLoop() {
        while (!closed) {
            val data = try { txQueue.take() } catch (_: InterruptedException) { return }
            var off = 0
            while (off < data.size && !closed) {
                val g = gatt
                val ch = dataChar
                if (state != State.READY || g == null || ch == null) break
                val chunkLen = minOf(BwmProtocol.payloadSize(mtu), data.size - off)
                val chunk = data.copyOfRange(off, off + chunkLen)
                writeDone.drainPermits()
                if (!writeChunk(g, ch, chunk)) {
                    // Stack busy: back off briefly and retry the same chunk.
                    try { Thread.sleep(5) } catch (_: InterruptedException) { return }
                    continue
                }
                try {
                    if (!writeDone.tryAcquire(WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) Log.w(TAG, "write callback timeout")
                    else if (lastWriteStatus != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "write status $lastWriteStatus")
                } catch (_: InterruptedException) { return }
                off += chunkLen
            }
        }
    }

    private fun writeChunk(g: BluetoothGatt, ch: BluetoothGattCharacteristic, chunk: ByteArray): Boolean {
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(ch, chunk, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                ch.writeType = type
                ch.value = chunk
                g.writeCharacteristic(ch)
            }
        }
    }

    // ---- connection management -------------------------------------------

    fun connect(address: String) = handler.post {
        userDisconnect = false
        reconnectAttempts = 0
        dropsAfterConnect = 0
        deviceAddress = address
        openGatt()
    }

    fun disconnect() = handler.post {
        userDisconnect = true
        handler.removeCallbacksAndMessages(null)
        closeGatt()
        setState(State.DISCONNECTED, "disconnected")
    }

    fun shutdown() {
        disconnect()
        handler.post {
            closed = true
            writer.interrupt()
            if (bondReceiverRegistered) runCatching { context.unregisterReceiver(bondReceiver) }
            thread.quitSafely()
        }
    }

    private fun openGatt() {
        val address = deviceAddress ?: return
        val device = adapter?.takeIf { it.isEnabled }?.getRemoteDevice(address)
        if (device == null) {
            setState(State.DISCONNECTED, "Bluetooth is off")
            return
        }
        closeGatt()
        cccdRetriedAfterBond = false
        connectedThisAttempt = false
        bondingStarted = false
        setState(State.CONNECTING, if (reconnectAttempts == 0) "connecting to $address" else "reconnecting ($reconnectAttempts)")
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun closeGatt() {
        dataChar = null
        txQueue.clear()
        writeDone.release()
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
        mtu = BwmProtocol.DEFAULT_MTU
        appliedPower = null // a new connection starts at the stack's default
    }

    private fun scheduleReconnect(reason: String) {
        if (userDisconnect) return
        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            setState(State.DISCONNECTED, "$reason - gave up after $reconnectAttempts attempts")
            return
        }
        reconnectAttempts++
        val delay = minOf(1000L * reconnectAttempts, 5000L)
        setState(State.CONNECTING, "$reason - retrying in ${delay / 1000}s")
        handler.postDelayed({ openGatt() }, delay)
    }

    /** Whether the phone holds a bond for the current device. */
    val phoneBonded: Boolean
        get() = runCatching {
            deviceAddress?.let { adapter?.getRemoteDevice(it)?.bondState == BluetoothDevice.BOND_BONDED }
        }.getOrNull() == true

    /** Stop retrying and report a problem only the user can fix. */
    private fun giveUp(problem: Problem, detail: String) {
        userDisconnect = true
        handler.removeCallbacksAndMessages(null)
        closeGatt()
        setState(State.DISCONNECTED, detail)
        listener.onLinkProblem(problem)
    }

    private fun setState(s: State, detail: String) {
        state = s
        Log.i(TAG, "$s: $detail")
        listener.onLinkState(s, detail)
    }

    private fun enableNotifications(g: BluetoothGatt) {
        val ch = dataChar ?: return
        if (!g.setCharacteristicNotification(ch, true)) {
            fail(g, "cannot enable notifications")
            return
        }
        val cccd = ch.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            fail(g, "BWM characteristic AE88 has no CCCD")
            return
        }
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { cccd.value = value; g.writeDescriptor(cccd) }
        }
        if (!ok) fail(g, "cannot write CCCD")
    }

    private fun fail(g: BluetoothGatt, why: String) {
        Log.e(TAG, why)
        g.disconnect() // onConnectionStateChange will schedule a reconnect
        setState(State.CONNECTING, why)
    }

    /** BWM can be configured (`pm5 bwm ble pairing`) to require a passkey. */
    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            if (dev?.address != deviceAddress) return
            val bs = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            handler.post {
                val g = gatt ?: return@post
                when (bs) {
                    BluetoothDevice.BOND_BONDED -> enableNotifications(g)
                    BluetoothDevice.BOND_NONE ->
                        if (bondingStarted) giveUp(Problem.PAIRING_FAILED, "pairing failed or was cancelled")
                        else fail(g, "pairing removed")
                }
            }
        }
    }

    private fun startBonding(g: BluetoothGatt) {
        if (!bondReceiverRegistered) {
            ContextCompat.registerReceiver(
                context, bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )
            bondReceiverRegistered = true
        }
        if (g.device.bondState == BluetoothDevice.BOND_BONDED) {
            // Already bonded, yet the PM5 still refuses the link: its copy of the keys is gone.
            giveUp(Problem.STALE_BOND, "the PM5 no longer accepts this phone's pairing")
            return
        }
        bondingStarted = true
        setState(State.CONNECTING, "pairing - enter the PM5 passkey when Android asks")
        if (g.device.bondState != BluetoothDevice.BOND_BONDING) g.device.createBond()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (g != gatt) { g.close(); return@post }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    connectedThisAttempt = true
                    setState(State.CONNECTING, "connected, negotiating MTU")
                    if (!g.requestMtu(DESIRED_MTU)) g.discoverServices()
                    // Some stacks never call back onMtuChanged; fall back to discovery.
                    handler.postDelayed({ if (gatt == g && dataChar == null && mtu == BwmProtocol.DEFAULT_MTU) g.discoverServices() }, 2000)
                } else {
                    val was = state
                    if (was != State.READY && connectedThisAttempt) dropsAfterConnect++
                    if (!userDisconnect && was != State.READY && !bondingStarted &&
                        Pairing.isStaleBond(phoneBonded, status, dropsAfterConnect)
                    ) {
                        giveUp(Problem.STALE_BOND, "the PM5 no longer accepts this phone's pairing (status $status)")
                        return@post
                    }
                    closeGatt()
                    if (userDisconnect) setState(State.DISCONNECTED, "disconnected")
                    else scheduleReconnect(if (was == State.READY) "link lost (status $status)" else "connect failed (status $status)")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            handler.post {
                if (g != gatt) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                Log.i(TAG, "MTU $newMtu (status $status)")
                if (dataChar == null) g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            handler.post {
                if (g != gatt || dataChar != null) return@post
                val ch = g.getService(SERVICE_UUID)?.getCharacteristic(DATA_UUID)
                if (status != BluetoothGatt.GATT_SUCCESS || ch == null) {
                    fail(g, "BWM service AE86 / characteristic AE88 not found")
                    return@post
                }
                dataChar = ch
                enableNotifications(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            handler.post {
                if (g != gatt || d.uuid != CCCD_UUID) return@post
                when (status) {
                    BluetoothGatt.GATT_SUCCESS -> {
                        reconnectAttempts = 0
                        dropsAfterConnect = 0
                        setState(State.READY, "ready (MTU $mtu)")
                        applyPower()
                    }
                    BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
                    BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION, 137 /* GATT_AUTH_FAIL */ -> {
                        if (cccdRetriedAfterBond) fail(g, "authentication failed (status $status)")
                        else { cccdRetriedAfterBond = true; startBonding(g) }
                    }
                    else -> fail(g, "enabling notifications failed (status $status)")
                }
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            lastWriteStatus = status
            writeDone.release()
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == DATA_UUID && value.isNotEmpty()) listener.onLinkData(value)
        }

        // API < 33
        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val v = c.value ?: return
            if (c.uuid == DATA_UUID && v.isNotEmpty()) listener.onLinkData(v.copyOf())
        }
    }
}
