<p align="center"><img src="docs/branding/shiftwake-logo-512.png" alt="ShiftWake Alarm logo: a sun rising over a runway" width="160"></p>

# ShiftWake Alarm

My Shift Planner with reliable alarms. ShiftWake Alarm is an Android app that knows your shift rota and sets the right alarm for each shift automatically. Fully offline: the app has no internet permission.

## Features

- **Shift types and cycle**: Early, Late, Night, Off, Leave and Sick are built in; add your own with colours, times, alarm lead time, snooze and a per-type sound (default alarm, a phone alarm sound, or your own music). Set a repeating cycle and the rota fills in from it.
- **Calendar**: month view with swaps, overtime, leave, sick and skip for any day, plus notes on days.
- **Roster import**: bring in a roster from CSV, XLSX, PDF or a screenshot (on-device text recognition). Grid rosters with everyone's names can be filtered to your own row. Nothing is saved until you tap Save, and manual changes win on conflicts.
- **Holidays**: mark holiday date ranges, with a setting to switch off alarms on holiday days.
- **Hours and pay**: hourly rate, unpaid break per shift, custom overtime rate, calendar-month totals.
- **Stats**: shifts, hours and leave at a glance.
- **Widget**: a Home Screen widget showing your next shift.
- **Clock-app backup alarm**: a backup alarm in the system Clock app, set 2 minutes after ShiftWake's own, as a safety net for a fully switched-off phone. It is cancelled automatically when ShiftWake rings.
- **Themes**: follow the phone, light, or dark. The alarm screen is always dark.
- **Phones to tablets**: layouts adapt from small phones up to large tablets, in portrait and landscape.
- **Backup and restore**: export everything to a file you choose, and restore it on this or another device.

Only the single next alarm is scheduled, using the system alarm clock API, and all scheduling uses the Europe/London time zone.

## Install

1. Open the [Releases](../../releases) page and download the latest `ShiftWake-Alarm-v*.apk` on your phone.
2. Open the file. Android will ask you to allow installs from this source (your browser or file manager); allow it for this install.
3. Tap Install, then open ShiftWake Alarm. The setup screen opens first.

Releases are signed with the ShiftWake release key, so each new release installs over the previous one and keeps your data.

## Permissions

| Permission | Why |
| --- | --- |
| Exact alarms (`SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`) | So the alarm fires at the exact minute. |
| Full-screen notification (`USE_FULL_SCREEN_INTENT`) | So the alarm screen appears over the lock screen. |
| Notifications (`POST_NOTIFICATIONS`) | The ringing notification with Snooze and Dismiss, and the next-alarm notice. |
| Battery optimisation exemption (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) | Stops the system delaying or killing the alarm. |
| Run at boot (`RECEIVE_BOOT_COMPLETED`) | Restores the next alarm (and any snooze) after a reboot, even before first unlock. |
| Foreground service, wake lock, vibrate | Play the alarm sound and vibration reliably. |
| Network state (`ACCESS_NETWORK_STATE`) | Added by a library. It only reads connection status and gives no internet access. |
| Set alarm in Clock (`com.android.alarm.permission.SET_ALARM`) | Creates and cancels the Clock-app backup alarm. |

There is no internet permission. ShiftWake never uses the network.

## Privacy

Your rota, notes, pay settings and imports stay on your phone. Nothing is uploaded anywhere. Backups are written only to the location you pick in the file chooser. Roster screenshots are read on the device.

## Manual device test checklist

Unit tests cannot cover these. Run them on a real phone before relying on the app.

- [ ] Set an alarm 2 minutes out, lock the phone, and check it rings.
- [ ] The full-screen alarm appears over the lock screen.
- [ ] The volume ramps up gently and vibration starts from the first second.
- [ ] Snooze and Dismiss both work from the notification.
- [ ] Reboot with no unlock: the alarm still rings.
- [ ] Your own music chosen as the sound plays before the phone is first unlocked.
- [ ] The Clock-app backup is set (for an alarm at 04:30 it is 04:32) and is cancelled when ShiftWake rings.
- [ ] After a reboot, the status-bar alarm icon is still there.
- [ ] While using the phone, the alarm shows as a heads-up notification and still rings.
- [ ] Importing a roster screenshot picks out your row.
- [ ] The widget works at each of its sizes.
- [ ] Light, dark and follow-phone themes all look right.
- [ ] The tablet layout works in portrait and landscape.
- [ ] Back up to a file, then restore it on a second device.

## Build

Requires JDK 17 or newer (CI uses Temurin 21) and the Android SDK (platform 35).

```
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:lintDebug :app:assembleDebug
```

CI (`.github/workflows/build.yml`) runs the same on every push and pull request and uploads the debug APK. Pushing a `v*` tag builds the release APK and attaches it to a GitHub Release. The release job needs the repository secrets `SIGNING_KEYSTORE_B64` (base64 of the keystore), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`; a tag build fails if any is missing, and also if the tag does not match `versionName`. CI checks that no APK declares the INTERNET permission. Local builds without the secrets are debug-signed, with a Gradle warning.
