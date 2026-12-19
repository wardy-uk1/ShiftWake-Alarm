package uk.wardy.shiftwake.backup

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import uk.wardy.shiftwake.R
import uk.wardy.shiftwake.TestShiftWakeApp
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class BackupManifestTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    private val allDomains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    /** (section, element, domain, path) for every include/exclude in the resource. */
    private fun rules(res: Int): List<List<String>> {
        val p = context.resources.getXml(res)
        val out = mutableListOf<List<String>>()
        var section = ""
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType != XmlPullParser.START_TAG) continue
            if (p.name == "include" || p.name == "exclude") {
                out += listOf(section, p.name, p.getAttributeValue(null, "domain"), p.getAttributeValue(null, "path").orEmpty(),
                    p.getAttributeValue(null, "requireFlags").orEmpty())
            } else {
                section = p.name
            }
        }
        return out
    }

    @Test
    fun manifestExcludesCloudBackup() {
        val rules = rules(R.xml.data_extraction_rules)
        val cloud = rules.filter { it[0] == "cloud-backup" }
        assertTrue("cloud backup must not include anything", cloud.none { it[1] == "include" })
        assertEquals(allDomains, cloud.filter { it[1] == "exclude" }.map { it[2] }.toSet())
        assertTrue(cloud.all { it[3] == "." })

        val transfer = rules.filter { it[0] == "device-transfer" }
        assertTrue(transfer.none { it[1] == "exclude" })
        val included = transfer.map { it[2] to it[3] }.toSet()
        assertEquals(
            setOf("database" to ".", "sharedpref" to "settings.xml", "device_file" to "sounds"),
            included,
        )
    }

    @Test
    fun legacyRulesOnlyIncludeOnDeviceTransfer() {
        val rules = rules(R.xml.backup_rules)
        assertTrue(rules.all { it[1] == "include" && it[4] == "deviceToDeviceTransfer" })
        assertEquals(
            setOf("database" to ".", "sharedpref" to "settings.xml", "device_file" to "sounds"),
            rules.map { it[2] to it[3] }.toSet(),
        )
    }

    @Test
    fun manifestPointsAtTheRules() {
        val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).first { it.isFile }.readText()
        assertTrue(manifest.contains("android:allowBackup=\"true\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
    }
}
