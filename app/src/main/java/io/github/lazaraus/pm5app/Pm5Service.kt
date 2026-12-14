package io.github.lazaraus.pm5app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import io.github.lazaraus.pm5app.ble.BwmBleLink
import io.github.lazaraus.pm5app.bridge.ClientBridge
import io.github.lazaraus.pm5app.client.ClientRuntime
import io.github.lazaraus.pm5app.power.CpuSampler
import io.github.lazaraus.pm5app.power.PowerPolicy
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread

/**
 * Owns the transport (BLE link + client bridge, or a direct Wi-Fi port) and
 * the proxmark3 client session, so both survive the UI going to background.
 */
class Pm5Service : Service(), BwmBleLink.Listener {

    enum class Mode { NONE, BLE, WIFI, OFFLINE }

    data class Status(
        val mode: Mode,
        val linkState: BwmBleLink.State?,
        val detail: String,
        val target: String?,
        val clientRunning: Boolean,
        val preparing: Boolean,
        /** BLE only: a pairing problem that stopped the link from retrying. */
        val problem: BwmBleLink.Problem? = null,
        /** BLE only: the device's address. */
        val address: String? = null,
        /** Current power level; null when not connected. */
        val power: PowerPolicy.Level? = null,
    ) {
        val bleReady get() = mode == Mode.BLE && linkState == BwmBleLink.State.READY
    }

    interface Ui {
        fun onStatus(status: Status)
        fun onSessionChanged(session: TerminalSession?)
        /** Terminal callbacks forwarded from the running session. */
        val sessionClient: TerminalSessionClient
    }

    inner class LocalBinder : Binder() { val service get() = this@Pm5Service }

    companion object {
        private const val TAG = "Pm5Service"
        private const val CHANNEL = "connection"
        private const val NOTIF_ID = 1
        const val ACTION_DISCONNECT = "io.github.lazaraus.pm5app.DISCONNECT"
        private const val POLL_MS = 2_000L
        /** Safety net only: the poll renews the wake lock while busy and releases it after. */
        private const val WAKE_LOCK_TIMEOUT_MS = 60_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var link: BwmBleLink
    private var bridge: ClientBridge? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // ---- power (#15): full speed only while something is happening -------------
    private val power = PowerPolicy()
    private var cpuPid = 0
    private var cpuTicks = 0L
    private var cpuAt = 0L
    private val ticksPerSecond by lazy { runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L) }
    private val poll = object : Runnable {
        override fun run() {
            sampleClientCpu()
            evaluatePower()
            main.postDelayed(this, POLL_MS)
        }
    }

    var session: TerminalSession? = null; private set
    var status = Status(Mode.NONE, null, "not connected", null, clientRunning = false, preparing = false); private set
    private var clientPort: String? = null

    var ui: Ui? = null
        set(value) { field = value; value?.onStatus(status) }

    /** Extra status observers (e.g. the pairing wizard), called on the main thread. */
    private val listeners = CopyOnWriteArraySet<(Status) -> Unit>()

    fun addStatusListener(l: (Status) -> Unit) { listeners.add(l); l(status) }
    fun removeStatusListener(l: (Status) -> Unit) { listeners.remove(l) }

    /** Whether the phone holds a Bluetooth bond with the current BLE device. */
    val phoneBonded get() = link.phoneBonded

    override fun onCreate() {
        super.onCreate()
        link = BwmBleLink(applicationContext, this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onBind(intent: Intent): IBinder = LocalBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) disconnect()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        disconnect()
        link.shutdown()
        super.onDestroy()
    }

    // ---- public API (main thread) -----------------------------------------

    fun connectBle(address: String, name: String) {
        disconnect()
        bridge = ClientBridge { activity(); link.send(it) }
        clientPort = bridge!!.clientPort
        update(Mode.BLE, BwmBleLink.State.CONNECTING, "connecting", "$name ($address)", address)
        goForeground()
        link.connect(address)
    }

    fun connectWifi(hostPort: String) {
        disconnect()
        clientPort = "tcp:$hostPort"
        update(Mode.WIFI, null, "starting client", hostPort)
        goForeground()
        startClient()
    }

    fun startOffline() {
        disconnect()
        clientPort = null
        update(Mode.OFFLINE, null, "no device", null)
        goForeground()
        startClient()
    }

    /** Start (or restart) the client for the current transport. */
    fun restartClient() {
        if (status.mode == Mode.NONE) return
        if (status.mode == Mode.BLE && link.state != BwmBleLink.State.READY) return
        stopClient()
        startClient()
    }

    /**
     * Type a command into the running client, as if entered at its prompt.
     * Returns false when no client is running.
     */
    fun runCommand(command: String): Boolean {
        val s = session?.takeIf { it.isRunning } ?: return false
        s.write(command + "\r")
        return true
    }

    /** Text the client has printed so far (scrollback and screen). */
    fun transcript(): String = session?.emulator?.screen?.transcriptText ?: ""

    fun disconnect() {
        stopClient()
        bridge?.close()
        bridge = null
        link.disconnect()
        clientPort = null
        main.removeCallbacks(poll)
        power.reset()
        cpuPid = 0
        update(Mode.NONE, null, "not connected", null)
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- client session ----------------------------------------------------

    private fun startClient() {
        if (session?.isRunning == true) return
        status = status.copy(preparing = true)
        publish()
        val port = clientPort
        val mode = status.mode
        thread(name = "pm3-assets") {
            val err = runCatching { ClientRuntime.ensureAssets(applicationContext) }.exceptionOrNull()
            main.post {
                status = status.copy(preparing = false)
                if (status.mode != mode || clientPort != port) { publish(); return@post } // transport changed meanwhile
                if (err != null) {
                    Log.e(TAG, "asset extraction failed", err)
                    status = status.copy(detail = "could not prepare client files: ${err.message}")
                    publish()
                    return@post
                }
                val s = ClientRuntime.newSession(this, port, sessionProxy)
                session = s
                ui?.onSessionChanged(s)
                // No visible terminal yet? Start the process with a default size;
                // the view resizes it when it attaches.
                main.post { if (s.emulator == null) s.initializeEmulator(80, 40, 12, 24) }
                status = status.copy(clientRunning = true)
                publish()
            }
        }
    }

    private fun stopClient() {
        session?.finishIfRunning()
        session = null
        ui?.onSessionChanged(null)
        status = status.copy(clientRunning = false)
    }

    private val sessionProxy = object : TerminalSessionClient {
        override fun onTextChanged(s: TerminalSession) {
            activity()
            ui?.sessionClient?.onTextChanged(s)
        }
        override fun onTitleChanged(s: TerminalSession) { ui?.sessionClient?.onTitleChanged(s) }
        override fun onSessionFinished(s: TerminalSession) {
            if (s === session) {
                status = status.copy(clientRunning = false, detail = "client exited (code ${s.exitStatus})")
                publish()
            }
            ui?.sessionClient?.onSessionFinished(s)
        }
        override fun onCopyTextToClipboard(s: TerminalSession, text: String) { ui?.sessionClient?.onCopyTextToClipboard(s, text) }
        override fun onPasteTextFromClipboard(s: TerminalSession?) { ui?.sessionClient?.onPasteTextFromClipboard(s) }
        override fun onBell(s: TerminalSession) { ui?.sessionClient?.onBell(s) }
        override fun onColorsChanged(s: TerminalSession) { ui?.sessionClient?.onColorsChanged(s) }
        override fun onTerminalCursorStateChange(state: Boolean) { ui?.sessionClient?.onTerminalCursorStateChange(state) }
        override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
        override fun logError(tag: String?, message: String?) { Log.e(tag, message ?: "") }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message ?: "") }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message ?: "") }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    }

    // ---- BLE link callbacks (BLE thread) -------------------------------------

    override fun onLinkData(data: ByteArray) {
        activity()
        bridge?.toClient(data)
    }

    override fun onLinkProblem(problem: BwmBleLink.Problem) {
        main.post {
            if (status.mode != Mode.BLE) return@post
            status = status.copy(problem = problem)
            publish()
        }
    }

    override fun onLinkState(state: BwmBleLink.State, detail: String) {
        main.post {
            if (status.mode != Mode.BLE) return@post
            val problem = if (state == BwmBleLink.State.READY) null else status.problem
            status = status.copy(linkState = state, detail = detail, problem = problem)
            publish()
            // The client is started once the GATT pipe is up; on a later
            // reconnect the running client simply resumes over the same socket.
            if (state == BwmBleLink.State.READY && session?.isRunning != true) startClient()
        }
    }

    // ---- plumbing ------------------------------------------------------------

    private fun update(mode: Mode, linkState: BwmBleLink.State?, detail: String, target: String?, address: String? = null) {
        status = Status(
            mode, linkState, detail, target, session?.isRunning == true, preparing = false,
            address = address, power = if (mode == Mode.NONE) null else status.power,
        )
        publish()
    }

    /** Something happened (any thread). Raises power at once instead of at the next poll. */
    private fun activity() {
        if (power.touch(SystemClock.elapsedRealtime())) main.post { evaluatePower() }
    }

    /** Long local computations (e.g. `hf mf hardnested`) send nothing over the link. */
    private fun sampleClientCpu() {
        val pid = session?.takeIf { it.isRunning }?.pid ?: 0
        if (pid <= 0) { cpuPid = 0; return }
        val ticks = runCatching { File("/proc/$pid/stat").readText() }.getOrNull()?.let(CpuSampler::cpuTicks) ?: return
        val now = SystemClock.elapsedRealtime()
        if (pid == cpuPid) {
            val percent = CpuSampler.percent(cpuTicks, ticks, now - cpuAt, ticksPerSecond)
            if (power.cpuBusy(percent)) power.touch(now)
        }
        cpuPid = pid; cpuTicks = ticks; cpuAt = now
    }

    /** Apply the current level to the BLE interval, the wake lock and the UI (main thread). */
    private fun evaluatePower() {
        if (status.mode == Mode.NONE) return
        val level = power.level(SystemClock.elapsedRealtime())
        if (level == PowerPolicy.Level.ACTIVE) {
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) // renews the timeout
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        if (level == status.power) return
        Log.i(TAG, "power $level")
        link.setPower(
            when (level) {
                PowerPolicy.Level.ACTIVE -> BwmBleLink.Power.HIGH
                PowerPolicy.Level.IDLE -> BwmBleLink.Power.BALANCED
                PowerPolicy.Level.DORMANT -> BwmBleLink.Power.LOW
            },
        )
        status = status.copy(power = level)
        publish()
    }

    private fun publish() {
        ui?.onStatus(status)
        listeners.forEach { it(status) }
        if (status.mode != Mode.NONE) {
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification()) }
        }
    }

    private fun goForeground() {
        ContextCompat.startForegroundService(this, Intent(this, Pm5Service::class.java))
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            // e.g. Wi-Fi/offline use without Bluetooth permission granted: keep
            // running as a plain started service.
            Log.w(TAG, "startForeground failed: $e")
        }
        if (wakeLock == null) {
            // Held only while busy (see evaluatePower), so an idle connection lets the phone sleep.
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pm5app:link")
                .apply { setReferenceCounted(false) }
        }
        // Connecting and the client's start-up are busy; start at full speed.
        power.touch(SystemClock.elapsedRealtime())
        main.removeCallbacks(poll)
        main.post(poll)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, Pm5Service::class.java).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = when (status.mode) {
            Mode.BLE -> getString(R.string.notif_ble, status.target ?: "")
            Mode.WIFI -> getString(R.string.notif_wifi, status.target ?: "")
            else -> getString(R.string.notif_offline)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pm5)
            .setContentTitle(title)
            .setContentText(status.detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.disconnect), stop)
            .build()
    }
}
