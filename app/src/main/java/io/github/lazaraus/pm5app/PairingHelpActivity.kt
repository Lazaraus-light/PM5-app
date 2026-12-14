package io.github.lazaraus.pm5app

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import io.github.lazaraus.pm5app.ble.Pairing
import io.github.lazaraus.pm5app.databinding.ActivityPairingHelpBinding

/** Pairing troubleshooting: common problems, how to re-pair, and shortcuts to fix them. */
class PairingHelpActivity : AppCompatActivity() {

    private lateinit var b: ActivityPairingHelpBinding
    private var service: Pm5Service? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as Pm5Service.LocalBinder).service
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, Pm5Service::class.java), conn, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        runCatching { unbindService(conn) }
        service = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityPairingHelpBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        b.toolbar.setNavigationOnClickListener { finish() }

        b.btnRepair.setOnClickListener {
            val prefs = AppPrefs(this)
            startActivity(PairingActivity.intent(this, address = prefs.lastAddress, name = prefs.lastName))
            finish()
        }
        b.btnBtSettings.setOnClickListener { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        b.btnStatus.setOnClickListener {
            if (service?.runCommand(Pairing.STATUS_COMMAND) == true) {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            } else {
                Toast.makeText(this, R.string.help_status_needs_connection, Toast.LENGTH_LONG).show()
            }
        }

        SECTIONS.forEach { (title, body) -> addSection(getString(title), getString(body)) }
    }

    private fun addSection(title: String, body: String) {
        val dp = resources.displayMetrics.density
        b.sections.addView(TextView(this).apply {
            text = title
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(ContextCompat.getColor(context, R.color.term_fg))
            setPadding(0, (24 * dp).toInt(), 0, (6 * dp).toInt())
        })
        b.sections.addView(TextView(this).apply {
            text = withCommands(body)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(ContextCompat.getColor(context, R.color.term_dim))
            setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2f, resources.displayMetrics), 1.1f)
            setTextIsSelectable(true)
        })
    }

    /** Shows `backticked` client commands in monospace, in the accent colour. */
    private fun withCommands(s: String): CharSequence {
        val out = SpannableStringBuilder()
        s.split('`').forEachIndexed { i, part ->
            val start = out.length
            out.append(part)
            if (i % 2 == 1) {
                out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(ContextCompat.getColor(this, R.color.accent)), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return out
    }

    private companion object {
        val SECTIONS = listOf(
            R.string.help_s_notfound_title to R.string.help_s_notfound_body,
            R.string.help_s_repair_title to R.string.help_s_repair_body,
            R.string.help_s_noprompt_title to R.string.help_s_noprompt_body,
            R.string.help_s_failed_title to R.string.help_s_failed_body,
            R.string.help_s_forgot_title to R.string.help_s_forgot_body,
            R.string.help_s_full_title to R.string.help_s_full_body,
            R.string.help_s_drops_title to R.string.help_s_drops_body,
            R.string.help_s_off_title to R.string.help_s_off_body,
        )
    }
}
