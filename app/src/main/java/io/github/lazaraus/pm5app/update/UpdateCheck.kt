package io.github.lazaraus.pm5app.update

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * The manual update check (#10): asks GitHub for the latest release and compares it with the
 * installed version. Runs only when the user taps **Check for updates**; nothing here runs on
 * its own. No identifiers are sent: no token, no device or install ID, only a generic
 * User-Agent. The HTTP call is injected ([Fetch]) so all of this is unit-tested.
 */
object UpdateCheck {
    const val REPO = "Lazaraus-light/PM5-app"
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    private const val DOWNLOAD_PREFIX = "$RELEASES_PAGE/download/"

    /** Release notes longer than this are cut (the dialog links to the full page). */
    const val MAX_NOTES = 4000

    data class Response(val code: Int, val body: String)

    /** Performs a GET and returns the status and body; throws IOException when offline. */
    fun interface Fetch {
        @Throws(IOException::class)
        fun get(url: String): Response
    }

    data class Release(
        val version: SemVer,
        val tag: String,
        val publishedAt: Instant?,
        val notes: String,
        /** Direct link to `PM5-<version>.apk`, or null if the release has no such asset. */
        val apkUrl: String?,
        val pageUrl: String,
    ) {
        /** Where **Download** goes: the APK if there is one, else the release page. */
        val downloadUrl get() = apkUrl ?: pageUrl
    }

    sealed interface Result {
        data class UpToDate(val installed: SemVer, val latest: SemVer) : Result
        data class Available(val installed: SemVer, val release: Release) : Result
        data class Failed(val reason: Reason, val code: Int? = null) : Result
    }

    enum class Reason {
        /** No connection, DNS failure or timeout. */
        OFFLINE,
        /** GitHub's limit for unauthenticated requests (60 per hour per IP address). */
        RATE_LIMITED,
        /** No published release (or the repository is not public). */
        NOT_FOUND,
        /** Anything unexpected: another status, broken JSON, a tag that is not a version. */
        BAD_RESPONSE,
    }

    fun check(installedVersion: String, fetch: Fetch): Result {
        val installed = SemVer.parse(installedVersion) ?: return Result.Failed(Reason.BAD_RESPONSE)
        val response = try {
            fetch.get(LATEST_URL)
        } catch (_: IOException) {
            return Result.Failed(Reason.OFFLINE)
        }
        when (response.code) {
            200 -> Unit
            403, 429 -> return Result.Failed(Reason.RATE_LIMITED, response.code)
            404 -> return Result.Failed(Reason.NOT_FOUND, response.code)
            else -> return Result.Failed(Reason.BAD_RESPONSE, response.code)
        }
        val release = parseRelease(response.body) ?: return Result.Failed(Reason.BAD_RESPONSE)
        return if (release.version > installed) Result.Available(installed, release)
        else Result.UpToDate(installed, release.version)
    }

    /**
     * Reads a `releases/latest` response. Returns null for drafts, pre-releases, tags that are
     * not `vX.Y.Z`, and malformed JSON. Links are only taken if they point into this
     * repository's releases, so a tampered response can't send the user elsewhere.
     */
    fun parseRelease(json: String): Release? = try {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val version = SemVer.parse(tag)
        if (o.optBoolean("draft") || o.optBoolean("prerelease") || version == null || version.preRelease) {
            null
        } else {
            val page = o.optString("html_url").takeIf { it.startsWith("$RELEASES_PAGE/") } ?: "$RELEASES_PAGE/tag/$tag"
            val apkName = "PM5-$version.apk"
            val assets = o.optJSONArray("assets")
            var apk: String? = null
            for (i in 0 until (assets?.length() ?: 0)) {
                val a = assets!!.getJSONObject(i)
                val url = a.optString("browser_download_url")
                if (a.optString("name") == apkName && url == "$DOWNLOAD_PREFIX$tag/$apkName") apk = url
            }
            val notes = o.optString("body").trim().let {
                if (it.length <= MAX_NOTES) it else it.take(MAX_NOTES).trimEnd() + "\n…"
            }
            Release(version, tag, parseInstant(o.optString("published_at")), notes, apk, page)
        }
    } catch (_: JSONException) {
        null
    }

    private fun parseInstant(s: String): Instant? =
        try { if (s.isEmpty()) null else Instant.parse(s) } catch (_: DateTimeParseException) { null }
}

/** `MAJOR.MINOR.PATCH`, with an optional leading `v`; anything after `-` marks a pre-release. */
data class SemVer(val major: Int, val minor: Int, val patch: Int, val preRelease: Boolean = false) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int = compareValuesBy(
        this, other, { it.major }, { it.minor }, { it.patch },
        { !it.preRelease }, // 1.2.0-rc1 < 1.2.0
    )

    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val RE = Regex("""^v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(-[0-9A-Za-z.-]+)?(\+[0-9A-Za-z.-]+)?$""")

        fun parse(s: String): SemVer? {
            val m = RE.matchEntire(s.trim()) ?: return null
            val (a, b, c, pre) = m.destructured
            return SemVer(a.toInt(), b.toInt(), c.toInt(), preRelease = pre.isNotEmpty())
        }
    }
}
