package uk.wardy.shiftwake.update

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class ManifestPermissionsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun manifestPermissionsMatchAllowList() {
        val file = listOf(".github/allowed-permissions.txt", "../.github/allowed-permissions.txt").map(::File).first { it.isFile }
        val allowed = file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
        val declared = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
        assertEquals("Update .github/allowed-permissions.txt together with the manifest", allowed, declared)
        assertTrue("android.permission.INTERNET" in declared)
        assertTrue("android.permission.REQUEST_INSTALL_PACKAGES" in declared)
    }
}
