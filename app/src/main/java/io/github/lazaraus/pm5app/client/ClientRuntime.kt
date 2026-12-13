package io.github.lazaraus.pm5app.client

import android.content.Context
import android.os.Build
import androidx.annotation.WorkerThread
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import io.github.lazaraus.pm5app.BuildConfig
import java.io.File

/**
 * Runs the bundled Iceman proxmark3 client.
 *
 * - The binary ships as `libproxmark3.so` so Android extracts it to
 *   nativeLibraryDir, the one app location where exec() is allowed.
 * - Its data files (dictionaries, resources, Lua) are copied from assets into
 *   `$HOME/.proxmark3/`, one of the client's standard search paths. Dumps,
 *   traces, history and preferences also land under `$HOME`.
 */
object ClientRuntime {

    fun homeDir(ctx: Context) = File(ctx.filesDir, "home").apply { mkdirs() }
    fun pm3Dir(ctx: Context) = File(homeDir(ctx), ".proxmark3")
    fun executable(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libproxmark3.so")

    private fun assetStamp(ctx: Context): String {
        val upstream = ctx.assets.open("pm3/stamp.txt").bufferedReader().use { it.readText().trim() }
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return "$upstream/${BuildConfig.VERSION_CODE}/${pi.lastUpdateTime}"
    }

    fun assetsReady(ctx: Context): Boolean =
        runCatching { File(pm3Dir(ctx), ".app-stamp").readText() == assetStamp(ctx) }.getOrDefault(false)

    /** Copy client data files out of the APK if this install has not done so yet. */
    @WorkerThread
    fun ensureAssets(ctx: Context, progress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        if (assetsReady(ctx)) return
        val dest = pm3Dir(ctx)
        val files = ctx.assets.open("pm3/index.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }
        files.forEachIndexed { i, rel ->
            val out = File(dest, rel)
            out.parentFile?.mkdirs()
            ctx.assets.open("pm3/$rel").use { input -> out.outputStream().use { input.copyTo(it) } }
            if (i % 50 == 0) progress(i, files.size)
        }
        progress(files.size, files.size)
        File(dest, ".app-stamp").writeText(assetStamp(ctx))
    }

    /**
     * Build a terminal session that runs the client.
     * @param port client port (`socket:...`, `tcp:host:port`) or null for offline mode.
     */
    fun newSession(ctx: Context, port: String?, client: TerminalSessionClient): TerminalSession {
        val home = homeDir(ctx)
        val args = mutableListOf("proxmark3")
        if (port != null) args += listOf("-p", port) // no port = offline mode
        val env = mutableListOf(
            "HOME=${home.absolutePath}",
            "TMPDIR=${ctx.cacheDir.absolutePath}",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "LANG=en_US.UTF-8",
            "PATH=/system/bin:/system/xbin",
        )
        for (key in listOf("ANDROID_ROOT", "ANDROID_DATA", "ANDROID_STORAGE", "EXTERNAL_STORAGE", "BOOTCLASSPATH")) {
            System.getenv(key)?.let { env += "$key=$it" }
        }
        return TerminalSession(executable(ctx).absolutePath, home.absolutePath, args.toTypedArray(), env.toTypedArray(), 10_000, client)
    }

    /** Iceman revision of the bundled client (`git describe` of third_party/proxmark3). */
    fun clientVersion(ctx: Context): String =
        runCatching { ctx.assets.open("pm3/version.txt").bufferedReader().use { it.readText().trim() } }.getOrDefault("unknown")

    val deviceAbi: String get() = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
}
