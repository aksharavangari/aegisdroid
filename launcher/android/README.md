# AegisDroid Android app

This is a native Kotlin Android app using platform Views and PackageManager. It
registers as both a launcher app and a `MAIN`/`HOME`/`DEFAULT` candidate. The
Home screen shows launchable installed apps and opens them on tap. Dashboard,
device information, an icon app drawer, searchable installed-app inventory,
privacy grants, history import and performance snapshot screens are available.
English, Telugu and Hindi translations and a saved language selector are
included. The v1.2.0 debug APK has been installed and launched on a physical
Android device (recorded in the root `README.md` and `RELEASE_NOTES.md`).
HOME runtime and default selection on a physical device have not been
verified.

The app does not use ADB, root, uninstall, or disable APIs. Android package
visibility and manufacturer API differences limit what it can report.
The manifest includes a launcher intent query and declares `QUERY_ALL_PACKAGES`
for the full inventory and permission review; Google Play distribution may
require policy approval for this broad visibility.

The Android app is the on-device launcher and dashboard. Use the Python desktop
toolkit over USB with debugging enabled for detailed ADB package scans, audits,
metadata snapshots and explicitly confirmed reversible disabling. Metadata
snapshots do not include APKs or app data.

To view desktop package action history on the phone, export it on the computer
with `python -m aegisdroid.main export-history --output
aegisdroid-history.json`, transfer the JSON file, and import it from the app's
History screen. This read-only file handoff does not give the APK ADB access or
package modification ability.

The Privacy dashboard summarizes PackageManager-visible dangerous permission
requests and shows each app's current granted/not-granted status. “Not granted”
does not identify why permission is absent. Sensitive categories are localized;
the Android permission identifier is shown for precision. Per-app links open
Android app details; separate links open accessibility, notification access
and usage access settings. The view does not enumerate special access or
permission history. Results are limited by Android version, manufacturer
behavior and package visibility; this is not a tracker scan. The Performance screen shows current
system-reported available RAM and `/data` storage and can import the Python
toolkit's before/after JSON snapshots. Live figures are not savings or evidence
of improvement; ADB-based app start timing remains a desktop-toolkit function.

## Build

Use Java 21 and install Android SDK Platform 35 with Android SDK Build Tools
35.0.0.
From `launcher/android/`, run `./gradlew assembleDebug`. The wrapper downloads
Gradle 8.9 on first use. The APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.

Install from the repository root with `adb install -r
launcher/android/app/build/outputs/apk/debug/app-debug.apk`, then select
AegisDroid in the Android Home app chooser or in Settings → Apps → Default apps
→ Home app. The exact settings path can vary by OEM. HOME runtime and default
Home selection on a physical device have not been verified.
