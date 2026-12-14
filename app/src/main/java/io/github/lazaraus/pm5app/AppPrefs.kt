package io.github.lazaraus.pm5app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.lazaraus.pm5app.power.PowerPolicy

/**
 * App settings shared by the terminal screen and the pairing guide. No secrets are stored here.
 *
 * Updates keep these settings, so users never have to pair again after an update. The file
 * name and keys below are therefore permanent (pinned by AppPrefsKeysTest): renaming one would
 * make an updated app forget the user's Proxmark5. To change one, add a migration that copies
 * the old value.
 */
class AppPrefs(context: Context) {

    companion object {
        const val FILE = "pm5"
        const val KEY_LAST_ADDRESS = "last_addr"
        const val KEY_LAST_NAME = "last_name"
        const val KEY_WIFI_TARGET = "wifi_target"
        const val KEY_FONT_SP = "font_sp"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
    }

    private val p: SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var lastAddress: String?
        get() = p.getString(KEY_LAST_ADDRESS, null)
        set(v) = p.edit { putString(KEY_LAST_ADDRESS, v) }

    var lastName: String
        get() = p.getString(KEY_LAST_NAME, null) ?: "Proxmark5"
        set(v) = p.edit { putString(KEY_LAST_NAME, v) }

    var wifiTarget: String?
        get() = p.getString(KEY_WIFI_TARGET, null)
        set(v) = p.edit { putString(KEY_WIFI_TARGET, v) }

    var fontSp: Float
        get() = p.getFloat(KEY_FONT_SP, 12f)
        set(v) = p.edit { putFloat(KEY_FONT_SP, v) }

    /** The first-start pairing guide has been completed or skipped. */
    var onboardingDone: Boolean
        get() = p.getBoolean(KEY_ONBOARDING_DONE, false)
        set(v) = p.edit { putBoolean(KEY_ONBOARDING_DONE, v) }

    /** When to keep the screen on while the client runs. Unknown values fall back to the default. */
    var keepScreenOn: PowerPolicy.KeepScreenOn
        get() = p.getString(KEY_KEEP_SCREEN_ON, null)
            ?.let { name -> PowerPolicy.KeepScreenOn.values().firstOrNull { it.name == name } }
            ?: PowerPolicy.KeepScreenOn.WHILE_BUSY
        set(v) = p.edit { putString(KEY_KEEP_SCREEN_ON, v.name) }

    fun rememberDevice(address: String, name: String) = p.edit {
        putString(KEY_LAST_ADDRESS, address)
        putString(KEY_LAST_NAME, name)
    }
}
