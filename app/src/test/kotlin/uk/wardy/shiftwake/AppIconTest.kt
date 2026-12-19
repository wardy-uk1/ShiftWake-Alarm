package uk.wardy.shiftwake

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.alarm.CachedAlarm
import uk.wardy.shiftwake.alarm.NextAlarmNotifier
import uk.wardy.shiftwake.ring.RingService
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class AppIconTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun launcherIconsAreAdaptiveWithMonochromeLayer() {
        listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round).forEach { id ->
            val icon = ResourcesCompat.getDrawable(context.resources, id, context.theme)
            assertTrue("$id is $icon", icon is AdaptiveIconDrawable)
            icon as AdaptiveIconDrawable
            assertNotNull(icon.background)
            assertNotNull(icon.foreground)
            assertNotNull(icon.monochrome)
        }
    }

    @Test
    fun manifestUsesTheLauncherIcons() {
        val info = context.packageManager.getApplicationInfo(context.packageName, 0)
        assertEquals(R.mipmap.ic_launcher, info.icon)
    }

    @Test
    fun everyNotificationUsesTheShiftWakeSmallIcon() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifier = NextAlarmNotifier(context)
        notifier.show(CachedAlarm(TestShiftWakeApp.TEST_NOW.plusSeconds(3600), LocalDate.of(2026, 12, 18), LocalTime.of(23, 0), 0, "Night"))
        notifier.showAlarmProblem()
        notifier.showBackupPrompt()

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = shadowOf(nm).allNotifications
        assertEquals(3, posted.size)
        posted.forEach { assertEquals(R.drawable.ic_stat_shiftwake, it.smallIcon.resId) }

        val service = Robolectric.buildService(
            RingService::class.java,
            RingService.startIntent(context, LocalDate.of(2026, 12, 18).toEpochDay(), LocalTime.of(23, 0).toSecondOfDay(), 0, "Night"),
        ).create()
        service.startCommand(0, 1)
        val ring = shadowOf(service.get()).lastForegroundNotification
        assertNotNull(ring)
        assertEquals(R.drawable.ic_stat_shiftwake, ring.smallIcon.resId)
    }
}
