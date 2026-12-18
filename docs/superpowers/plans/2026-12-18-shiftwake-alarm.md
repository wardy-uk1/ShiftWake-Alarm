# ShiftWake Alarm Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build ShiftWake Alarm, an Android app that knows the user's shift rota (a base cycle plus overrides) and sets the right alarm for each shift automatically. It includes a calendar, roster import and a Home Screen widget.

**Architecture:** There are two Gradle modules. `core` is pure Kotlin/JVM and holds the domain model, rota resolution, next-alarm calculation and roster text parsing. All the hard logic lives there, with fast unit tests. `app` is the Android layer: Room storage, the AlarmManager scheduler, the ringing service, Compose UI, import sources (CSV/XLSX, PDF, OCR) and the Glance widget.

**Tech Stack:** Kotlin 2.x, Gradle (Kotlin DSL, version catalog), Jetpack Compose + Material 3, Room, Jetpack Glance, ML Kit Text Recognition (bundled), PdfBox-Android, FastExcel reader (xlsx), JUnit 5 (core), JUnit 4 + Robolectric (app), kotlinx-coroutines.

**Spec:** `docs/superpowers/specs/2026-12-18-shiftwake-alarm-design.md`

## Global Constraints

- applicationId `uk.wardy.shiftwake`; app name "ShiftWake Alarm".
- minSdk 26, targetSdk 35, compileSdk 35.
- No `INTERNET` permission in the merged manifest, ever. Libraries such as ML Kit may add it, so the app manifest declares `<uses-permission android:name="android.permission.INTERNET" tools:node="remove"/>` from Task 1 onward.
- Time zone: all scheduling uses `ZoneId.of("Europe/London")` through an injectable `Clock`/`ZoneId`. Never use the device default directly in `core`.
- A shift belongs to the date it **starts**.
- Overtime adds a shift; LEAVE / SICK / OFF replace the day's shift.
- Only the single next alarm is scheduled, via `AlarmManager.setAlarmClock()`.
- Imports save nothing until the user taps Save. On conflicts, manual overrides win by default.
- Dark only: background `#000000`, off-white text, one accent colour. No light theme.
- Seeded shift types: Early, Late, Night, Off, Leave, Sick.

## Review Focus

1. **Night shift across a BST/GMT change** (e.g. Night starting Sat 28 Mar 2026 22:00). The alarm fires at the correct local wall-clock time, and the end time is the next day. Covered in Task 2.
2. **Editing the rota after today's alarm time has passed** but before the shift starts. Don't ring retroactively; schedule the next future alarm. Covered in Task 2.
3. **Dates before the cycle anchor.** The cycle index must stay non-negative (`floorMod`). Covered in Task 1.
4. **UK date ambiguity and year rollover in imports.** `01/02` means 1 February. A roster for Dec→Jan with no year puts January in the next year. Covered in Task 9.
5. **Reboot during an active snooze.** The snoozed alarm is restored, not lost. Covered in Task 4.

---

### Task 1: Project scaffold, core model, rota resolution

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle.properties`, Gradle wrapper, `.gitignore`, `README.md`
- Create: `core/build.gradle.kts` (kotlin-jvm, JUnit 5)
- Create: `core/src/main/kotlin/uk/wardy/shiftwake/core/model/Models.kt`
- Create: `core/src/main/kotlin/uk/wardy/shiftwake/core/rota/RotaResolver.kt`
- Test: `core/src/test/kotlin/uk/wardy/shiftwake/core/rota/RotaResolverTest.kt`
- Create: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/uk/wardy/shiftwake/MainActivity.kt` (empty Compose screen, dark theme `ShiftWakeTheme`)

**Interfaces:**
- Produces (in `core.model`):
  - `data class ShiftType(val id: Long, val name: String, val shortCode: String, val colorArgb: Int, val start: LocalTime, val end: LocalTime, val alarmOffsetMinutes: Int, val ringtoneUri: String?, val vibrate: Boolean, val snoozeMinutes: Int, val maxSnoozes: Int, val isWorking: Boolean)`
  - `data class Cycle(val anchorDate: LocalDate, val pattern: List<Long>)` (ShiftType ids; Off is a ShiftType)
  - `enum class OverrideKind { SWAP, OVERTIME, LEAVE, SICK, OFF }`
  - `enum class Source { MANUAL, IMPORT }`
  - `data class DayOverride(val date: LocalDate, val kind: OverrideKind, val shiftTypeId: Long?, val customStart: LocalTime?, val customEnd: LocalTime?, val note: String?, val source: Source)`
  - `data class ResolvedShift(val date: LocalDate, val type: ShiftType, val start: LocalTime, val end: LocalTime, val isOvertime: Boolean)`
  - `data class ResolvedDay(val date: LocalDate, val shifts: List<ResolvedShift>, val status: OverrideKind?, val fromOverride: Boolean, val alarmSkipped: Boolean)`
- Produces: `class RotaResolver(types: Map<Long, ShiftType>, cycle: Cycle?, overrides: Map<LocalDate, List<DayOverride>>, skips: Set<LocalDate>) { fun resolveDay(date: LocalDate): ResolvedDay }`

- [ ] **Step 1: Scaffold the Gradle build** with the `core` and `app` modules. `./gradlew help` succeeds.
- [ ] **Step 2: Write the failing tests** in `RotaResolverTest`:
  - `cycleSlotFromAnchor`: pattern `[E,E,L,L,N,N,O,O]`, anchor 2026-12-01. Then 2026-12-01 → E, 2026-12-05 → N, 2026-12-09 → E.
  - `dateBeforeAnchorUsesFloorMod`: 2026-11-30 → O (index 7).
  - `swapReplacesCycleShift`: SWAP to L on an E day → shifts == [L], fromOverride true.
  - `overtimeAddsShift`: OVERTIME Late on an E day → shifts == [E, L(isOvertime=true)].
  - `overtimeOnOffDay`: OVERTIME E on an O day → shifts == [E], no Off shift listed.
  - `leaveClearsWorkingShifts`: LEAVE → shifts empty, status LEAVE.
  - `customTimesOverrideTypeTimes`: SWAP with customStart 06:00 → ResolvedShift.start == 06:00.
  - `skipMarksDay`: date in skips → alarmSkipped true, shifts unchanged.
  - `noCycleNoOverride`: cycle null → shifts empty.
- [ ] **Step 3: Run** `./gradlew :core:test`. Expected: FAIL (unresolved references).
- [ ] **Step 4: Implement the models and `RotaResolver.resolveDay`.** Use `Math.floorMod(ChronoUnit.DAYS.between(anchor, date), size)`. Non-working types (Off) produce no `ResolvedShift`.
- [ ] **Step 5: Run** `./gradlew :core:test`. Expected: PASS. Also run `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** "Scaffold project and rota resolution".

### Task 2: Next-alarm calculation

**Files:**
- Create: `core/src/main/kotlin/uk/wardy/shiftwake/core/alarm/NextAlarm.kt`
- Test: `core/src/test/kotlin/uk/wardy/shiftwake/core/alarm/NextAlarmTest.kt`

**Interfaces:**
- Consumes: `RotaResolver`, `ResolvedShift`.
- Produces:
  - `data class PlannedAlarm(val triggerAt: ZonedDateTime, val shift: ResolvedShift, val shiftStartsAt: ZonedDateTime)`
  - `fun nextAlarm(resolver: RotaResolver, now: ZonedDateTime, zone: ZoneId, horizonDays: Int = 60): PlannedAlarm?` returns the earliest alarm with `triggerAt` strictly after `now`. It scans from `now.toLocalDate().minusDays(1)` (a shift with a large offset can trigger the day before) to the horizon. Skipped days are excluded.
  - `fun shiftEnd(shift: ResolvedShift, zone: ZoneId): ZonedDateTime` (end ≤ start means the next day).

- [ ] **Step 1: Write the failing tests:**
  - `simpleEarly`: E 05:00, offset 60. now 2026-12-18T20:00 → triggerAt 2026-12-19T04:00 Europe/London.
  - `passedAlarmIsNotRetroactive` (Review Focus 2): now 04:30 on an E day (alarm 04:00, start 05:00) → returns the next day's alarm, not today's.
  - `skipExcluded`: tomorrow skipped → returns the day after.
  - `nightAcrossClockChange` (Review Focus 1): Night 22:00–06:00 starting 2026-03-28, offset 120. triggerAt == 2026-03-28T20:00 GMT, and `shiftEnd` == 2026-03-29T06:00 in BST (offset +01:00).
  - `alarmFallsInSpringGap`: shift start 02:30 on 2026-03-29, offset 0. triggerAt resolves forward per `ZonedDateTime.of` (03:30 BST); no exception.
  - `overtimeSecondAlarm`: E and OT Late the same day → after E's alarm passes, the next one is Late's.
  - `noShiftsWithinHorizon` → null.
- [ ] **Step 2: Run** `./gradlew :core:test --tests '*NextAlarmTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** `nextAlarm` and `shiftEnd`, using `ZonedDateTime.of(date, start, zone).minusMinutes(offset)`.
- [ ] **Step 4: Run the tests.** Expected: PASS.
- [ ] **Step 5: Commit** "Next-alarm calculation".

### Task 3: Room storage and repository

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/data/` → `Entities.kt`, `Daos.kt`, `ShiftWakeDb.kt`, `Converters.kt`, `RotaRepository.kt`, `Seed.kt`
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/AppGraph.kt` (manual DI: a single `AppGraph` held by `ShiftWakeApp : Application`)
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/data/RotaRepositoryTest.kt` (Robolectric, in-memory Room)

**Interfaces:**
- Consumes: the core models.
- Produces: `class RotaRepository(db: ShiftWakeDb)` with:
  - `fun observeResolver(): Flow<RotaResolver>`
  - `suspend fun currentResolver(): RotaResolver`
  - `suspend fun upsertShiftType(t: ShiftType): Long`, `suspend fun deleteShiftType(id: Long)`
  - `suspend fun setCycle(c: Cycle)`
  - `suspend fun setOverride(o: DayOverride)` (one non-OVERTIME override per date replaces the previous one; OVERTIME rows are kept alongside it), `suspend fun clearOverrides(date: LocalDate)`
  - `suspend fun setSkip(date: LocalDate, skipped: Boolean)`
  - `suspend fun overridesIn(range: ClosedRange<LocalDate>): List<DayOverride>`
  - `suspend fun saveImport(items: List<DayOverride>)` (writes in one transaction)
  - `val changes: Flow<Unit>` (emits after any write; the scheduler listens to it)
- Seeds the six built-in types on first create. Placeholder times: Early 05:00–13:00, Late 13:00–21:00, Night 21:00–05:00, offset 60 min.

- [ ] **Step 1: Write the failing tests:** `seedsSixTypes`, `swapReplacesPreviousSwap`, `overtimeCoexistsWithSwap`, `clearOverridesRemovesAll`, `saveImportIsAtomic` (an invalid item rolls back the whole batch), `resolverReflectsWrites`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*RotaRepositoryTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the entities, DAOs, converters (LocalDate as epochDay, LocalTime as secondOfDay), the repository and the seed callback.
- [ ] **Step 4: Run the tests.** Expected: PASS.
- [ ] **Step 5: Commit** "Room storage and repository".

### Task 4: Alarm scheduler, receivers and reboot survival

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/alarm/` → `AlarmScheduler.kt`, `AlarmReceiver.kt`, `SystemEventsReceiver.kt`, `SnoozeStore.kt`, `NextAlarmNotifier.kt`
- Modify: `AndroidManifest.xml`: `SCHEDULE_EXACT_ALARM`, `USE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`, `POST_NOTIFICATIONS`, and receivers for `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED` (directBootAware), `TIME_SET`, `TIMEZONE_CHANGED`, `MY_PACKAGE_REPLACED`.
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/alarm/AlarmSchedulerTest.kt` (Robolectric `ShadowAlarmManager`)

**Interfaces:**
- Consumes: `RotaRepository.currentResolver()`, `nextAlarm()`, `PlannedAlarm`.
- Produces:
  - `class AlarmScheduler(context: Context, repo: RotaRepository, snoozes: SnoozeStore, clock: Clock, zone: ZoneId) { suspend fun reschedule(): PlannedAlarm? ; fun canScheduleExact(): Boolean }`. It schedules the earlier of the pending snooze and `nextAlarm`. It uses a single request code, so every reschedule replaces the last one.
  - `class SnoozeStore(context: Context)` (device-protected SharedPreferences): `fun set(at: Instant, shiftDate: LocalDate, snoozeCount: Int)`, `fun get(): Snooze?`, `fun clear()`
  - Intent action `uk.wardy.shiftwake.ALARM_FIRE` with extras `shiftDate` (epochDay) and `snoozeCount`.
  - `AppGraph` collects `repo.changes` and calls `reschedule()`.
  - `NextAlarmNotifier.show(PlannedAlarm?)`: a low-priority ongoing notification with the text `Next: <ShiftName> <EEE> <HH:mm>`, or it's removed if null.

- [ ] **Step 1: Write the failing tests:** `schedulesNextAlarmClock` (the shadow shows one alarm-clock alarm at the expected millis), `rescheduleReplacesPrevious`, `bootReceiverReschedules`, `snoozeSurvivesReboot` (Review Focus 5: set a snooze, simulate `BOOT_COMPLETED`, the scheduled time == the snooze time), `snoozeEarlierThanNextWins`, `nothingToScheduleCancels`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*AlarmSchedulerTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the scheduler, `setAlarmClock(AlarmClockInfo(triggerMillis, showIntent), firePendingIntent)`, the receivers (use `goAsync()` and call `reschedule()`) and the notifier.
- [ ] **Step 4: Run the tests.** Expected: PASS.
- [ ] **Step 5: Commit** "Alarm scheduling with reboot survival".

### Task 5: Ringing service and full-screen alarm screen

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ring/` → `RingService.kt` (foreground service, type `mediaPlayback`, with permission `FOREGROUND_SERVICE_MEDIA_PLAYBACK`), `RingActivity.kt`, `RingScreen.kt`
- Modify: the manifest (`USE_FULL_SCREEN_INTENT`, `FOREGROUND_SERVICE`, `WAKE_LOCK`, `RingActivity` with `showWhenLocked` and `turnScreenOn`)
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/ring/RingControllerTest.kt`

**Interfaces:**
- Consumes: `SnoozeStore`, `AlarmScheduler.reschedule()`, `ShiftType.snoozeMinutes`, `maxSnoozes`, `ringtoneUri`, `vibrate`.
- Produces: `class RingController(snoozes: SnoozeStore, scheduler: AlarmScheduler, clock: Clock) { suspend fun dismiss(); suspend fun snooze(type: ShiftType, currentCount: Int): Boolean }`. It returns false, and doesn't snooze, when `currentCount >= maxSnoozes`.
- `AlarmReceiver` starts `RingService`. The service plays the ringtone (falling back to the default alarm sound) with the volume ramping from 20% to 100% over 30 s, vibrates if enabled, and posts a full-screen-intent notification that opens `RingActivity`. It auto-stops after 10 minutes and counts that as a snooze.
- `RingScreen`: on black, the shift name, start time in large numerals, a large **Dismiss** and a **Snooze N min** button (hidden when the snooze limit is reached).

- [ ] **Step 1: Write the failing tests:** `dismissClearsSnoozeAndReschedules`, `snoozeSetsStoreAtNowPlusMinutes`, `snoozeRefusedAtMax`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** `RingController`, the service, the activity and the screen.
- [ ] **Step 4: Run the tests.** Expected: PASS. Run `./gradlew :app:assembleDebug`. Expected: SUCCESS.
- [ ] **Step 5: Commit** "Ringing service and alarm screen".

### Task 6: Permissions check screen

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ui/permissions/PermissionsScreen.kt`, `PermissionStatus.kt`
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/ui/permissions/PermissionStatusTest.kt`

**Interfaces:**
- Produces: `enum class Perm { EXACT_ALARM, FULL_SCREEN, NOTIFICATIONS, BATTERY }`, `fun permissionStatus(context: Context): Map<Perm, Boolean>`, `fun settingsIntent(context: Context, p: Perm): Intent`. Permissions that don't apply on the device's API level count as granted.
- Screen: one row per permission with a status dot, a one-line plain-English reason and a "Fix" button. It re-checks on resume. The main screen shows a red banner when any permission is false.

- [ ] **Step 1: Write the failing tests:** `exactAlarmNotNeededBelowS` (sdk 26 → true), `fullScreenNotNeededBelowU`, `notificationsNeededOnT`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Permissions check screen".

### Task 7: Onboarding: shift types and cycle builder

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ui/onboarding/` → `OnboardingFlow.kt`, `ShiftTypesScreen.kt`, `ShiftTypeEditor.kt`, `CycleBuilderScreen.kt`, `OnboardingViewModel.kt`
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ui/Nav.kt` (routes: onboarding, calendar, permissions, import, settings)
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/ui/onboarding/OnboardingViewModelTest.kt`

**Interfaces:**
- Consumes: `RotaRepository`, `PermissionsScreen`.
- Produces: `OnboardingViewModel.anchorFor(today: LocalDate, dayOfCycle: Int): LocalDate` (dayOfCycle is 1-based, so it returns `today.minusDays(dayOfCycle-1)`), `fun finish()` (saves the cycle and sets the `onboarded` pref).
- Flow: shift types (edit times, offset, colour, ringtone, snooze) → cycle builder (tap type chips to append, long-press to remove, a preview of the next 14 days) → "Today is day __ of my cycle" picker → permissions → done screen showing the next alarm. Shift types and the cycle can be edited again later from Settings, using the same screens.

- [ ] **Step 1: Write the failing tests:** `anchorFromDayOfCycle` (today 2026-12-18, day 3 → 2026-12-16), `finishPersistsCycle`, `emptyPatternRejected`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Onboarding and cycle builder".

### Task 8: Calendar screen and day sheet

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ui/calendar/` → `CalendarScreen.kt`, `MonthGrid.kt`, `DaySheet.kt`, `CalendarViewModel.kt`
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/ui/calendar/CalendarViewModelTest.kt`

**Interfaces:**
- Consumes: `RotaRepository.observeResolver()`, `AlarmScheduler` (via repo changes), `PlannedAlarm`.
- Produces: `CalendarViewModel` with `val month: StateFlow<MonthUi>`, `val header: StateFlow<String>` (e.g. `Next: Early · Sat 19 Dec · alarm 04:00`), and `fun swap(date, typeId)`, `addOvertime(date, typeId)`, `markLeave(date)`, `markSick(date)`, `toggleSkip(date)`, `resetToCycle(date)`, `prevMonth()`, `nextMonth()`.
- `MonthUi(days: List<DayCell>)`, `DayCell(date, codes: List<String>, colors: List<Int>, isToday, hasOverride, skipped, inMonth)`. The weeks start on Monday.

- [ ] **Step 1: Write the failing tests:** `monthStartsMonday` (Dec 2026 grid starts on Mon 30 Nov), `overrideDotShown`, `resetToCycleClearsOverrides`, `headerShowsNextAlarm`, `skipToggles`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** the view model, grid (chips with short codes, today outlined, override dot, struck-through bell) and day sheet actions.
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Calendar and day editing".

### Task 9: Roster text parser (core)

**Files:**
- Create: `core/src/main/kotlin/uk/wardy/shiftwake/core/import/` → `RosterParser.kt`, `Candidates.kt`
- Test: `core/src/test/kotlin/uk/wardy/shiftwake/core/import/RosterParserTest.kt`, fixtures in `core/src/test/resources/rosters/`

**Interfaces:**
- Produces:
  - `data class TextLine(val text: String, val top: Float = 0f)` (OCR and PDF sources feed lines in reading order)
  - `data class Candidate(val date: LocalDate, val kind: OverrideKind, val shiftTypeId: Long?, val start: LocalTime?, val end: LocalTime?, val confidence: Confidence, val raw: String)`; `enum class Confidence { HIGH, LOW }`
  - `class RosterParser(types: List<ShiftType>, today: LocalDate) { fun parseLines(lines: List<TextLine>): List<Candidate>; fun parseRows(rows: List<List<String>>, map: ColumnMap): List<Candidate> }`
  - `data class ColumnMap(val date: Int, val start: Int?, val end: Int?, val label: Int?)`
- Rules: dates are UK day-first (`18/12`, `18/12/2026`, `18/12/26`, `Fri 18 Dec`, `18-Dec`, `18 December`). Times are `04:00`, `0400`, `4:00`, and ranges `04:00-12:30` / `0400–1230`. Labels match a ShiftType name or shortCode case-insensitively, and `Off`, `RD` (rest day), `AL`/`Leave`, `Sick` map to OFF/LEAVE/SICK. A time range matches the type whose start is within ±30 min → SWAP with that type, HIGH. Otherwise it's a custom start/end SWAP, LOW. A missing year means the nearest date to `today`, which handles Dec→Jan rollover.

- [ ] **Step 1: Write the failing tests:**
  - `dayFirstDates` (Review Focus 4): `01/02` with today 2026-12-18 → 2027-02-01.
  - `yearRolloverWithoutYear` (Review Focus 4): today 2026-12-18, lines "Wed 30 Dec 0500-1300" and "Sat 2 Jan 1300-2100" → 2026-12-30 and 2027-01-02.
  - `matchesTypeByStartTime`: "19/12 05:10-13:00" → Early, HIGH.
  - `unmatchedRangeIsCustomLow`: "20/12 09:00-17:00" → custom, LOW.
  - `labelsMapToKinds`: "21/12 OFF", "22/12 AL", "23/12 Sick", "24/12 E" → OFF, LEAVE, SICK, SWAP Early.
  - `nightRangeAcrossMidnight`: "25/12 2100-0500" → Night.
  - `csvRowsWithColumnMap`.
  - `garbageLinesIgnored`: headers, names, totals → no candidates.
  - `fixtureGeneric`: `rosters/generic_week.txt` → 7 candidates.
- [ ] **Step 2: Run** `./gradlew :core:test --tests '*RosterParserTest'`. Expected: FAIL.
- [ ] **Step 3: Implement** the regex tokenisers and line grouping (a date opens a day, and the times/labels after it on the same line or following lines up to the next date belong to it).
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Roster text parser".

### Task 10: Import sources and review screen

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/importer/` → `ImportSource.kt`, `CsvXlsxSource.kt`, `PdfSource.kt`, `ImageOcrSource.kt`
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/ui/importer/` → `ImportScreen.kt`, `ColumnMapScreen.kt`, `ReviewScreen.kt`, `ImportViewModel.kt`
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/ui/importer/ImportViewModelTest.kt`, `app/src/test/kotlin/uk/wardy/shiftwake/importer/CsvXlsxSourceTest.kt`

**Interfaces:**
- Consumes: `RosterParser`, `RotaRepository.overridesIn`, `RotaRepository.saveImport`.
- Produces:
  - `sealed interface Extracted { data class Lines(val lines: List<TextLine>) : Extracted; data class Rows(val rows: List<List<String>>) : Extracted }`
  - `interface ImportSource { suspend fun extract(uri: Uri): Extracted }`, picked by MIME type: `text/csv` and xlsx → CsvXlsxSource, `application/pdf` → PdfSource (if the text is blank, render the page at 300 dpi and pass it to ImageOcrSource), `image/*` → ImageOcrSource (ML Kit bundled Latin model, lines sorted by bounding box top).
  - `data class ReviewRow(val candidate: Candidate, val include: Boolean, val conflict: Boolean)`
  - `ImportViewModel`: `fun load(uri)`, `val rows: StateFlow<List<ReviewRow>>`, `fun edit(index, Candidate)`, `fun toggle(index)`, `suspend fun save(): Int` (count saved). Rows that conflict with a MANUAL override start with `include = false`. Saved items have `source = IMPORT`.
  - The column mapping is remembered in DataStore, keyed by the header row text.
- Entry: an "Import roster" button on the calendar screen, which opens the system file picker (`OpenDocument`, MIME types csv/xlsx/pdf/image).

- [ ] **Step 1: Write the failing tests:** `csvParsesRows`, `xlsxParsesRows` (a small fixture xlsx in test resources), `manualConflictExcludedByDefault`, `nothingSavedUntilSave`, `saveWritesOnlyIncludedAsImport`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** the sources, view model and screens (review list: date, proposed shift chip, LOW marked with an amber "check" tag, conflict tag, include toggle, tap to edit with the day-sheet picker).
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Roster import with review".

### Task 11: Home Screen widget

**Files:**
- Create: `app/src/main/kotlin/uk/wardy/shiftwake/widget/` → `ShiftWidget.kt` (GlanceAppWidget), `ShiftWidgetReceiver.kt`, `WidgetState.kt`
- Create: `app/src/main/res/xml/shift_widget_info.xml` (4×2 default, resizable)
- Modify: `AlarmScheduler.reschedule()` calls `ShiftWidget.updateAll(context)`. Add a midnight update through the existing reschedule path (also schedule an inexact alarm at 00:01).
- Test: `app/src/test/kotlin/uk/wardy/shiftwake/widget/WidgetStateTest.kt`

**Interfaces:**
- Consumes: `RotaResolver`, `nextAlarm`.
- Produces: `fun widgetState(resolver: RotaResolver, now: ZonedDateTime, zone: ZoneId): WidgetState`, with `WidgetState(nextShiftLine: String, alarmTime: String?, startTime: String?, tomorrowLine: String)`. Example: `("Early · Sat 19 Dec", "04:00", "05:00", "Tomorrow: Late")`. With no shifts: `("No shifts set", null, null, "")`.
- Layout: black, large alarm time, small next-shift and tomorrow lines. Tapping it opens `MainActivity`.

- [ ] **Step 1: Write the failing tests:** `stateForNextShift`, `tomorrowOff` ("Tomorrow: Off"), `emptyRota`.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** "Home Screen widget".

### Task 12: CI build and release APK

**Files:**
- Create: `.github/workflows/build.yml` (on push/PR: `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug`; on a `v*` tag: build the release APK and attach it to the GitHub Release)
- Modify: `app/build.gradle.kts` (release signing from the env vars `SIGNING_KEYSTORE_B64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`, falling back to the debug signing when they're absent), `versionName "0.1.0"`, `versionCode 1`
- Modify: `README.md` (what it is, install from Releases, the permissions it asks for and why, and a manual test checklist: set an alarm 2 min out, lock the phone, check it rings; reboot, check the status-bar alarm icon is still there)

- [ ] **Step 1: Add the workflow**, then push to a branch. Expected: the CI run goes green.
- [ ] **Step 2: Verify** that `aapt dump permissions` on the built APK shows no `android.permission.INTERNET`.
- [ ] **Step 3: Commit** "CI and release build".
