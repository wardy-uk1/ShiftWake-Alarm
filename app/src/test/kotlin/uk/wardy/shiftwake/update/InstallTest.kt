package uk.wardy.shiftwake.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.awaitJobs
import uk.wardy.shiftwake.core.update.ReleaseInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class InstallTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val graph get() = (app as ShiftWakeApp).graph

    private class FakeSessions(private val failOn: String? = null) : InstallSessions {
        val calls = mutableListOf<String>()
        var size = -1L
        override fun create(size: Long, version: String): Int { calls += "create"; this.size = size; return 7 }
        override fun write(id: Int, apk: File) { calls += "write"; if (failOn == "write") throw java.io.IOException("disk full") }
        override fun commit(id: Int) { calls += "commit" }
        override fun abandon(id: Int) { calls += "abandon:$id" }
    }

    @Test
    fun installFailureAbandonsSession() {
        val apk = tmp.newFile("a.apk").apply { writeBytes(ByteArray(10)) }
        val sessions = FakeSessions(failOn = "write")
        val ex = runCatching { runBlocking { ApkInstaller(sessions, Dispatchers.IO).install(apk, "1.1.0") } }.exceptionOrNull()
        assertTrue(ex is UpdateException)
        assertEquals(listOf("create", "write", "abandon:7"), sessions.calls)
    }

    @Test
    fun installCreatesWritesAndCommitsOffTheMainThread() {
        val apk = tmp.newFile("b.apk").apply { writeBytes(ByteArray(10)) }
        val threads = mutableListOf<Thread>()
        val sessions = object : InstallSessions by FakeSessions() {
            override fun write(id: Int, apk: File) { threads += Thread.currentThread() }
        }
        runBlocking { ApkInstaller(sessions, Dispatchers.IO).install(apk, "1.1.0") }
        assertEquals(1, threads.size)
        assertTrue(threads.single() !== Thread.currentThread())
    }

    @Test
    fun sessionIsCreatedWithTheApkSize() {
        val apk = tmp.newFile("c.apk").apply { writeBytes(ByteArray(123)) }
        val sessions = FakeSessions()
        runBlocking { ApkInstaller(sessions, Dispatchers.IO).install(apk, "1.1.0") }
        assertEquals(123L, sessions.size)
        assertEquals(listOf("create", "write", "commit"), sessions.calls)
    }

    // ---- view model ordering

    private val release = ReleaseInfo("1.1.0", "n", "https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v1.1.0/ShiftWake-Alarm-v1.1.0.apk", 50, Instant.EPOCH)
    private val installed = InstalledFacts("uk.wardy.shiftwake", 10000, setOf("AA"))

    private fun vm(
        inspect: (File) -> ArchiveFacts?,
        canInstall: () -> Boolean,
        installs: MutableList<File>,
    ): UpdateViewModel {
        graph.updateHttp = HttpGet { _, _ ->
            HttpResponse(200, """{"tag_name":"v1.1.0","draft":false,"prerelease":false,"published_at":"2026-12-19T10:00:00Z","body":"n",
              "assets":[{"name":"ShiftWake-Alarm-v1.1.0.apk","size":50,"browser_download_url":"${release.apkUrl}"}]}""")
        }
        val opener = HttpOpener { HttpStream(200, 50, ByteArrayInputStream(ByteArray(50))) }
        val applier = UpdateApplier(Downloader(File(tmp.root, "updates"), opener), installed, inspect)
        val vm = UpdateViewModel(graph.updates, applier, { installs += it }, canInstall, "1.0.0")
        awaitJobs(vm.load())
        return vm
    }

    @Test
    fun installNeverCalledWhenVerifyFails() {
        val installs = mutableListOf<File>()
        val vm = vm({ ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("BB")) }, { true }, installs)
        awaitJobs(vm.install())
        assertTrue(installs.isEmpty())
        assertEquals("This download isn't a genuine ShiftWake update, so it wasn't installed.", vm.ui.value.message)
    }

    @Test
    fun permissionNeededDoesNotInstallAndResumesOnlyWhenReady() {
        val installs = mutableListOf<File>()
        var allowed = false
        val vm = vm({ ArchiveFacts("uk.wardy.shiftwake", 10001, setOf("AA")) }, { allowed }, installs)
        awaitJobs(vm.install())
        assertTrue(installs.isEmpty())
        assertTrue(vm.ui.value.needsInstallPermission)

        awaitJobs(vm.onResumed())
        assertTrue("still not allowed", installs.isEmpty())

        allowed = true
        awaitJobs(vm.onResumed())
        assertEquals(1, installs.size)
        assertEquals(false, vm.ui.value.needsInstallPermission)
    }

    // ---- result receiver

    @Test
    fun pendingActionWithoutAConfirmIntentPostsAFinishInstallingNotice() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val intent = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(InstallResultReceiver.EXTRA_VERSION, "1.1.0")
        InstallResultReceiver().onReceive(app as Context, intent)
        val posted = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertEquals("Tap to finish installing ShiftWake 1.1.0", posted.single().extras.getString("android.title"))
    }
}
