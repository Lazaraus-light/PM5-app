package io.github.lazaraus.pm5app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** App settings shared by the terminal screen and the pairing wizard. No secrets are stored here. */
class AppPrefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("pm5", Context.MODE_PRIVATE)

    var lastAddress: String?
        get() = p.getString("last_addr", null)
        set(v) = p.edit { putString("last_addr", v) }

    var lastName: String
        get() = p.getString("last_name", null) ?: "Proxmark5"
        set(v) = p.edit { putString("last_name", v) }

    var wifiTarget: String?
        get() = p.getString("wifi_target", null)
        set(v) = p.edit { putString("wifi_target", v) }

    var fontSp: Float
        get() = p.getFloat("font_sp", 12f)
        set(v) = p.edit { putFloat("font_sp", v) }

    /** The first-start pairing wizard has been completed or skipped. */
    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) = p.edit { putBoolean("onboarding_done", v) }

    fun rememberDevice(address: String, name: String) = p.edit {
        putString("last_addr", address)
        putString("last_name", name)
    }
}
