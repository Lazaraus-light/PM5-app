package io.github.lazaraus.pm5app.update

import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * The only HTTP request the app makes, and only when the user taps **Check for updates**.
 * HTTPS only, 10 s timeouts, no cookies, no token, no identifiers: just a generic User-Agent,
 * which GitHub's API requires.
 */
object GitHubFetch : UpdateCheck.Fetch {
    private const val TIMEOUT_MS = 10_000
    private const val MAX_BODY = 1 shl 20 // a release is a few KB; refuse anything huge

    override fun get(url: String): UpdateCheck.Response {
        require(url.startsWith("https://api.github.com/")) { "unexpected URL $url" }
        val c = URL(url).openConnection() as HttpsURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.instanceFollowRedirects = true // GitHub redirects renamed repositories
            c.useCaches = false
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "PM5-Android")
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val bytes = stream?.use { it.readNBytesCompat(MAX_BODY + 1) } ?: ByteArray(0)
            // Too large to be a release: report it as an unexpected response, not as offline.
            if (bytes.size > MAX_BODY) return UpdateCheck.Response(-1, "")
            return UpdateCheck.Response(code, String(bytes, Charsets.UTF_8))
        } finally {
            c.disconnect()
        }
    }

    // InputStream.readNBytes needs API 33; minSdk is 26.
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
