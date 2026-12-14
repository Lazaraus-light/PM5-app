package io.github.lazaraus.pm5app

import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalViewClient
import io.github.lazaraus.pm5app.ble.BwmBleLink
import io.github.lazaraus.pm5app.power.PowerPolicy
import io.github.lazaraus.pm5app.ble.BwmScanner
import io.github.lazaraus.pm5app.ble.FoundDevice
import io.github.lazaraus.pm5app.client.ClientRuntime
import io.github.lazaraus.pm5app.databinding.ActivityMainBinding
import io.github.lazaraus.pm5app.update.GitHubFetch
import io.github.lazaraus.pm5app.update.UpdateCheck
import java.io.File

class MainActivity : AppCompatActivity(), Pm5Service.Ui {

    companion object {
        private const val TAG = "PM5"
        private const val DEFAULT_WIFI = "192.168.4.1:18888"

        /** One-tap commands. Tapping runs the command in the client. */
        private val QUICK_COMMANDS = listOf(
            "hw version", "hw status", "hw tune", "hw ping",
            "pm5", "pm5 bwm", "pm5 bwm ble status", "pm5 bwm name", "pm5 bwm idle", "pm5 bwm powersave",
            "auto", "hf search", "lf search",
            "hf 14a info", "hf mf info", "hf mf autopwn", "hf mfu info", "hf mfdes info",
            "hf iclass info", "hf 15 info", "lf em 410x reader", "lf hid reader", "lf t55xx detect",
            "trace list -t 14a", "prefs show", "help",
        )
    }

    private lateinit var b: ActivityMainBinding
    private var service: Pm5Service? = null
    private var ctrlLatched = false
    private lateinit var ctrlKey: TextView
    private var fontSp = 12f
    private var shownProblem: BwmBleLink.Problem? = null

    private val prefs by lazy { AppPrefs(this) }

    // ---- service binding ------------------------------------------------------

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val s = (binder as Pm5Service.LocalBinder).service
            service = s
            s.ui = this@MainActivity
            onSessionChanged(s.session)
        }

        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, Pm5Service::class.java), conn, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        service?.ui = null
        runCatching { unbindService(conn) }
        service = null
        super.onStop()
    }

    // ---- lifecycle -----------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        setSupportActionBar(b.toolbar)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        fontSp = prefs.fontSp
        b.terminal.setTerminalViewClient(viewClient)
        applyFont()
        buildExtraKeys()

        b.btnPair.setOnClickListener { openPairing() }
        b.btnPairHelp.setOnClickListener { startActivity(Intent(this, PairingHelpActivity::class.java)) }
        b.btnScan.setOnClickListener { startBleFlow() }
        b.btnWifi.setOnClickListener { askWifiTarget() }
        b.btnOffline.setOnClickListener { service?.startOffline() }
        b.btnReconnect.setOnClickListener {
            val addr = prefs.lastAddress ?: return@setOnClickListener
            ensureBlePermissions { service?.connectBle(addr, prefs.lastName) }
        }
        refreshEmptyState()

        // First start: walk through pairing before showing the terminal.
        if (savedInstanceState == null && !prefs.onboardingDone) {
            if (prefs.lastAddress != null) prefs.onboardingDone = true
            else startActivity(PairingActivity.intent(this, firstRun = true))
        }
    }

    private fun openPairing(address: String? = null, name: String? = null) =
        startActivity(PairingActivity.intent(this, address = address, name = name))

    private fun refreshEmptyState() {
        val last = prefs.lastAddress
        b.btnReconnect.visibility = if (last != null) View.VISIBLE else View.GONE
        if (last != null) b.btnReconnect.text = getString(R.string.reconnect_to, prefs.lastName)
    }

    /** A pairing problem stops the link from retrying; offer the fix once per problem. */
    private fun maybeShowProblem(status: Pm5Service.Status) {
        val problem = status.problem
        if (problem == shownProblem) return
        shownProblem = problem
        if (problem == null || isFinishing) return
        val name = prefs.lastName
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.problem_dialog_title)
            .setMessage(getString(
                if (problem == BwmBleLink.Problem.STALE_BOND) R.string.problem_dialog_stale else R.string.problem_dialog_failed, name,
            ))
            .setPositiveButton(R.string.repair) { _, _ -> openPairing(status.address, name) }
            .setNeutralButton(R.string.action_pair_help) { _, _ -> startActivity(Intent(this, PairingHelpActivity::class.java)) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- Pm5Service.Ui ---------------------------------------------------------------

    override fun onStatus(status: Pm5Service.Status) {
        runOnUiThread {
            val head = when (status.mode) {
                Pm5Service.Mode.NONE -> getString(R.string.status_idle)
                Pm5Service.Mode.BLE -> "BLE · ${status.target ?: ""}"
                Pm5Service.Mode.WIFI -> "Wi-Fi · ${status.target ?: ""}"
                Pm5Service.Mode.OFFLINE -> getString(R.string.status_offline)
            }
            b.toolbar.subtitle = if (status.mode == Pm5Service.Mode.NONE) head else "$head — ${status.detail}"
            val color = when {
                status.mode == Pm5Service.Mode.NONE -> R.color.status_idle
                status.mode == Pm5Service.Mode.BLE && status.linkState == BwmBleLink.State.READY -> R.color.status_ok
                status.mode == Pm5Service.Mode.BLE -> R.color.status_busy
                status.clientRunning -> R.color.status_ok
                else -> R.color.status_busy
            }
            b.statusStrip.setBackgroundColor(ContextCompat.getColor(this, color))
            b.progress.visibility = if (status.preparing || (status.mode == Pm5Service.Mode.BLE && service?.session == null)) View.VISIBLE else View.GONE
            b.emptyDetail.text = when {
                status.preparing -> getString(R.string.preparing_files)
                status.mode == Pm5Service.Mode.BLE && service?.session == null -> status.detail
                else -> getString(R.string.empty_detail)
            }
            applyKeepScreenOn(status)
            invalidateOptionsMenu()
            maybeShowProblem(status)
        }
    }

    override fun onSessionChanged(session: TerminalSession?) {
        runOnUiThread {
            if (session != null) {
                b.terminal.attachSession(session)
                b.emptyState.visibility = View.GONE
                b.terminal.requestFocus()
            } else {
                b.emptyState.visibility = View.VISIBLE
                refreshEmptyState()
            }
        }
    }

    override val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(s: TerminalSession) { b.terminal.onScreenUpdated() }
        override fun onTitleChanged(s: TerminalSession) {}
        override fun onSessionFinished(s: TerminalSession) {
            Toast.makeText(this@MainActivity, R.string.client_exited, Toast.LENGTH_SHORT).show()
            invalidateOptionsMenu()
        }
        override fun onCopyTextToClipboard(s: TerminalSession, text: String) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("pm3", text))
        }
        override fun onPasteTextFromClipboard(s: TerminalSession?) {
            val text = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)
            if (!text.isNullOrEmpty()) s?.emulator?.paste(text.toString())
        }
        override fun onBell(s: TerminalSession) {}
        override fun onColorsChanged(s: TerminalSession) { b.terminal.invalidate() }
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
        override fun logError(tag: String?, message: String?) { Log.e(tag, message ?: "") }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message ?: "") }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message ?: "") }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    }

    // ---- terminal view client -----------------------------------------------------------

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                changeFont(if (scale > 1f) 1f else -1f)
                return 1.0f
            }
            return scale
        }

        override fun onSingleTapUp(e: MotionEvent) = showKeyboard()
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent) = false
        override fun onLongPress(event: MotionEvent) = false
        override fun readControlKey(): Boolean = ctrlLatched
        override fun readAltKey() = false
        override fun readShiftKey() = false
        override fun readFnKey() = false

        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
            if (ctrlLatched) setCtrl(false)
            // The client has no SIGINT handler: Ctrl-C would kill it. Long
            // operations in the Iceman client abort on Enter instead.
            if (ctrlDown && (codePoint == 'c'.code || codePoint == 'C'.code)) {
                session.write("\r")
                return true
            }
            return false
        }

        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) { Log.e(tag, message ?: "") }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message ?: "") }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message ?: "") }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message ?: "") }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message ?: "") }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "", e) }
    }

    private fun showKeyboard() {
        b.terminal.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(b.terminal, 0)
    }

    private fun applyFont() {
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSp, resources.displayMetrics).toInt()
        b.terminal.setTextSize(px)
    }

    private fun changeFont(delta: Float) {
        fontSp = (fontSp + delta).coerceIn(6f, 32f)
        prefs.fontSp = fontSp
        applyFont()
    }

    // ---- extra keys row --------------------------------------------------------------------

    private fun buildExtraKeys() {
        fun key(label: String, onClick: () -> Unit): TextView {
            val tv = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                minWidth = (44 * resources.displayMetrics.density).toInt()
                setPadding((10 * resources.displayMetrics.density).toInt(), 0, (10 * resources.displayMetrics.density).toInt(), 0)
                setTextColor(ContextCompat.getColor(context, R.color.term_fg))
                textSize = 15f
                isClickable = true
                background = ContextCompat.getDrawable(context, R.drawable.key_bg)
                setOnClickListener { onClick() }
            }
            b.extraKeys.addView(tv, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.MATCH_PARENT))
            return tv
        }

        fun sendKey(keyCode: Int) { if (b.terminal.currentSession != null) b.terminal.handleKeyCode(keyCode, 0) }
        fun write(s: String) { service?.session?.write(s) }

        key("⌨") { showKeyboard() }
        key("ESC") { write("\u001b") }
        key("TAB") { write("\t") }
        ctrlKey = key("CTRL") { setCtrl(!ctrlLatched) }
        key("↑") { sendKey(KeyEvent.KEYCODE_DPAD_UP) }
        key("↓") { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        key("←") { sendKey(KeyEvent.KEYCODE_DPAD_LEFT) }
        key("→") { sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        key("-") { write("-") }
        key("ABORT ⏎") { write("\r") }
        key("CMDS") { showQuickCommands() }
    }

    private fun setCtrl(on: Boolean) {
        ctrlLatched = on
        ctrlKey.setTextColor(ContextCompat.getColor(this, if (on) R.color.accent else R.color.term_fg))
    }

    private fun showQuickCommands() {
        val s = service?.session
        if (s == null || !s.isRunning) {
            Toast.makeText(this, R.string.no_client, Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.quick_commands)
            .setItems(QUICK_COMMANDS.toTypedArray()) { _, i -> s.write(QUICK_COMMANDS[i] + "\r") }
            .show()
    }

    // ---- screen ------------------------------------------------------------------------------

    private fun applyKeepScreenOn(status: Pm5Service.Status? = service?.status) {
        val on = PowerPolicy.keepScreenOn(prefs.keepScreenOn, status?.clientRunning == true, status?.power)
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun askKeepScreenOn() {
        val choices = PowerPolicy.KeepScreenOn.values()
        val labels = choices.map {
            getString(
                when (it) {
                    PowerPolicy.KeepScreenOn.WHILE_BUSY -> R.string.screen_on_while_busy
                    PowerPolicy.KeepScreenOn.ALWAYS -> R.string.screen_on_always
                    PowerPolicy.KeepScreenOn.NEVER -> R.string.screen_on_never
                },
            )
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.keep_screen_on)
            .setSingleChoiceItems(labels, choices.indexOf(prefs.keepScreenOn)) { d, i ->
                prefs.keepScreenOn = choices[i]
                applyKeepScreenOn()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- options menu --------------------------------------------------------------------------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val st = service?.status
        val connected = st != null && st.mode != Pm5Service.Mode.NONE
        menu.findItem(R.id.action_disconnect).isVisible = connected
        menu.findItem(R.id.action_restart).isVisible = connected && service?.session?.isRunning != true
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_pair -> openPairing()
            R.id.action_pair_help -> startActivity(Intent(this, PairingHelpActivity::class.java))
            R.id.action_connect -> startBleFlow()
            R.id.action_wifi -> askWifiTarget()
            R.id.action_offline -> service?.startOffline()
            R.id.action_disconnect -> service?.disconnect()
            R.id.action_restart -> service?.restartClient()
            R.id.action_commands -> showQuickCommands()
            R.id.action_files -> showFiles()
            R.id.action_import -> importLauncher.launch(arrayOf("*/*"))
            R.id.action_font_up -> changeFont(1f)
            R.id.action_font_down -> changeFont(-1f)
            R.id.action_keep_screen_on -> askKeepScreenOn()
            R.id.action_about -> showAbout()
            R.id.action_check_updates -> checkForUpdates()
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ---- Bluetooth flow ------------------------------------------------------------------------

    private var pendingAfterPermission: (() -> Unit)? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val action = pendingAfterPermission
        pendingAfterPermission = null
        if (res.filterKeys(BleAccess::isRequired).values.all { it }) action?.invoke()
        else Toast.makeText(this, R.string.perm_denied, Toast.LENGTH_LONG).show()
    }

    private val enableBtLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BleAccess.bluetoothOn(this)) pendingAfterPermission?.invoke().also { pendingAfterPermission = null }
    }

    private fun ensureBlePermissions(action: () -> Unit) {
        val missing = BleAccess.missing(this)
        val then = {
            if (BleAccess.bluetoothOn(this)) action()
            else {
                pendingAfterPermission = action
                @Suppress("MissingPermission")
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
        }
        if (missing.isEmpty()) then()
        else {
            pendingAfterPermission = then
            permLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startBleFlow() = ensureBlePermissions { showScanDialog() }

    private fun showScanDialog() {
        val items = mutableListOf<FoundDevice>()
        val adapter = object : ArrayAdapter<FoundDevice>(this, R.layout.item_device, R.id.devName, items) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                val d = getItem(position)!!
                v.findViewById<TextView>(R.id.devName).text = d.name
                v.findViewById<TextView>(R.id.devDetail).text = buildString {
                    append(d.address)
                    d.rssi?.let { append("  ·  $it dBm") }
                    if (d.bonded) append("  ·  ").append(getString(R.string.paired))
                }
                return v
            }
        }
        val content = layoutInflater.inflate(R.layout.dialog_scan, null)
        val list = content.findViewById<android.widget.ListView>(R.id.deviceList)
        list.adapter = adapter
        list.emptyView = content.findViewById(R.id.scanEmpty)
        val scanner = BwmScanner(this) { found ->
            runOnUiThread { items.clear(); items.addAll(found.sortedByDescending { it.rssi ?: -200 }); adapter.notifyDataSetChanged() }
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.scan_title)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { scanner.stop() }
            .create()
        list.setOnItemClickListener { _, _, which, _ ->
            val d = items[which]
            prefs.rememberDevice(d.address, d.name)
            dialog.dismiss()
            service?.connectBle(d.address, d.name)
        }
        if (!scanner.start()) {
            Toast.makeText(this, R.string.bt_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        dialog.show()
    }

    // ---- Wi-Fi ---------------------------------------------------------------------------------

    private fun askWifiTarget() {
        val input = EditText(this).apply {
            setText(prefs.wifiTarget ?: DEFAULT_WIFI)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val frame = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.connect_wifi)
            .setMessage(R.string.wifi_help)
            .setView(frame)
            .setPositiveButton(R.string.connect) { _, _ ->
                val t = input.text.toString().trim().removePrefix("tcp:")
                if (t.isNotEmpty()) {
                    prefs.wifiTarget = t
                    service?.connectWifi(if (t.contains(':')) t else "$t:18888")
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- files: dumps, traces, keys --------------------------------------------------------------

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val home = ClientRuntime.homeDir(this)
        var ok = 0
        for (uri in uris) {
            val name = displayName(uri)?.substringAfterLast('/') ?: continue
            runCatching {
                contentResolver.openInputStream(uri)!!.use { inp -> File(home, name).outputStream().use { inp.copyTo(it) } }
                ok++
            }.onFailure { Log.w(TAG, "import $uri: $it") }
        }
        Toast.makeText(this, resources.getQuantityString(R.plurals.imported, ok, ok), Toast.LENGTH_LONG).show()
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun showFiles() {
        val home = ClientRuntime.homeDir(this)
        val files = home.walkTopDown()
            .onEnter { it == home || !it.name.startsWith(".") }
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .toList()
        if (files.isEmpty()) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.files).setMessage(R.string.no_files)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val labels = files.map { "${it.relativeTo(home).path}  (${it.length()} B)" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.files)
            .setItems(labels) { _, i -> fileActions(files[i]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun fileActions(f: File) {
        MaterialAlertDialogBuilder(this)
            .setTitle(f.name)
            .setItems(arrayOf(getString(R.string.share), getString(R.string.delete))) { _, which ->
                when (which) {
                    0 -> {
                        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                        startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            f.name,
                        ))
                    }
                    1 -> MaterialAlertDialogBuilder(this).setMessage(getString(R.string.delete_confirm, f.name))
                        .setPositiveButton(R.string.delete) { _, _ -> f.delete() }
                        .setNegativeButton(android.R.string.cancel, null).show()
                }
            }
            .show()
    }

    private fun showAbout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_name)
            .setMessage(getString(R.string.about_text, BuildConfig.VERSION_NAME, ClientRuntime.deviceAbi, ClientRuntime.clientVersion(this)))
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.check_updates) { _, _ -> checkForUpdates() }
            .show()
    }

    // ---- update check (#10): only when the user asks ------------------------------------------

    private var updateCheckRunning = false

    private fun checkForUpdates() {
        if (updateCheckRunning) return
        updateCheckRunning = true
        val progress = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.check_updates)
            .setMessage(R.string.update_checking)
            .setCancelable(false)
            .show()
        Thread({
            val result = UpdateCheck.check(BuildConfig.VERSION_NAME, GitHubFetch)
            runOnUiThread {
                updateCheckRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                showUpdateResult(result)
            }
        }, "update-check").start()
    }

    private fun showUpdateResult(result: UpdateCheck.Result) {
        val b = MaterialAlertDialogBuilder(this)
        when (result) {
            is UpdateCheck.Result.UpToDate -> b
                .setTitle(R.string.update_none_title)
                .setMessage(getString(R.string.update_none, result.installed.toString()))
                .setPositiveButton(android.R.string.ok, null)

            is UpdateCheck.Result.Available -> {
                val r = result.release
                val date = r.publishedAt?.let {
                    java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it.toEpochMilli()))
                } ?: "?"
                b.setTitle(getString(R.string.update_available_title, r.version.toString()))
                    .setMessage(
                        getString(R.string.update_available, r.version.toString(), date, result.installed.toString()) +
                            if (r.notes.isEmpty()) "" else "\n\n" + r.notes,
                    )
                    .setPositiveButton(R.string.update_download) { _, _ -> openUrl(r.downloadUrl) }
                    .setNegativeButton(R.string.update_later, null)
            }

            is UpdateCheck.Result.Failed -> b
                .setTitle(R.string.update_failed_title)
                .setMessage(
                    when (result.reason) {
                        UpdateCheck.Reason.OFFLINE -> getString(R.string.update_failed_offline)
                        UpdateCheck.Reason.RATE_LIMITED -> getString(R.string.update_failed_rate_limited)
                        UpdateCheck.Reason.NOT_FOUND -> getString(R.string.update_failed_not_found)
                        UpdateCheck.Reason.BAD_RESPONSE -> getString(R.string.update_failed_other, result.code?.toString() ?: "-")
                    },
                )
                .setPositiveButton(R.string.update_open_releases) { _, _ -> openUrl(UpdateCheck.RELEASES_PAGE) }
                .setNegativeButton(R.string.close, null)
        }
        b.show()
    }

    /** Opens a link from the update check in the browser; Android's installer does the rest. */
    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_browser, url), Toast.LENGTH_LONG).show()
        }
    }
}
