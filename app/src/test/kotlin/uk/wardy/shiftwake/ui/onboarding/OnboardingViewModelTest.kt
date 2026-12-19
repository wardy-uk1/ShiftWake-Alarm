package uk.wardy.shiftwake.ui.onboarding

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.wardy.shiftwake.TestShiftWakeApp
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.data.RotaRepository
import uk.wardy.shiftwake.data.ShiftWakeDb
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import androidx.lifecycle.SavedStateHandle
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestShiftWakeApp::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("Europe/London")
    private lateinit var db: ShiftWakeDb
    private lateinit var repo: RotaRepository
    private lateinit var vm: OnboardingViewModel
    private val handle = SavedStateHandle()
    private val clock = MutableClock(TestShiftWakeApp.TEST_NOW)

    private class MutableClock(var now: Instant, private val z: ZoneId = ZoneOffset.UTC) : Clock() {
        override fun getZone(): ZoneId = z
        override fun withZone(zone: ZoneId): Clock = MutableClock(now, zone).also { it.now = now }.let { c ->
            object : Clock() {
                override fun getZone(): ZoneId = zone
                override fun withZone(zone: ZoneId): Clock = this@MutableClock.withZone(zone)
                override fun instant(): Instant = this@MutableClock.now
            }
        }
        override fun instant(): Instant = now
    }
    private val prefs get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        prefs.edit().clear().commit()
        db = ShiftWakeDb.createInMemory(context)
        repo = RotaRepository(db)
        vm = OnboardingViewModel(repo, prefs, clock, zone, SoundStore(context), handle)
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun id(name: String) = repo.observeShiftTypes().first().first { it.name == name }.id

    private fun newType(name: String, code: String) = ShiftType(
        0, name, code, 0xFF4F8FC0.toInt(), LocalTime.of(6, 0), LocalTime.of(14, 0),
        60, null, true, 9, 3, true,
    )

    @Test
    fun anchorFromDayOfCycle() {
        assertEquals(LocalDate.of(2026, 12, 16), vm.anchorFor(LocalDate.of(2026, 12, 18), 3))
        assertEquals(LocalDate.of(2026, 12, 18), vm.anchorFor(LocalDate.of(2026, 12, 18), 1))
    }

    @Test
    fun finishPersistsCycle() = runBlocking {
        val e = id("Early")
        val o = id("Off")
        vm.append(e)
        vm.append(e)
        vm.append(o)
        vm.setDayOfCycle(2)
        vm.finish()
        val cycle = db.cycle().get()!!.toModel()
        assertEquals(listOf(e, e, o), cycle.pattern)
        assertEquals(LocalDate.of(2026, 12, 18).minusDays(1), cycle.anchorDate)
        assertTrue(prefs.getBoolean("onboarded", false))
        assertNotNull(vm.nextAlarm.value)
    }

    @Test
    fun emptyPatternRejected() = runBlocking {
        vm.finish()
        assertNull(db.cycle().get())
        assertFalse(prefs.getBoolean("onboarded", false))
        assertNotNull(vm.error.value)
    }

    @Test
    fun patternIsLimitedTo56Days() = runBlocking {
        val e = id("Early")
        repeat(60) { vm.append(e) }
        assertEquals(56, vm.pattern.value.size)
    }

    @Test
    fun uniqueShortCodeEnforced() = runBlocking {
        assertNotNull(vm.saveShiftType(newType("Day", "E")))
        assertNotNull(vm.saveShiftType(newType("Day", "e")))
        assertNotNull(vm.saveShiftType(newType("", "D")))
        assertNotNull(vm.saveShiftType(newType("Day", "")))
        assertNotNull(vm.saveShiftType(newType("Day", "DAY")))
        assertNull(vm.saveShiftType(newType("Day", "D")))
        // Editing a type may keep its own code.
        val saved = repo.observeShiftTypes().first().first { it.shortCode == "D" }
        assertNull(vm.saveShiftType(saved.copy(name = "Days")))
        assertEquals(7, repo.observeShiftTypes().first().size)
    }

    @Test
    fun deleteInUseTypeReportsMessage() = runBlocking {
        val e = id("Early")
        vm.append(e)
        vm.setDayOfCycle(1)
        vm.finish()
        assertNotNull(vm.deleteShiftType(e))
        assertNull(vm.deleteShiftType(id("Sick")))
    }

    @Test
    fun importedSoundCopiedToProtectedStorage() = runBlocking {
        val src = Uri.parse("content://fake.provider/music/wake up.mp3")
        shadowOf(context.contentResolver).registerInputStream(src, ByteArrayInputStream(ByteArray(2048) { 7 }))
        val stored = vm.importSound(src).getOrThrow()
        val uri = Uri.parse(stored)
        assertEquals("file", uri.scheme)
        val file = File(uri.path!!)
        val soundsDir = File(context.createDeviceProtectedStorageContext().filesDir, "sounds")
        assertEquals(soundsDir.canonicalFile, file.parentFile!!.canonicalFile)
        assertEquals(2048L, file.length())
    }

    @Test
    fun oversizedSoundRejected() = runBlocking {
        val src = Uri.parse("content://fake.provider/music/huge.mp3")
        shadowOf(context.contentResolver).registerInputStream(src, object : InputStream() {
            override fun read() = 1
            override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill(1, off, off + len); return len }
        })
        val r = vm.importSound(src)
        assertTrue(r.isFailure)
        assertEquals("That file's too big — pick one under 20 MB.", r.exceptionOrNull()!!.message)
        val soundsDir = File(context.createDeviceProtectedStorageContext().filesDir, "sounds")
        assertEquals(0, soundsDir.listFiles()?.size ?: 0)
    }

    @Test
    fun replacedSoundFileDeletedWhenUnused() = runBlocking {
        val a = Uri.parse("content://fake.provider/music/a.mp3")
        val b = Uri.parse("content://fake.provider/music/b.mp3")
        shadowOf(context.contentResolver).registerInputStream(a, ByteArrayInputStream(ByteArray(10)))
        shadowOf(context.contentResolver).registerInputStream(b, ByteArrayInputStream(ByteArray(10)))
        val first = vm.importSound(a).getOrThrow()
        assertNull(vm.saveShiftType(newType("Day", "D").copy(ringtoneUri = first)))
        val saved = repo.observeShiftTypes().first().first { it.shortCode == "D" }
        val second = vm.importSound(b).getOrThrow()
        assertNull(vm.saveShiftType(saved.copy(ringtoneUri = second)))
        assertFalse(File(Uri.parse(first).path!!).exists())
        assertTrue(File(Uri.parse(second).path!!).exists())
    }

    @Test
    fun finishFailureStaysAndShowsError() = runBlocking {
        vm.append(id("Early"))
        db.openHelper.writableDatabase.execSQL("DROP TABLE cycle")
        val r = vm.finish()
        assertTrue(r.isFailure)
        assertNotNull(vm.error.value)
        assertFalse(prefs.getBoolean("onboarded", false))
    }

    @Test
    fun draftRestoredFromSavedState() = runBlocking {
        val e = id("Early")
        val o = id("Off")
        vm.append(e)
        vm.append(o)
        vm.setDayOfCycle(2)
        val revived = OnboardingViewModel(repo, prefs, clock, zone, SoundStore(context), handle)
        assertEquals(listOf(e, o), revived.pattern.value)
        assertEquals(LocalDate.of(2026, 12, 17), revived.anchor.value)
        assertEquals(2, revived.dayOfCycle(revived.pattern.value, revived.anchor.value))
    }

    @Test
    fun reenteringCycleDiscardsUnsavedDraft() = runBlocking {
        val e = id("Early")
        vm.append(e)
        vm.finish()
        vm.append(id("Off"))
        assertEquals(2, vm.pattern.value.size)
        vm.loadSaved().join()
        assertEquals(listOf(e), vm.pattern.value)
    }

    @Test
    fun anchorStableAcrossMidnight() = runBlocking {
        val e = id("Early")
        vm.append(e)
        vm.append(e)
        vm.append(id("Off"))
        vm.setDayOfCycle(2)
        clock.now = clock.now.plusSeconds(24 * 3600)
        vm.finish()
        assertEquals(LocalDate.of(2026, 12, 17), db.cycle().get()!!.toModel().anchorDate)
        // The next day is now day 3 of the pattern.
        assertEquals(3, vm.dayOfCycle(vm.pattern.value, vm.anchor.value))
    }

    @Test
    fun sweepDeletesUnreferenced() {
        val store = SoundStore(context)
        val a = Uri.parse("content://fake.provider/a.mp3")
        val b = Uri.parse("content://fake.provider/b.mp3")
        shadowOf(context.contentResolver).registerInputStream(a, ByteArrayInputStream(ByteArray(10)))
        shadowOf(context.contentResolver).registerInputStream(b, ByteArrayInputStream(ByteArray(10)))
        val keep = store.import(a)
        val drop = store.import(b)
        store.sweepUnused(setOf(keep))
        assertTrue(File(Uri.parse(keep).path!!).exists())
        assertFalse(File(Uri.parse(drop).path!!).exists())
    }

    @Test
    fun soundKeptWhileAnotherTypeUsesIt() = runBlocking {
        val src = Uri.parse("content://fake.provider/shared.mp3")
        shadowOf(context.contentResolver).registerInputStream(src, ByteArrayInputStream(ByteArray(10)))
        val shared = vm.importSound(src).getOrThrow()
        assertNull(vm.saveShiftType(newType("One", "1").copy(ringtoneUri = shared)))
        assertNull(vm.saveShiftType(newType("Two", "2").copy(ringtoneUri = shared)))
        val one = repo.observeShiftTypes().first().first { it.shortCode == "1" }
        assertNull(vm.saveShiftType(one.copy(ringtoneUri = null)))
        assertTrue(File(Uri.parse(shared).path!!).exists())
    }

    @Test
    fun abandonedDraftSoundDeleted() = runBlocking {
        val src = Uri.parse("content://fake.provider/draft.mp3")
        shadowOf(context.contentResolver).registerInputStream(src, ByteArrayInputStream(ByteArray(10)))
        val draft = vm.importSound(src).getOrThrow()
        vm.discardDraftSounds()
        assertFalse(File(Uri.parse(draft).path!!).exists())
    }

    @Test
    fun sameStartAndEndRejectedForWorkingType() = runBlocking {
        val t = newType("Day", "D").copy(end = LocalTime.of(6, 0))
        assertEquals("Start and end can't be the same", vm.saveShiftType(t))
    }

    @Test
    fun deleteFailureGivesFriendlyMessage() = runBlocking {
        val sick = id("Sick")
        db.openHelper.writableDatabase.execSQL("DROP TABLE day_override")
        assertNotNull(vm.deleteShiftType(sick))
    }
}
