package uk.wardy.shiftwake.update

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class UpdateWorkerTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val graph get() = (app as ShiftWakeApp).graph

    private fun releaseJson(version: String) = """
        {"tag_name":"v$version","draft":false,"prerelease":false,"published_at":"2026-12-19T10:00:00Z","body":"Notes",
         "assets":[{"name":"ShiftWake-Alarm-v$version.apk","size":1000,
         "browser_download_url":"https://github.com/wardy-uk1/ShiftWake-Alarm/releases/download/v$version/ShiftWake-Alarm-v$version.apk"}]}
    """.trimIndent()

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        graph.settings.edit().clear().commit()
        app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    private fun runWorker() = runBlocking {
        TestListenableWorkerBuilder<UpdateWorker>(app as Context).build().doWork()
    }

    private fun posted() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun workerPostsOneNotificationPerVersion() {
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.1.0")) }
        runWorker()
        assertEquals(1, posted().size)
        val n = posted().single()
        assertEquals("ShiftWake 1.1.0 is available", n.extras.getString("android.title"))
        assertEquals("Tap to see what's new", n.extras.getString("android.text"))
        assertEquals(UpdateNotifier.CHANNEL_ID, n.channelId)

        // The next day's check finds the same version: still one notification, and it is not re-posted.
        app.getSystemService(NotificationManager::class.java).cancelAll()
        runWorker()
        assertEquals(0, posted().size)

        // A newer version notifies again.
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.2.0")) }
        runWorker()
        assertEquals(1, posted().size)
        assertEquals("ShiftWake 1.2.0 is available", posted().single().extras.getString("android.title"))
    }

    @Test
    fun dismissedVersionNotNotified() {
        graph.updateStore.dismissedVersion = "1.1.0"
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.1.0")) }
        runWorker()
        assertEquals(0, posted().size)
    }

    @Test
    fun failedAndUpToDateChecksStayQuiet() {
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(429, "") }
        runWorker()
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.0.0")) }
        runWorker()
        assertEquals(0, posted().size)
        // Only the successful check counts as "last checked".
        assertTrue(graph.updateStore.lastCheckMs > 0)
    }

    @Test
    fun failedCheckDoesNotCountAsChecked() {
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(429, "") }
        runWorker()
        assertEquals(0L, graph.updateStore.lastCheckMs)
    }

    @Test
    fun notificationsNotAllowedDoesNotMarkTheVersionSeen() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.1.0")) }
        runWorker()
        assertEquals(0, posted().size)
        assertEquals(null, graph.updateStore.lastSeenVersion)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runWorker()
        assertEquals(1, posted().size)
        assertEquals("1.1.0", graph.updateStore.lastSeenVersion)
    }

    @Test
    fun settingSwitchSchedulesAndCancelsWork() {
        fun states() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UpdateScheduler.WORK_NAME).get().map { it.state }
        graph.setUpdateAutoCheck(true)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states())
        val info = WorkManager.getInstance(app).getWorkInfosForUniqueWork(UpdateScheduler.WORK_NAME).get().single()
        assertEquals(androidx.work.NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertEquals(java.util.concurrent.TimeUnit.HOURS.toMillis(24), info.periodicityInfo!!.repeatIntervalMillis)
        // Switching on twice keeps the one request.
        graph.setUpdateAutoCheck(true)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states())
        assertTrue(graph.updateStore.autoCheck)
        graph.setUpdateAutoCheck(false)
        assertEquals(listOf(WorkInfo.State.CANCELLED), states())
        assertEquals(false, graph.updateStore.autoCheck)
    }

    @Test
    fun autoCheckDefaultsOnAndTheWorkerSkipsWhenOff() {
        assertTrue(graph.updateStore.autoCheck)
        graph.updateStore.autoCheck = false
        graph.updateHttp = HttpGet { _, _ -> HttpResponse(200, releaseJson("1.1.0")) }
        runWorker()
        assertEquals(0, posted().size)
    }
}
