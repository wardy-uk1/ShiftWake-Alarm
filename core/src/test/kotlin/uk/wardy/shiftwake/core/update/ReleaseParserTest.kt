package uk.wardy.shiftwake.core.update

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseParserTest {
    /** The shape of GitHub's documented "Get the latest release" response (trimmed to the interesting parts). */
    private fun release(
        tag: String = "v1.2.3",
        prerelease: Boolean = false,
        draft: Boolean = false,
        assets: String = """
            {"url":"https://api.github.com/repos/wardy-uk1/ShiftWake-Alarm/releases/assets/1","id":1,"node_id":"RA_1",
             "name":"ShiftWake-Alarm-v1.2.3.apk","label":null,"content_type":"application/vnd.android.package-archive",
             "state":"uploaded","size":12345678,"download_count":3,"created_at":"2026-12-19T10:00:00Z",
             "updated_at":"2026-12-19T10:01:00Z",
             "browser_download_url":"https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v1.2.3/ShiftWake-Alarm-v1.2.3.apk"}
        """,
    ) = """
        {"url":"https://api.github.com/repos/wardy-uk1/ShiftWake-Alarm/releases/1","html_url":"https://github.com/wardy-uk1/ShiftWake-Alarm/releases/v1.2.3",
         "id":1,"node_id":"RE_1","tag_name":"$tag","target_commitish":"main","name":"v1.2.3","draft":$draft,"prerelease":$prerelease,
         "created_at":"2026-12-19T09:00:00Z","published_at":"2026-12-19T10:02:00Z",
         "author":{"login":"github-actions[bot]","id":41898282,"type":"Bot"},
         "assets":[$assets],"body":"## What's new\n- Updates from GitHub"}
    """.trimIndent()

    @Test
    fun parsesRealShape() {
        val info = assertNotNull(parseLatestRelease(release()))
        assertEquals("1.2.3", info.version)
        assertEquals("## What's new\n- Updates from GitHub", info.notes)
        assertEquals(
            "https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v1.2.3/ShiftWake-Alarm-v1.2.3.apk",
            info.apkUrl,
        )
        assertEquals(12345678L, info.apkSize)
        assertEquals(Instant.parse("2026-12-19T10:02:00Z"), info.publishedAt)
    }

    @Test
    fun ignoresPrereleaseAndDraft() {
        assertNull(parseLatestRelease(release(prerelease = true)))
        assertNull(parseLatestRelease(release(draft = true)))
    }

    @Test
    fun missingApkAssetIsNull() {
        assertNull(parseLatestRelease(release(assets = "")))
        // An asset with the wrong name (e.g. a source zip, or another version's APK) doesn't count.
        val wrong = """{"name":"ShiftWake-Alarm-v9.9.9.apk","size":5,"browser_download_url":"https://github.com/x/y.apk"}"""
        assertNull(parseLatestRelease(release(assets = wrong)))
    }

    @Test
    fun malformedIsNull() {
        assertNull(parseLatestRelease(""))
        assertNull(parseLatestRelease("not json"))
        assertNull(parseLatestRelease("[]"))
        assertNull(parseLatestRelease("""{"tag_name":"latest","assets":[]}"""))
        assertNull(parseLatestRelease(release(tag = "banana")))
    }

    @Test
    fun onlyGitHubHttpsDownloadsAreAccepted() {
        val http = """{"name":"ShiftWake-Alarm-v1.2.3.apk","size":5,"browser_download_url":"http://github.com/x/y.apk"}"""
        assertNull(parseLatestRelease(release(assets = http)))
    }

    @Test
    fun apkUrlOutsideRepoRejected() {
        fun withUrl(u: String) = release(assets = """{"name":"ShiftWake-Alarm-v1.2.3.apk","size":5,"browser_download_url":"$u"}""")
        assertNull(parseLatestRelease(withUrl("https://github.com/someone-else/ShiftWake-Alarm/releases/download/v1.2.3/ShiftWake-Alarm-v1.2.3.apk")))
        assertNull(parseLatestRelease(withUrl("https://github.com/wardy-uk1/ShiftWake-Alarm/raw/main/ShiftWake-Alarm-v1.2.3.apk")))
        assertNull(parseLatestRelease(withUrl("https://evil.example.com/wardy-uk1/ShiftWake-Alarm/releases/download/v1.2.3/a.apk")))
        assertNotNull(parseLatestRelease(withUrl("https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v1.2.3/ShiftWake-Alarm-v1.2.3.apk")))
    }

    @Test
    fun publishedReleaseWithoutAnApkIsStillRecognised() {
        assertTrue(isPublishedRelease(release(assets = "")))
        assertFalse(isPublishedRelease(release(prerelease = true)))
        assertFalse(isPublishedRelease("not json"))
    }

    @Test
    fun isNewerCases() {
        assertTrue(isNewer("1.0.10", "1.0.9"))
        assertTrue(isNewer("1.1.0", "1.0.99"))
        assertTrue(isNewer("v2.0.0", "1.9.9"))
        assertFalse(isNewer("1.0.0", "1.0.0"))
        assertFalse(isNewer("1.0.0", "1.0.1"))
        assertFalse(isNewer("garbage", "1.0.0"))
        assertFalse(isNewer("1.0.0", "garbage"))
        assertFalse(isNewer("1.0", "1.0.0"))
    }
}
