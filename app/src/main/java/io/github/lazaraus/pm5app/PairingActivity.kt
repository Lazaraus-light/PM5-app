package io.github.lazaraus.pm5app

import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import io.github.lazaraus.pm5app.ble.BwmBleLink
import io.github.lazaraus.pm5app.ble.BwmScanner
import io.github.lazaraus.pm5app.ble.FoundDevice
import io.github.lazaraus.pm5app.ble.Pairing
import io.github.lazaraus.pm5app.databinding.ActivityPairingBinding

/**
 * Step-by-step Bluetooth pairing with a Proxmark5 BWM. Shown on first start and
 * from the menu (Pair / re-pair). It also repairs a stale bond: when the PM5 has
 * forgotten this phone, the phone's old bond must be removed before pairing again.
 */
class PairingActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_FIRST_RUN = "first_run"
        private const val EXTRA_ADDRESS = "address"
        private const val EXTRA_NAME = "name"
        private const val TOTAL_STEPS = 6
        private const val SCAN_HINT_MS = 15_000L
        private const val COMMAND_TIMEOUT_MS = 20_000L
        private const val BOND_TIMEOUT_MS = 90_000L
        private const val POLL_MS = 500L

        fun intent(ctx: Context, firstRun: Boolean = false, address: String? = null, name: String? = null) =
            Intent(ctx, PairingActivity::class.java)
                .putExtra(EXTRA_FIRST_RUN, firstRun)
                .putExtra(EXTRA_ADDRESS, address)
                .putExtra(EXTRA_NAME, name)
    }

    private enum class Step(val number: Int) {
        WELCOME(1), PERMISSIONS(2), FIND(3), FORGET_OLD(3), CONNECT(4), SECURE(5), SECURING(5), DONE(6)
    }

    private lateinit var b: ActivityPairingBinding
    private lateinit var prefs: AppPrefs
    private val main = Handler(Looper.getMainLooper())

    private var firstRun = false
    private var step = Step.WELCOME
    private var device: FoundDevice? = null

    private var service: Pm5Service? = null
    private var pendingConnect = false

    private var scanner: BwmScanner? = null
    private var found: List<FoundDevice> = emptyList()

    private var passkey: String? = null
    private var changingPasskey = false
    private var transcriptMark = 0
    private var commandAccepted = false
    private var droppedAfterAccept = false
    private var stepStartedAt = 0L

    // ---- service ------------------------------------------------------------------

    private val statusListener: (Pm5Service.Status) -> Unit = { onStatus(it) }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as Pm5Service.LocalBinder).service
            service = s
            s.addStatusListener(statusListener)
            if (pendingConnect) startConnect()
        }

        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, Pm5Service::class.java), conn, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        service?.removeStatusListener(statusListener)
        runCatching { unbindService(conn) }
        service = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Back from Bluetooth settings: continue once the old bond is gone.
        val d = device
        if (step == Step.FORGET_OLD && d != null && !BleAccess.phoneBonded(this, d.address)) {
            Toast.makeText(this, R.string.forget_removed, Toast.LENGTH_SHORT).show()
            go(Step.CONNECT)
        }
        if (step == Step.PERMISSIONS && BleAccess.granted(this) && BleAccess.bluetoothOn(this)) go(afterPermissions())
    }

    override fun onDestroy() {
        stopScan()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- lifecycle ----------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityPairingBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = AppPrefs(this)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        firstRun = intent.getBooleanExtra(EXTRA_FIRST_RUN, false)
        intent.getStringExtra(EXTRA_ADDRESS)?.let { addr ->
            device = FoundDevice(addr, intent.getStringExtra(EXTRA_NAME) ?: prefs.lastName, null, false)
        }

        b.toolbar.setNavigationOnClickListener { close() }
        b.btnHelp.setOnClickListener { startActivity(Intent(this, PairingHelpActivity::class.java)) }
        b.btnNewPasskey.setOnClickListener { setPasskey(Pairing.generatePasskey()) }
        b.passkeyInput.doAfterTextChanged { b.passkeyLayout.error = null }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (step) {
                    Step.PERMISSIONS, Step.FIND -> go(Step.WELCOME)
                    Step.FORGET_OLD, Step.CONNECT -> if (service?.status?.bleReady != true) go(Step.FIND) else close()
                    else -> close()
                }
            }
        })
        go(Step.WELCOME)
    }

    private fun close() {
        if (firstRun && !prefs.onboardingDone) {
            prefs.onboardingDone = true
            Toast.makeText(this, R.string.pair_later_toast, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    // ---- permissions -----------------------------------------------------------------------

    private var permissionDenied = false

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permissionDenied = res.filterKeys(BleAccess::isRequired).values.any { !it }
        if (!permissionDenied && !BleAccess.bluetoothOn(this)) requestBluetoothOn()
        else if (!permissionDenied) go(afterPermissions())
        else render()
    }

    private val enableBtLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BleAccess.bluetoothOn(this)) go(afterPermissions()) else render()
    }

    @Suppress("MissingPermission") // BLUETOOTH_CONNECT is granted before this is called
    private fun requestBluetoothOn() = enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))

    /** A device given by the caller (re-pair from a problem) skips the scan. */
    private fun afterPermissions(): Step {
        val d = device ?: return Step.FIND
        return if (BleAccess.phoneBonded(this, d.address) && !firstRun) Step.FORGET_OLD else Step.CONNECT
    }

    // ---- steps ------------------------------------------------------------------------------

    private fun go(next: Step) {
        if (step == Step.FIND && next != Step.FIND) stopScan()
        main.removeCallbacksAndMessages(null)
        step = next
        stepStartedAt = System.currentTimeMillis()
        when (next) {
            Step.PERMISSIONS -> if (BleAccess.granted(this) && BleAccess.bluetoothOn(this)) { go(afterPermissions()); return }
            Step.FIND -> startScan()
            Step.CONNECT -> startConnect()
            Step.SECURE -> if (passkey == null) setPasskey(Pairing.generatePasskey())
            Step.SECURING -> sendPairingCommand()
            Step.DONE -> prefs.onboardingDone = true
            else -> {}
        }
        render()
        // Already connected when the wizard opened: no status change will arrive, so check now.
        if (next == Step.CONNECT) service?.let { onStatus(it.status) }
    }

    /** Lay out the current step. Called on every change; problems are layered on top by [showProblem]. */
    private fun render() {
        val d = device
        val name = d?.name ?: prefs.lastName
        val addr = d?.address ?: ""
        b.stepProgress.setProgressCompat(step.number, true)
        b.stepLabel.text = getString(R.string.step_of, step.number, TOTAL_STEPS)
        b.bigPasskey.isVisible = false
        b.passkeyGroup.isVisible = false
        b.deviceList.isVisible = false
        b.statusRow.isVisible = false
        b.problemCard.isVisible = false
        b.btnHelp.isVisible = step != Step.WELCOME && step != Step.DONE

        when (step) {
            Step.WELCOME -> {
                b.stepTitle.setText(if (firstRun) R.string.welcome_title else R.string.welcome_title_repair)
                b.stepBody.setText(if (firstRun) R.string.welcome_body else R.string.welcome_body_repair)
                primary(R.string.start) { go(Step.PERMISSIONS) }
                secondary(if (firstRun) R.string.skip_for_now else R.string.cancel) { close() }
            }
            Step.PERMISSIONS -> {
                b.stepTitle.setText(R.string.perm_title)
                when {
                    permissionDenied -> {
                        b.stepBody.setText(R.string.perm_denied_body)
                        primary(R.string.open_app_settings) {
                            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                        }
                    }
                    BleAccess.granted(this) -> {
                        b.stepBody.setText(R.string.bt_off_body)
                        primary(R.string.turn_on_bluetooth) { requestBluetoothOn() }
                    }
                    else -> {
                        b.stepBody.setText(if (Build.VERSION.SDK_INT >= 31) R.string.perm_body else R.string.perm_body_legacy)
                        primary(R.string.allow) { permLauncher.launch(BleAccess.missing(this).toTypedArray()) }
                    }
                }
                secondary(R.string.back) { go(Step.WELCOME) }
            }
            Step.FIND -> {
                b.stepTitle.setText(R.string.find_title)
                b.stepBody.setText(R.string.find_body)
                b.deviceList.isVisible = true
                b.statusRow.isVisible = true
                b.statusSpinner.isVisible = true
                b.statusText.setText(R.string.scanning)
                renderDevices()
                primary(R.string.scan_again) { stopScan(); startScan(); render() }
                secondary(R.string.back) { go(Step.WELCOME) }
                main.postDelayed({
                    if (step == Step.FIND && found.isEmpty()) {
                        b.statusSpinner.isVisible = false
                        b.statusText.setText(R.string.scan_nothing)
                    }
                }, SCAN_HINT_MS)
            }
            Step.FORGET_OLD -> {
                b.stepTitle.setText(R.string.forget_title)
                b.stepBody.text = getString(R.string.forget_body, name, addr)
                primary(R.string.open_bt_settings) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                secondary(R.string.skip) { go(Step.CONNECT) }
            }
            Step.CONNECT -> {
                b.stepTitle.setText(R.string.connect_title)
                b.stepBody.text = getString(R.string.connect_body, name, addr)
                b.statusRow.isVisible = true
                b.statusSpinner.isVisible = true
                b.statusText.text = service?.status?.detail ?: getString(R.string.connecting)
                hidePrimary()
                secondary(R.string.choose_other) { service?.disconnect(); go(Step.FIND) }
            }
            Step.SECURE -> {
                b.stepTitle.setText(if (changingPasskey) R.string.secure_title_change else R.string.secure_title)
                b.stepBody.setText(if (changingPasskey) R.string.secure_body_change else R.string.secure_body)
                b.passkeyGroup.isVisible = true
                primary(if (changingPasskey) R.string.set_passkey else R.string.turn_on_pairing) { confirmPasskey() }
                secondary(if (changingPasskey) R.string.cancel else R.string.skip_not_recommended) { go(Step.DONE) }
            }
            Step.SECURING -> {
                b.stepTitle.setText(R.string.securing_title)
                b.stepBody.setText(if (changingPasskey) R.string.securing_body_change else R.string.securing_body)
                b.bigPasskey.isVisible = true
                b.bigPasskey.text = passkey
                b.statusRow.isVisible = true
                b.statusSpinner.isVisible = true
                b.statusText.setText(if (commandAccepted) R.string.securing_restarting else R.string.securing_sending)
                hidePrimary()
                secondary(R.string.open_terminal) { finish() }
            }
            Step.DONE -> {
                val secured = service?.phoneBonded == true || (d != null && BleAccess.phoneBonded(this, d.address))
                b.stepTitle.setText(R.string.done_title)
                b.stepBody.text = TextUtils.concat(
                    getString(if (secured) R.string.done_secured else R.string.done_open, name, addr),
                    getString(R.string.done_footer),
                )
                primary(R.string.open_terminal) { finish() }
                if (secured && service?.status?.bleReady == true) {
                    secondary(R.string.change_passkey) { changingPasskey = true; passkey = null; go(Step.SECURE) }
                } else {
                    hideSecondary()
                }
            }
        }
    }

    private fun primary(text: Int, onClick: () -> Unit) {
        b.btnPrimary.isVisible = true
        b.btnPrimary.setText(text)
        b.btnPrimary.setOnClickListener { onClick() }
    }

    private fun secondary(text: Int, onClick: () -> Unit) {
        b.btnSecondary.isVisible = true
        b.btnSecondary.setText(text)
        b.btnSecondary.setOnClickListener { onClick() }
    }

    private fun hidePrimary() { b.btnPrimary.isVisible = false }
    private fun hideSecondary() { b.btnSecondary.isVisible = false }

    /** Show a problem with up to two recovery actions, replacing the step's buttons. */
    private fun showProblem(message: CharSequence, primaryText: Int, onPrimary: () -> Unit, secondaryText: Int? = null, onSecondary: (() -> Unit)? = null) {
        b.statusRow.isVisible = false
        b.problemCard.isVisible = true
        b.problemText.text = message
        b.btnHelp.isVisible = true
        primary(primaryText, onPrimary)
        if (secondaryText != null && onSecondary != null) secondary(secondaryText, onSecondary) else hideSecondary()
    }

    // ---- scan ------------------------------------------------------------------------------

    private fun startScan() {
        found = emptyList()
        val s = BwmScanner(this) { list ->
            runOnUiThread {
                found = list.sortedWith(compareByDescending<FoundDevice> { it.address == prefs.lastAddress }.thenByDescending { it.rssi ?: -200 })
                if (step == Step.FIND) renderDevices()
            }
        }
        if (!s.start()) {
            Toast.makeText(this, R.string.bt_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        scanner = s
    }

    private fun stopScan() {
        scanner?.stop()
        scanner = null
    }

    private fun renderDevices() {
        b.deviceList.removeAllViews()
        for (d in found) {
            val v = layoutInflater.inflate(R.layout.item_device, b.deviceList, false)
            v.findViewById<TextView>(R.id.devName).text = d.name
            v.findViewById<TextView>(R.id.devDetail).text = buildString {
                append(d.address)
                d.rssi?.let { append("  ·  $it dBm") }
                if (d.bonded) append("  ·  ").append(getString(R.string.device_paired_phone))
                if (d.address == prefs.lastAddress) append("  ·  ").append(getString(R.string.device_last))
            }
            v.setBackgroundResource(R.drawable.device_bg)
            v.setOnClickListener {
                device = d
                go(if (d.bonded && !firstRun) Step.FORGET_OLD else Step.CONNECT)
            }
            b.deviceList.addView(v)
        }
        if (found.isNotEmpty()) {
            b.statusSpinner.isVisible = true
            b.statusText.setText(R.string.scanning)
        }
    }

    // ---- connect ----------------------------------------------------------------------------

    private fun startConnect() {
        val d = device ?: return go(Step.FIND)
        val s = service
        if (s == null) { pendingConnect = true; return }
        pendingConnect = false
        prefs.rememberDevice(d.address, d.name)
        val st = s.status
        if (st.mode == Pm5Service.Mode.BLE && st.address == d.address && st.problem == null && st.linkState != BwmBleLink.State.DISCONNECTED) return
        s.connectBle(d.address, d.name)
    }

    private fun onStatus(st: Pm5Service.Status) {
        if (isFinishing) return
        val d = device
        when (step) {
            Step.CONNECT -> {
                if (d == null) return
                if (st.mode != Pm5Service.Mode.BLE || st.address != d.address) {
                    if (st.mode == Pm5Service.Mode.NONE && !pendingConnect && elapsed() > 1000) {
                        showProblem(getString(R.string.problem_not_connected), R.string.try_again, { service?.connectBle(d.address, d.name); render() },
                            R.string.choose_other) { go(Step.FIND) }
                    }
                    return
                }
                when {
                    st.problem == BwmBleLink.Problem.STALE_BOND ->
                        showProblem(getString(R.string.problem_stale), R.string.fix_pairing, { go(Step.FORGET_OLD) },
                            R.string.try_again) { service?.connectBle(d.address, d.name); render() }
                    st.problem == BwmBleLink.Problem.PAIRING_FAILED ->
                        showProblem(getString(R.string.problem_pairing_failed), R.string.try_again, { service?.connectBle(d.address, d.name); render() },
                            R.string.choose_other) { go(Step.FIND) }
                    st.bleReady && st.clientRunning ->
                        go(if (service?.phoneBonded == true) Step.DONE else Step.SECURE)
                    st.linkState == BwmBleLink.State.DISCONNECTED ->
                        showProblem(getString(R.string.problem_unreachable, d.name), R.string.try_again, { service?.connectBle(d.address, d.name); render() },
                            R.string.choose_other) { go(Step.FIND) }
                    else -> { b.problemCard.isVisible = false; b.statusRow.isVisible = true; b.statusText.text = st.detail }
                }
            }
            Step.SECURING -> {
                if (commandAccepted && !st.bleReady) droppedAfterAccept = true
                if (st.problem == BwmBleLink.Problem.PAIRING_FAILED && d != null) {
                    showProblem(getString(R.string.problem_pairing_failed_new, passkey), R.string.try_again,
                        { service?.connectBle(d.address, d.name); render() })
                    return
                }
                if (!b.problemCard.isVisible) b.statusText.text = if (commandAccepted) st.detail else getString(R.string.securing_sending)
                checkSecured(st)
            }
            else -> {}
        }
    }

    // ---- secure: turn pairing on with the user's passkey ---------------------------------------

    private fun setPasskey(pk: String) {
        passkey = pk
        b.passkeyInput.setText(pk)
        b.passkeyInput.setSelection(pk.length)
    }

    private fun confirmPasskey() {
        val pk = b.passkeyInput.text?.toString()?.trim().orEmpty()
        when {
            !Pairing.isValidPasskey(pk) -> b.passkeyLayout.error = getString(R.string.passkey_invalid)
            Pairing.isWeakPasskey(pk) -> b.passkeyLayout.error = getString(R.string.passkey_weak)
            else -> { passkey = pk; go(Step.SECURING) }
        }
    }

    private fun sendPairingCommand() {
        val s = service
        val pk = passkey
        commandAccepted = false
        droppedAfterAccept = false
        if (s == null || pk == null) { go(Step.SECURE); return }
        transcriptMark = s.transcript().length
        if (!s.runCommand(Pairing.enablePairingCommand(pk))) {
            main.post {
                showProblem(getString(R.string.client_not_running_problem), R.string.try_again, { go(Step.CONNECT) })
            }
            return
        }
        poll()
    }

    private fun poll() {
        main.postDelayed({
            if (step != Step.SECURING || b.problemCard.isVisible) return@postDelayed
            val s = service ?: return@postDelayed poll()
            if (!commandAccepted) {
                val t = s.transcript()
                when (val o = Pairing.commandOutcome(if (t.length >= transcriptMark) t.substring(transcriptMark) else t)) {
                    Pairing.CommandOutcome.Accepted -> { commandAccepted = true; b.statusText.setText(R.string.securing_restarting) }
                    is Pairing.CommandOutcome.Failed -> {
                        showProblem(getString(R.string.securing_failed, o.line), R.string.try_again, { go(Step.SECURE) },
                            R.string.open_terminal) { finish() }
                        return@postDelayed
                    }
                    Pairing.CommandOutcome.Pending -> if (elapsed() > COMMAND_TIMEOUT_MS) {
                        showProblem(getString(R.string.securing_no_answer), R.string.try_again, { go(Step.SECURE) },
                            R.string.open_terminal) { finish() }
                        return@postDelayed
                    }
                }
            }
            checkSecured(s.status)
            if (step == Step.SECURING && commandAccepted && elapsed() > BOND_TIMEOUT_MS && !b.problemCard.isVisible) {
                val d = device ?: return@postDelayed
                showProblem(getString(R.string.securing_no_bond), R.string.try_again,
                    { stepStartedAt = System.currentTimeMillis(); service?.connectBle(d.address, d.name); render(); poll() })
                return@postDelayed
            }
            poll()
        }, POLL_MS)
    }

    private fun elapsed() = System.currentTimeMillis() - stepStartedAt

    private fun checkSecured(st: Pm5Service.Status) {
        if (step != Step.SECURING || !commandAccepted) return
        // A phone that was already paired reconnects without a prompt, but only after the BLE restart.
        val restarted = droppedAfterAccept || !changingPasskey
        if (restarted && st.bleReady && service?.phoneBonded == true) {
            changingPasskey = false
            go(Step.DONE)
        }
    }
}
