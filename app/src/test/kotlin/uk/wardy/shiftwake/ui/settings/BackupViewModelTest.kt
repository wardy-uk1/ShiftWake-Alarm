package uk.wardy.shiftwake.ui.settings

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.MainDispatcherRule
import uk.wardy.shiftwake.ShiftWakeApp
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.backup.toBackupLabel
import uk.wardy.shiftwake.ui.importer.PREF_ROSTER_NAME
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
class BackupViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val graph get() = (context as ShiftWakeApp).graph
    private val file = Uri.parse("content://test/backup")
    private val saved = ByteArrayOutputStream()
    private var readable: ByteArray = ByteArray(0)

    @Before
    fun setUp() {
        main.onFinished { graph.db.close() } // registered first, so it runs after the ViewModels are cancelled
    }

    private fun vm() = main.track(BackupViewModel(
        graph.backupWriter, graph.backupRestorer, graph.settings, graph.zone, { LocalDate.of(2026, 12, 19) },
        openIn = { ByteArrayInputStream(readable) }, openOut = { saved },
    ))

    private fun awaitUntil(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < end) { "Timed out waiting for $what" }
            Thread.sleep(10)
        }
    }

    @Test
    fun saveRestoreFlowShowsMessagesAndConfirms() {
        val vm = vm()
        val messages = CopyOnWriteArrayList<String>()
        CoroutineScope(Dispatchers.Unconfined).launch { vm.messages.collect { messages += it } }
        assertNull(vm.ui.value.lastBackup)

        graph.settings.edit().putString(PREF_ROSTER_NAME, "Jamie Rivers").commit()
        vm.save(file)
        awaitUntil("save") { "Backup saved" in messages }
        assertEquals(LocalDate.of(2026, 12, 19), vm.ui.value.lastBackup)
        assertEquals("19 Dec 2026", vm.ui.value.lastBackup!!.toBackupLabel())
        assertTrue(saved.size() > 0)

        // Restoring asks first and changes nothing until confirmed.
        readable = saved.toByteArray()
        graph.settings.edit().putString(PREF_ROSTER_NAME, "Someone Else").commit()
        vm.load(file)
        awaitUntil("summary") { vm.ui.value.pending != null }
        assertEquals("Someone Else", graph.settings.getString(PREF_ROSTER_NAME, null))
        assertTrue(vm.ui.value.pending!!.message().startsWith("This will replace your current data (6 shift types"))
        vm.confirmRestore()
        awaitUntil("restore") { "Backup restored" in messages }
        assertEquals("Jamie Rivers", graph.settings.getString(PREF_ROSTER_NAME, null))
        assertNull(vm.ui.value.pending)
    }

    @Test
    fun cancelledPickerAndBadFileChangeNothing() {
        val vm = vm()
        val messages = CopyOnWriteArrayList<String>()
        CoroutineScope(Dispatchers.Unconfined).launch { vm.messages.collect { messages += it } }
        vm.save(null)
        vm.load(null)
        assertEquals(0, saved.size())

        readable = byteArrayOf(1, 2, 3)
        vm.load(file)
        awaitUntil("error") { messages.isNotEmpty() }
        assertEquals("That isn't a ShiftWake backup file.", messages.single())
        assertNull(vm.ui.value.pending)
    }

    @Test
    fun failedSaveDiscardsThePartialFileAndSaysWhy() {
        val discarded = CopyOnWriteArrayList<Uri>()
        val broken = object : java.io.OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("disk full")
        }
        val vm = main.track(BackupViewModel(
            graph.backupWriter, graph.backupRestorer, graph.settings, graph.zone, { LocalDate.of(2026, 12, 19) },
            openIn = { null }, openOut = { broken }, discard = { discarded += it },
        ))
        val messages = CopyOnWriteArrayList<String>()
        CoroutineScope(Dispatchers.Unconfined).launch { vm.messages.collect { messages += it } }
        vm.save(file)
        awaitUntil("error") { messages.isNotEmpty() }
        assertEquals("Couldn't save the backup", messages.single())
        assertEquals(listOf(file), discarded.toList())
        assertNull(vm.ui.value.lastBackup)
    }

    @Test
    fun partialRestoreSaysSettingsWereNotApplied() {
        readable = ByteArrayOutputStream().also { out -> kotlinx.coroutines.runBlocking { graph.backupWriter.write(out) } }.toByteArray()
        val failing = object : android.content.SharedPreferences by graph.settings {
            override fun edit(): android.content.SharedPreferences.Editor {
                val e = graph.settings.edit()
                return object : android.content.SharedPreferences.Editor by e { override fun commit() = false }
            }
        }
        val vm = main.track(BackupViewModel(
            graph.backupWriter,
            uk.wardy.shiftwake.backup.BackupRestorer(graph.db, graph.sounds, failing, graph.clockBackupStore),
            graph.settings, graph.zone, { LocalDate.of(2026, 12, 19) },
            openIn = { ByteArrayInputStream(readable) }, openOut = { saved },
        ))
        val messages = CopyOnWriteArrayList<String>()
        CoroutineScope(Dispatchers.Unconfined).launch { vm.messages.collect { messages += it } }
        vm.load(file)
        awaitUntil("summary") { vm.ui.value.pending != null }
        vm.confirmRestore()
        awaitUntil("restore") { messages.isNotEmpty() }
        assertEquals("Backup restored, but some settings couldn't be applied", messages.single())
    }
}
