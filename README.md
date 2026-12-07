# الورديات بلس – Android WebView wrapper

This project keeps the original `24_24_24.html` page unchanged inside Android WebView and connects its existing `WardiyatiNative` JavaScript bridge to Android alarm/notification APIs.

## Project layout

- `app/src/main/assets/index.html` – original HTML page; do not edit it.
- `app/src/main/res/raw/adhan.mp3` – original adhan audio.
- `app/src/main/res/raw/salawat.mp3` – original salawat audio.
- `app/src/main/res/mipmap-*` – launcher icon generated from the supplied icon.
- `app/src/main/java/com/wardiyati/plus/` – Android WebView bridge, alarm scheduling, receiver and audio service.
- `.github/workflows/main.yml` – GitHub Actions APK build.

## GitHub Actions

The workflow uses the Android SDK already installed on GitHub's Ubuntu runner. It deliberately does not call `android-actions/setup-android` or `sdkmanager`, because that SDK setup step was the failure in the earlier runs.

To install this project in the repository, upload the **contents** of this folder to the repository root. Replace the existing `.github/workflows/main.yml` and the existing Android project files. Keep the `app/`, `build.gradle`, and `settings.gradle` paths at repository root.

Then open **Actions → Build Wardiyati Plus APK**. The APK is published as an artifact named `WardiyatiPlus-debug-APK`.

## Important Android behavior

- Android 13+ requires notification permission.
- Android 12+ may require the user to enable Alarms & reminders / exact alarms.
- Battery-optimization exemption is optional and depends on device policy/manufacturer.
- Android and device power-management policies can still delay background delivery on some devices.

The generated workflow builds a debug APK for testing. A release APK needs a signing key and a separate release configuration.

## Validation performed for this rebuild

- AndroidManifest.xml parses as valid XML.
- The embedded HTML is byte-for-byte identical to the supplied original HTML.
- Both audio files are byte-for-byte identical to the supplied originals.
- The original inline JavaScript passes `node --check`.
- The workflow YAML parses successfully.

A full Android Gradle build still needs to run on GitHub Actions, because this workspace does not contain an Android SDK. Do not treat source-level checks as a successful APK build.


## Native alarm engine (v1.0.2)

- Uses `AlarmManager.setAlarmClock()` when exact-alarm access is granted, matching the reference APK's exact-alarm approach and avoiding the Doze throttling that can affect a large batch of `setExactAndAllowWhileIdle()` reminders.
- Falls back to an inexact allow-while-idle alarm if Android has not granted exact-alarm access; the app exposes the system Alarms & reminders settings through its existing HTML bridge.
- Keeps the next recurring salawat alarm at its booked timestamp while the HTML refreshes its schedule every minute.
- Calculates the next recurring salawat from the previous occurrence, preserving the hourly interval instead of drifting from receiver-delivery time; Dhuhr-to-Isha windows are respected.
- Restores future alarms after device reboot and app replacement. On device clock/time-zone changes, wall-clock event times are recalculated from the metadata already supplied by the unchanged HTML.
- Removes alarms that disappear from the HTML schedule and avoids replacing unchanged alarms.
- Deduplicates a delivered event by its stable ID and timestamp.
- Uses one notification per alert category, with a stop action that stops the audio service and dismisses only the notification that was tapped (not every app notification).
- Registers the stop receiver explicitly in the manifest; keeps audio playback alive with a partial wake lock and stops it safely when requested or after the safety timeout.
- Keeps notification audio silent at the channel level because the foreground audio service plays the selected alarm sound, avoiding doubled sound.

## Validation status

- The original HTML file remains byte-for-byte identical to the supplied `24_24_24.html` (SHA-256: `bead3585a06376681638f51c0de9312e1f9479c8459b2d75753a4d4b54c800d6`).
- Manifest XML parses successfully; the alarm, stop, and boot/time-change receivers are registered.
- Both bundled audio resources are present.
- Source and workflow checks are included in GitHub Actions. This workspace does not contain an Android SDK, so the actual APK compilation must be confirmed by the GitHub Actions run; a source ZIP is not an APK build result.
