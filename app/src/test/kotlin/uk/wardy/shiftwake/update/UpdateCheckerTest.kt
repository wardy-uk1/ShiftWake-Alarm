package uk.wardy.shiftwake.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateCheckerTest {
    private fun releaseJson(version: String) = """
        {"tag_name":"v$version","draft":false,"prerelease":false,"published_at":"2026-12-19T10:00:00Z","body":"Notes for $version",
         "assets":[{"name":"ShiftWake-Alarm-v$version.apk","size":1000,
         "browser_download_url":"https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v$version/ShiftWake-Alarm-v$version.apk"}]}
    """.trimIndent()

    private fun check(current: String = "1.0.0", http: HttpGet) = runBlocking { UpdateChecker(http, current).check() }

    @Test
    fun checkerHandlesAvailableUpToDate404AndErrors() {
        val available = check { _, _ -> HttpResponse(200, releaseJson("1.1.0")) }
        assertTrue(available is CheckResult.Available)
        assertEquals("1.1.0", (available as CheckResult.Available).info.version)
        assertEquals("Notes for 1.1.0", available.info.notes)

        assertEquals(CheckResult.UpToDate, check { _, _ -> HttpResponse(200, releaseJson("1.0.0")) })
        assertEquals(CheckResult.UpToDate, check("1.2.0") { _, _ -> HttpResponse(200, releaseJson("1.1.0")) })
        // No releases published yet.
        assertEquals(CheckResult.UpToDate, check { _, _ -> HttpResponse(404, "{}") })

        for (code in listOf(403, 429, 500, 503)) {
            assertTrue("HTTP $code", check { _, _ -> HttpResponse(code, "") } is CheckResult.Failed)
        }
        assertTrue(check { _, _ -> HttpResponse(200, "not json") } is CheckResult.Failed)
        assertTrue(check { _, _ -> throw IOException("no network") } is CheckResult.Failed)
    }

    @Test
    fun requestUsesTheGitHubApiWithTheRightHeaders() {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        check { u, h ->
            url = u
            headers = h
            HttpResponse(404, "")
        }
        assertEquals("https://api.github.com/repos/wardy-uk1/ShiftWake-Alarm/releases/latest", url)
        assertEquals("application/vnd.github+json", headers["Accept"])
        assertEquals("ShiftWake/1.0.0", headers["User-Agent"])
    }

    @Test
    fun publishedReleaseWithoutAnApkFileIsNotAFailure() {
        val noAssets = """{"tag_name":"v1.1.0","draft":false,"prerelease":false,"published_at":"2026-12-19T10:00:00Z","body":"x","assets":[]}"""
        assertEquals(CheckResult.NoAppFile, check { _, _ -> HttpResponse(200, noAssets) })
        assertTrue(check { _, _ -> HttpResponse(200, "{}") } is CheckResult.Failed)
    }
}
