package uk.wardy.shiftwake.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.wardy.shiftwake.core.update.ReleaseInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant

class DownloaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun info(size: Long) = ReleaseInfo("1.1.0", "n", "https://github.com/x/ShiftWake-Alarm-v1.1.0.apk", size, Instant.EPOCH)
    private fun opener(bytes: ByteArray, code: Int = 200) = HttpOpener { HttpStream(code, bytes.size.toLong(), ByteArrayInputStream(bytes)) }

    @Test
    fun downloadWritesTheFileAndReportsProgress() {
        val dir = File(tmp.root, "updates")
        val data = ByteArray(100_000) { it.toByte() }
        val seen = mutableListOf<Long>()
        val file = runBlocking { Downloader(dir, opener(data)).download(info(data.size.toLong())) { done, _ -> seen += done } }
        assertEquals("ShiftWake-1.1.0.apk", file.name)
        assertTrue(file.readBytes().contentEquals(data))
        assertEquals(data.size.toLong(), seen.last())
        assertEquals(listOf("ShiftWake-1.1.0.apk"), dir.list()!!.toList())
    }

    @Test
    fun downloadSizeMismatchFails() {
        val dir = File(tmp.root, "updates")
        val ex = runCatching {
            runBlocking { Downloader(dir, opener(ByteArray(900))).download(info(1000)) { _, _ -> } }
        }.exceptionOrNull()
        assertTrue(ex is UpdateException)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun downloadFailsOnHttpErrorAndOnOversizeAssets() {
        val dir = File(tmp.root, "updates")
        val bad = runCatching { runBlocking { Downloader(dir, opener(ByteArray(10), code = 404)).download(info(10)) { _, _ -> } } }
        assertTrue(bad.exceptionOrNull() is UpdateException)
        val huge = runCatching { runBlocking { Downloader(dir, opener(ByteArray(10))).download(info(MAX_APK_BYTES + 1)) { _, _ -> } } }
        assertTrue(huge.exceptionOrNull() is UpdateException)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cleanOldRemovesEarlierDownloads() {
        val dir = File(tmp.root, "updates").apply { mkdirs() }
        File(dir, "ShiftWake-1.0.5.apk").writeText("x")
        Downloader.cleanOld(dir)
        assertFalse(File(dir, "ShiftWake-1.0.5.apk").exists())
    }

    @Test
    fun prepareDeletesAFileThatFailsVerification() {
        val dir = File(tmp.root, "updates")
        val data = ByteArray(50)
        val installed = InstalledFacts("uk.wardy.shiftwake", 10000, setOf("AA"))
        val applier = UpdateApplier(Downloader(dir, opener(data)), installed) { ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("BB")) }
        val ex = runCatching { runBlocking { applier.prepare(info(50)) { _, _ -> } } }.exceptionOrNull()
        assertTrue(ex is UpdateException)
        assertEquals("This download isn't a genuine ShiftWake update, so it wasn't installed.", ex!!.message)
        assertTrue(dir.listFiles().orEmpty().isEmpty())

        val ok = UpdateApplier(Downloader(dir, opener(data)), installed) { ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("AA")) }
        assertTrue(runBlocking { ok.prepare(info(50)) { _, _ -> } }.isFile)
    }

    @Test
    fun serverSendsMoreThanApkSizeAborts() {
        val dir = File(tmp.root, "updates")
        val ex = runCatching {
            runBlocking { Downloader(dir, opener(ByteArray(5000))).download(info(1000)) { _, _ -> } }
        }.exceptionOrNull()
        assertTrue(ex is UpdateException)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
