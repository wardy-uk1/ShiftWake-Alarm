package uk.wardy.shiftwake.core.rota

import uk.wardy.shiftwake.core.model.Cycle
import uk.wardy.shiftwake.core.model.DayOverride
import uk.wardy.shiftwake.core.model.Holiday
import uk.wardy.shiftwake.core.model.OverrideKind
import uk.wardy.shiftwake.core.model.ShiftType
import uk.wardy.shiftwake.core.model.Source
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RotaResolverTest {

    private fun type(id: Long, name: String, code: String, start: String, end: String, working: Boolean = true) =
        ShiftType(
            id = id, name = name, shortCode = code, colorArgb = 0xFF000000.toInt(),
            start = LocalTime.parse(start), end = LocalTime.parse(end),
            alarmOffsetMinutes = 90, ringtoneUri = null, vibrate = true,
            snoozeMinutes = 5, maxSnoozes = 3, isWorking = working,
        )

    private val early = type(1, "Early", "E", "06:00", "14:00")
    private val late = type(2, "Late", "L", "14:00", "22:00")
    private val night = type(3, "Night", "N", "22:00", "06:00")
    private val off = type(4, "Off", "O", "00:00", "00:00", working = false)
    private val types = listOf(early, late, night, off).associateBy { it.id }

    private val anchor = LocalDate.of(2026, 12, 1)
    private val cycle = Cycle(anchor, listOf(1, 1, 2, 2, 3, 3, 4, 4))

    private fun override(
        date: LocalDate,
        kind: OverrideKind,
        typeId: Long? = null,
        customStart: LocalTime? = null,
        customEnd: LocalTime? = null,
    ) = DayOverride(date, kind, typeId, customStart, customEnd, note = null, source = Source.MANUAL)

    private fun resolver(
        overrides: List<DayOverride> = emptyList(),
        skips: Set<LocalDate> = emptySet(),
        cycle: Cycle? = this.cycle,
    ) = RotaResolver(types, cycle, overrides.groupBy { it.date }, skips)

    private fun codes(day: uk.wardy.shiftwake.core.model.ResolvedDay) = day.shifts.map { it.type.shortCode }

    @Test
    fun cycleSlotFromAnchor() {
        val r = resolver()
        assertEquals(listOf("E"), codes(r.resolveDay(LocalDate.of(2026, 12, 1))))
        assertEquals(listOf("N"), codes(r.resolveDay(LocalDate.of(2026, 12, 5))))
        assertEquals(listOf("E"), codes(r.resolveDay(LocalDate.of(2026, 12, 9))))
        assertFalse(r.resolveDay(LocalDate.of(2026, 12, 1)).fromOverride)
        assertNull(r.resolveDay(LocalDate.of(2026, 12, 1)).status)
    }

    @Test
    fun dateBeforeAnchorUsesFloorMod() {
        // 2026-11-30 is one day before the anchor: index 7, which is Off.
        val day = resolver().resolveDay(LocalDate.of(2026, 11, 30))
        assertTrue(day.shifts.isEmpty())
    }

    @Test
    fun swapReplacesCycleShift() {
        val d = LocalDate.of(2026, 12, 1)
        val day = resolver(listOf(override(d, OverrideKind.SWAP, 2))).resolveDay(d)
        assertEquals(listOf("L"), codes(day))
        assertTrue(day.fromOverride)
    }

    @Test
    fun overtimeAddsShift() {
        val d = LocalDate.of(2026, 12, 1)
        val day = resolver(listOf(override(d, OverrideKind.OVERTIME, 2))).resolveDay(d)
        assertEquals(listOf("E", "L"), codes(day))
        assertEquals(listOf(false, true), day.shifts.map { it.isOvertime })
        assertNull(day.status)
        assertTrue(day.fromOverride)
    }

    @Test
    fun overtimeOnOffDay() {
        val d = LocalDate.of(2026, 12, 7)
        val day = resolver(listOf(override(d, OverrideKind.OVERTIME, 1))).resolveDay(d)
        assertEquals(listOf("E"), codes(day))
        assertTrue(day.shifts.single().isOvertime)
    }

    @Test
    fun leaveClearsWorkingShifts() {
        val d = LocalDate.of(2026, 12, 1)
        val day = resolver(listOf(override(d, OverrideKind.LEAVE))).resolveDay(d)
        assertTrue(day.shifts.isEmpty())
        assertEquals(OverrideKind.LEAVE, day.status)
        assertTrue(day.fromOverride)
    }

    @Test
    fun sickAndOffAlsoReplace() {
        val d = LocalDate.of(2026, 12, 1)
        for (kind in listOf(OverrideKind.SICK, OverrideKind.OFF)) {
            val day = resolver(listOf(override(d, kind))).resolveDay(d)
            assertTrue(day.shifts.isEmpty())
            assertEquals(kind, day.status)
        }
    }

    @Test
    fun customTimesOverrideTypeTimes() {
        val d = LocalDate.of(2026, 12, 1)
        val ov = override(d, OverrideKind.SWAP, 2, LocalTime.of(6, 0), LocalTime.of(12, 0))
        val shift = resolver(listOf(ov)).resolveDay(d).shifts.single()
        assertEquals(LocalTime.of(6, 0), shift.start)
        assertEquals(LocalTime.of(12, 0), shift.end)
    }

    @Test
    fun swapAndOvertimeOnSameDay() {
        val d = LocalDate.of(2026, 12, 1)
        val day = resolver(
            listOf(override(d, OverrideKind.SWAP, 3), override(d, OverrideKind.OVERTIME, 2)),
        ).resolveDay(d)
        assertEquals(listOf("N", "L"), codes(day))
        assertEquals(listOf(false, true), day.shifts.map { it.isOvertime })
        assertNull(day.status)
    }

    @Test
    fun skipMarksDay() {
        val d = LocalDate.of(2026, 12, 1)
        val day = resolver(skips = setOf(d)).resolveDay(d)
        assertTrue(day.alarmSkipped)
        assertEquals(listOf("E"), codes(day))
        assertFalse(resolver().resolveDay(d).alarmSkipped)
    }

    @Test
    fun noCycleNoOverride() {
        val day = resolver(cycle = null).resolveDay(LocalDate.of(2026, 12, 1))
        assertTrue(day.shifts.isEmpty())
        assertNull(day.status)
        assertFalse(day.fromOverride)
    }

    @Test
    fun customSwapWithoutType() {
        val d = LocalDate.of(2026, 12, 1)
        val ov = override(d, OverrideKind.SWAP, null, LocalTime.of(7, 0), LocalTime.of(15, 0))
        val shift = resolver(listOf(ov)).resolveDay(d).shifts.single()
        assertEquals(ShiftType.custom(LocalTime.of(7, 0), LocalTime.of(15, 0)), shift.type)
        assertEquals(-1L, shift.type.id)
        assertEquals("C", shift.type.shortCode)
        assertEquals(60, shift.type.alarmOffsetMinutes)
        assertEquals(LocalTime.of(7, 0), shift.start)
        assertEquals(LocalTime.of(15, 0), shift.end)
        assertFalse(shift.isOvertime)
    }

    @Test
    fun customOvertimeWithoutType() {
        val d = LocalDate.of(2026, 12, 7)
        val ov = override(d, OverrideKind.OVERTIME, null, LocalTime.of(18, 0), LocalTime.of(22, 0))
        val shift = resolver(listOf(ov)).resolveDay(d).shifts.single()
        assertEquals("Custom", shift.type.name)
        assertTrue(shift.isOvertime)
        assertEquals(LocalTime.of(18, 0), shift.start)
    }

    @Test
    fun nullTypeWithoutCustomTimesYieldsNoShift() {
        val d = LocalDate.of(2026, 12, 7)
        assertTrue(resolver(listOf(override(d, OverrideKind.OVERTIME))).resolveDay(d).shifts.isEmpty())
    }

    @Test
    fun cycleOffDayExposesRestType() {
        val offDay = LocalDate.of(2026, 12, 7)
        assertEquals(off, resolver().resolveDay(offDay).restType)
        assertNull(resolver().resolveDay(LocalDate.of(2026, 12, 1)).restType)
        assertNull(resolver(listOf(override(offDay, OverrideKind.LEAVE))).resolveDay(offDay).restType)
        assertNull(resolver(listOf(override(offDay, OverrideKind.OVERTIME, 1))).resolveDay(offDay).restType)
        assertNull(resolver(cycle = null).resolveDay(offDay).restType)
    }

    @Test
    fun holidayCoversInclusiveRangeAndKeepsShift() {
        val h = Holiday(7, LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 3), "Skiing")
        val r = RotaResolver(types, cycle, emptyMap(), emptySet(), listOf(h))
        assertNull(r.resolveDay(LocalDate.of(2026, 12, 1)).holiday)
        assertEquals(h, r.resolveDay(LocalDate.of(2026, 12, 2)).holiday)
        assertEquals(h, r.resolveDay(LocalDate.of(2026, 12, 3)).holiday)
        assertNull(r.resolveDay(LocalDate.of(2026, 12, 4)).holiday)
        assertEquals(listOf("E"), codes(r.resolveDay(LocalDate.of(2026, 12, 2))))
    }

    @Test
    fun firstOverlappingHolidayWins() {
        val a = Holiday(1, LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 5), "A")
        val b = Holiday(2, LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 6), "B")
        val r = RotaResolver(types, cycle, emptyMap(), emptySet(), listOf(a, b))
        assertEquals(a, r.resolveDay(LocalDate.of(2026, 12, 4)).holiday)
        assertEquals(b, r.resolveDay(LocalDate.of(2026, 12, 6)).holiday)
    }

    @Test
    fun noteExposedOnDay() {
        val noted = LocalDate.of(2026, 12, 2)
        val r = RotaResolver(types, cycle, emptyMap(), emptySet(), notes = mapOf(noted to "Dentist 3pm"))
        assertEquals("Dentist 3pm", r.resolveDay(noted).note)
        assertNull(r.resolveDay(LocalDate.of(2026, 12, 3)).note)
        // A note does not change the shift.
        assertEquals(listOf("E"), codes(r.resolveDay(noted)))
    }
}
