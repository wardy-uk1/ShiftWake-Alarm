# ShiftWake Alarm — Design

Date: 2026-12-18
Owner: wardy-uk1
Repo: wardy-uk1/ShiftWake-Alarm

## Intent and why

The owner works shifts in airport ground handling: earlies, lates and nights.
His rota is a repeating base cycle with swaps and overtime laid on top.
Stock alarm apps make him re-set alarms by hand whenever the pattern
moves. ShiftWake Alarm should know his rota and wake him at the right
time for each shift, with nothing to remember. It has to be easy to read
at 3am.

Success: he enters his cycle once, adds changes in a couple of taps or by
importing a roster, and never misses or mis-sets an alarm.

## Goals

- Shift types (Early, Late, Night, plus user-defined), each with start
  time, end time, alarm offset, ringtone, vibration and snooze rules.
- A repeating base cycle (e.g. `E E L L N N O O`) anchored to a start date.
- A colour-coded month calendar. Tapping a day lets you change the shift,
  add overtime, or mark Leave or Sick. Overrides sit on top of the cycle,
  so the base pattern never changes.
- Roster import from PDF, screenshot (image) and CSV/spreadsheet, always
  through a review screen before anything is saved.
- Alarms that fire reliably through reboots, Doze and battery saver.
- A Home Screen widget showing the next shift, the alarm time and tomorrow.
- A dark, minimal, high-contrast look.

## Non-goals (v1)

- Google Calendar sync or import.
- Cloud accounts, backup or multi-device sync.
- Sharing rotas with colleagues.
- Pay or hours calculation.
- Play Store publishing (side-loaded APK from GitHub Releases first).

## Anti-goals

- An alarm that silently fails to ring. Reliability comes before every
  other feature.
- An import that saves shifts the user hasn't seen and confirmed.
- Roster data leaving the phone. Parsing happens on-device and there's no
  network permission.
- Bright or cluttered screens at night.

## Constraints

- Android 8.0+ (minSdk 26), targetSdk 35.
- Must handle Android 12+ exact-alarm permission and Android 14+
  full-screen-intent permission, guiding the user through settings if
  needed.
- UK time zone. Alarms must be correct across BST/GMT changes, including
  night shifts that span the change.
- Night shifts cross midnight. A shift belongs to the date it **starts**.

## Approaches considered

1. **Native Kotlin + Jetpack Compose, on-device parsing (chosen).** Full
   control over AlarmManager, boot receivers and widgets, which is where
   reliability lives. ML Kit text recognition runs offline for
   screenshots, and PdfBox-Android extracts PDF text. Fits the user's other
   Android projects.
2. **Flutter/cross-platform.** One codebase, but alarms, full-screen
   intents and widgets all need native plugins anyway. More moving parts
   for an Android-only app.
3. **AI-based roster parsing (send the image or PDF to an LLM).** Copes
   best with odd layouts, but needs internet, an API key and sends rota
   data off the phone. Rejected for v1 under the privacy anti-goal. It
   could come back as an optional fallback later.

## Design

### Data model (Room)

- `ShiftType`: id, name, shortCode (1–2 chars), colour, startTime, endTime
  (may be next day), alarmOffsetMinutes, ringtoneUri, vibrate,
  snoozeMinutes, maxSnoozes, isWorking (false for Off/Leave/Sick).
- `Cycle`: id, anchorDate, pattern (ordered list of ShiftType ids or
  Off). There's one active cycle in v1.
- `DayOverride`: date (unique), kind (SWAP | OVERTIME | LEAVE | SICK |
  OFF), shiftTypeId (nullable), customStart/customEnd (nullable, for
  one-off times), note, source (MANUAL | IMPORT).
- `AlarmSkip`: date — skip the alarm without changing the shift.
- Built-in types seeded on first run: Early, Late, Night, Off, Leave,
  Sick. Times are editable; defaults are placeholders the user sets in
  onboarding.

### Rota resolution

A pure function `resolveDay(date) → ResolvedDay` returns the override if
one exists, otherwise the cycle slot `(date − anchorDate) mod length`
(this also handles dates before the anchor). Overtime adds a second shift
for that day instead of replacing it. Everything else (calendar, alarms,
widget) reads from this. It's unit-tested heavily, including BST changes
and midnight-crossing nights.

### Alarms

- `AlarmScheduler` keeps a rolling window: it schedules only the **next**
  alarm with `AlarmManager.setAlarmClock()`. That shows the alarm icon in
  the status bar and is exempt from Doze. After the alarm fires, is
  dismissed, or any rota or setting changes, it recomputes the next one.
- Reschedules on `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`,
  `TIME_SET`, `TIMEZONE_CHANGED`, `MY_PACKAGE_REPLACED`.
- A firing alarm starts a foreground service that plays the ringtone at
  increasing volume and vibrates, with a full-screen-intent activity
  (large Dismiss/Snooze, shift name and start time) that shows over the
  lock screen.
- A permissions check screen covers exact alarms, full-screen intents,
  notifications and battery-optimisation exemption. Each row shows status
  and a button to the right system screen.
- An ongoing low-priority notification shows the next alarm, e.g. "Next:
  Early Sat 04:15".

### Calendar screen

- Month grid on black (#000) with muted colour chips per shift type
  (short code on each day). Today is outlined. Days with overrides get a
  small dot. Skipped alarms show a struck-through bell.
- Tapping a day opens a bottom sheet: the shift for that day (from the
  cycle or override), and change shift / add overtime / mark Leave / mark
  Sick / skip alarm / reset to cycle.
- Header: next shift and alarm.

### Roster import

Pipeline: **source → text/rows → candidate shifts → review → save as
overrides (source = IMPORT)**.

- **CSV/XLSX:** read rows and let the user map columns (date, start, end,
  or shift label) once. Remember the mapping.
- **PDF:** extract text with PdfBox-Android. If a page has no text (it's a
  scan), render it to an image and OCR it.
- **Screenshot/image:** ML Kit Text Recognition (on-device, bundled
  model).
- **Parser:** finds dates (UK formats: `18/12`, `18/12/2026`, `Fri 18
  Dec`, `18-Dec`) and times (`04:00`, `0400`, `04:00-12:30`), groups them
  by line and position, and matches each time range to the closest
  ShiftType by start time (or a label such as "E", "Early", "Off"). Any
  unmatched range becomes a one-off custom-time shift.
- **Review screen:** a list of found days with the proposed shift, a
  confidence marker on uncertain rows, and edit / remove per row. Days
  that already have manual overrides are flagged as conflicts and default
  to keeping the manual one. Nothing is saved until the user taps Save.
- The parser is a pure Kotlin module tested against sample text. Real
  roster samples (with personal details blacked out) will be added as
  test fixtures when Jamie provides them. Until then, generic fixtures.

### Widget (Jetpack Glance)

- 4×2 default: next shift name + date, alarm time, start time, and
  tomorrow's shift. It updates whenever the scheduler recomputes and at
  midnight. Tapping opens the calendar.

### Onboarding

1. Set up shift types (times and alarm offset).
2. Enter the cycle with a tap-to-build pattern, plus the anchor date ("today is
   day N of my cycle").
3. Permissions check.
4. Done, showing the next alarm.

### Look

Dark minimal: pure black background, off-white text, one accent colour,
large numerals for times, and no animation beyond the essentials. Uses
Material 3 components restyled. There's no light theme in v1.

## Decided by Jamie

- Build his own Android app.
- Rota = base repeating cycle + swaps/overtime.
- Features: auto alarms per shift type, rota calendar, holidays/skip
  days, Home Screen widget.
- Rota input: manual entry and roster-file import (PDF, screenshot,
  CSV/spreadsheet).
- Style: dark minimal.
- Name: ShiftWake Alarm.

## Claude's calls (Jamie to check)

- Kotlin + Jetpack Compose + Room + Glance; minSdk 26.
- On-device parsing only (ML Kit, PdfBox-Android); no internet
  permission.
- A shift belongs to the date it starts.
- Overtime is an extra shift on the day; Leave/Sick/Off replace it.
- On import conflicts, manual entries win by default.
- Only the next alarm is scheduled at a time.
- Release as a side-loaded APK via GitHub Releases.

## Left to the builder

Package structure, DI choice (manual or Hilt), exact colour values,
default ringtone, and the column-mapping UI details.
