package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.update.SemVer
import io.github.lazaraus.pm5app.update.UpdateCheck
import io.github.lazaraus.pm5app.update.UpdateCheck.Reason
import io.github.lazaraus.pm5app.update.UpdateCheck.Response
import io.github.lazaraus.pm5app.update.UpdateCheck.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant

class UpdateCheckTest {

    /** A `releases/latest` response shaped like GitHub's (fields the app reads, plus noise). */
    private fun release(
        tag: String = "v1.2.0",
        draft: Boolean = false,
        prerelease: Boolean = false,
        htmlUrl: String = "https://github.com/Lazaraus-light/PM5-app/releases/tag/$tag",
        apkName: String = "PM5-${tag.removePrefix("v")}.apk",
        apkUrl: String = "https://github.com/Lazaraus-light/PM5-app/releases/download/$tag/$apkName",
        body: String = "## Install\\n\\nDownload **$apkName** below.",
    ) = """
        {
          "url": "https://api.github.com/repos/Lazaraus-light/PM5-app/releases/1",
          "html_url": "$htmlUrl",
          "id": 1,
          "tag_name": "$tag",
          "name": "PM5 $tag",
          "draft": $draft,
          "prerelease": $prerelease,
          "created_at": "2026-12-14T13:30:00Z",
          "published_at": "2026-12-14T13:39:39Z",
          "assets": [
            {"name": "$apkName", "size": 21478044, "browser_download_url": "$apkUrl"},
            {"name": "SHA256SUMS.txt", "size": 82,
             "browser_download_url": "https://github.com/Lazaraus-light/PM5-app/releases/download/$tag/SHA256SUMS.txt"}
          ],
          "body": "$body"
        }
    """.trimIndent()

    private fun fetching(code: Int, body: String = "") = UpdateCheck.Fetch { url ->
        assertEquals(UpdateCheck.LATEST_URL, url)
        Response(code, body)
    }

    // ---- versions ----------------------------------------------------------------------------

    @Test
    fun parsesVersions() {
        assertEquals(SemVer(1, 0, 0), SemVer.parse("1.0.0"))
        assertEquals(SemVer(1, 0, 0), SemVer.parse("v1.0.0"))
        assertEquals(SemVer(10, 20, 30), SemVer.parse(" v10.20.30 "))
        assertEquals(SemVer(1, 2, 0, preRelease = true), SemVer.parse("v1.2.0-rc.1"))
        assertEquals(SemVer(1, 2, 0), SemVer.parse("1.2.0+build.5"))
        for (bad in listOf("", "1", "1.0", "1.0.0.0", "v", "x1.0.0", "1.0.a", "latest", "1.0.0-")) {
            assertNull(bad, SemVer.parse(bad))
        }
    }

    @Test
    fun comparesVersionsNumerically() {
        val ordered = listOf("0.1.0", "0.9.9", "1.0.0-rc.1", "1.0.0", "1.0.1", "1.2.0", "1.10.0", "2.0.0")
            .map { SemVer.parse(it)!! }
        assertEquals(ordered, ordered.shuffled(java.util.Random(1)).sorted())
        assertTrue(SemVer.parse("1.10.0")!! > SemVer.parse("1.9.0")!!) // not string order
    }

    @Test
    fun installedVersionComesFromTheSameProperty() {
        // BuildConfig.VERSION_NAME is app.version; it must parse, or the check can't run.
        val props = File(System.getProperty("repo.root"), "gradle.properties").readText()
        val v = Regex("""(?m)^app\.version=(.+)$""").find(props)!!.groupValues[1].trim()
        assertTrue("app.version '$v' is not X.Y.Z", SemVer.parse(v)?.preRelease == false)
    }

    // ---- parsing -----------------------------------------------------------------------------

    @Test
    fun parsesARelease() {
        val r = UpdateCheck.parseRelease(release())!!
        assertEquals(SemVer(1, 2, 0), r.version)
        assertEquals("v1.2.0", r.tag)
        assertEquals(Instant.parse("2026-12-14T13:39:39Z"), r.publishedAt)
        assertEquals("https://github.com/Lazaraus-light/PM5-app/releases/download/v1.2.0/PM5-1.2.0.apk", r.apkUrl)
        assertEquals(r.apkUrl, r.downloadUrl)
        assertEquals("https://github.com/Lazaraus-light/PM5-app/releases/tag/v1.2.0", r.pageUrl)
        assertEquals("## Install\n\nDownload **PM5-1.2.0.apk** below.", r.notes)
    }

    @Test
    fun ignoresDraftsPreReleasesAndOddTags() {
        assertNull(UpdateCheck.parseRelease(release(draft = true)))
        assertNull(UpdateCheck.parseRelease(release(prerelease = true)))
        assertNull(UpdateCheck.parseRelease(release(tag = "v1.3.0-rc.1")))
        assertNull(UpdateCheck.parseRelease(release(tag = "nightly")))
        assertNull(UpdateCheck.parseRelease("not json"))
        assertNull(UpdateCheck.parseRelease("""{"message": "Not Found"}"""))
    }

    @Test
    fun onlyLinksIntoThisRepository() {
        // A tampered or unexpected response must not send the user to another site.
        val evil = UpdateCheck.parseRelease(
            release(
                htmlUrl = "https://evil.example/releases/tag/v1.2.0",
                apkUrl = "https://evil.example/PM5-1.2.0.apk",
            ),
        )!!
        assertNull(evil.apkUrl)
        assertEquals("https://github.com/Lazaraus-light/PM5-app/releases/tag/v1.2.0", evil.pageUrl)
        assertEquals(evil.pageUrl, evil.downloadUrl)

        // A lookalike repository name is rejected too.
        val lookalike = UpdateCheck.parseRelease(
            release(apkUrl = "https://github.com/Lazaraus-light/PM5-app-evil/releases/download/v1.2.0/PM5-1.2.0.apk"),
        )!!
        assertNull(lookalike.apkUrl)
    }

    @Test
    fun fallsBackToThePageWithoutTheExpectedApk() {
        val r = UpdateCheck.parseRelease(release(apkName = "PM5-app-v1.2.0.apk"))!!
        assertNull(r.apkUrl)
        assertEquals("https://github.com/Lazaraus-light/PM5-app/releases/tag/v1.2.0", r.downloadUrl)
    }

    @Test
    fun cutsVeryLongNotes() {
        val r = UpdateCheck.parseRelease(release(body = "x".repeat(UpdateCheck.MAX_NOTES + 500)))!!
        assertTrue(r.notes.length <= UpdateCheck.MAX_NOTES + 2)
        assertTrue(r.notes.endsWith("…"))
    }

    // ---- the check -----------------------------------------------------------------------------

    @Test
    fun reportsANewerRelease() {
        val result = UpdateCheck.check("1.0.0", fetching(200, release(tag = "v1.2.0")))
        result as Result.Available
        assertEquals(SemVer(1, 0, 0), result.installed)
        assertEquals(SemVer(1, 2, 0), result.release.version)
    }

    @Test
    fun upToDateWhenSameOrOlder() {
        assertEquals(
            Result.UpToDate(SemVer(1, 2, 0), SemVer(1, 2, 0)),
            UpdateCheck.check("1.2.0", fetching(200, release(tag = "v1.2.0"))),
        )
        // A build newer than the latest release (e.g. from main) is not "downgrade available".
        assertEquals(
            Result.UpToDate(SemVer(1, 3, 0), SemVer(1, 2, 0)),
            UpdateCheck.check("1.3.0", fetching(200, release(tag = "v1.2.0"))),
        )
    }

    @Test
    fun reportsFailures() {
        val offline = UpdateCheck.Fetch { throw IOException("timeout") }
        assertEquals(Result.Failed(Reason.OFFLINE), UpdateCheck.check("1.0.0", offline))
        assertEquals(Result.Failed(Reason.RATE_LIMITED, 403), UpdateCheck.check("1.0.0", fetching(403)))
        assertEquals(Result.Failed(Reason.RATE_LIMITED, 429), UpdateCheck.check("1.0.0", fetching(429)))
        assertEquals(Result.Failed(Reason.NOT_FOUND, 404), UpdateCheck.check("1.0.0", fetching(404)))
        assertEquals(Result.Failed(Reason.BAD_RESPONSE, 500), UpdateCheck.check("1.0.0", fetching(500)))
        assertEquals(Result.Failed(Reason.BAD_RESPONSE, -1), UpdateCheck.check("1.0.0", fetching(-1)))
        assertEquals(Result.Failed(Reason.BAD_RESPONSE), UpdateCheck.check("1.0.0", fetching(200, "<html>")))
        assertEquals(Result.Failed(Reason.BAD_RESPONSE), UpdateCheck.check("1.0.0", fetching(200, release(prerelease = true))))
        assertEquals(Result.Failed(Reason.BAD_RESPONSE), UpdateCheck.check("dev", fetching(200, release())))
    }

    @Test
    fun checksOnlyThisRepository() {
        assertEquals("https://api.github.com/repos/Lazaraus-light/PM5-app/releases/latest", UpdateCheck.LATEST_URL)
    }
}
