package io.github.lazaraus.pm5app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * An update must never make users pair their Proxmark5 again. Android keeps the Bluetooth bond
 * itself; the app keeps which device to reconnect to in SharedPreferences. These names are
 * what earlier versions wrote, so they must never change (or need a migration).
 */
class AppPrefsKeysTest {

    @Test fun preferenceFileAndKeysNeverChange() {
        assertEquals("pm5", AppPrefs.FILE)
        assertEquals("last_addr", AppPrefs.KEY_LAST_ADDRESS)
        assertEquals("last_name", AppPrefs.KEY_LAST_NAME)
        assertEquals("wifi_target", AppPrefs.KEY_WIFI_TARGET)
        assertEquals("font_sp", AppPrefs.KEY_FONT_SP)
        assertEquals("onboarding_done", AppPrefs.KEY_ONBOARDING_DONE)
        assertEquals("keep_screen_on", AppPrefs.KEY_KEEP_SCREEN_ON)
    }

    @Test fun applicationIdNeverChanges() {
        // A new application ID installs as a separate app, without the old settings.
        val build = File(System.getProperty("repo.root"), "app/build.gradle.kts").readText()
        assertEquals(
            "io.github.lazaraus.pm5app",
            Regex("""applicationId\s*=\s*"([^"]+)"""").find(build)!!.groupValues[1],
        )
    }

    @Test fun settingsAreOnlyReadThroughAppPrefs() {
        // Ad-hoc getSharedPreferences calls elsewhere could drift from the pinned names.
        val src = File(System.getProperty("repo.root"), "app/src/main/java")
        val offenders = src.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "AppPrefs.kt" }
            .filter { it.readText().contains("getSharedPreferences") }
            .map { it.name }
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
