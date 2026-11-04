# AegisDroid architecture

AegisDroid is a Kotlin Android app plus a Python desktop toolkit. The Android
app uses PackageManager and standard platform APIs for a local launcher and
privacy overview. The Python app uses ADB over USB for detailed package scans,
device metadata, allowlist-based reversible disabling, restore records and
performance snapshots. The APK has no privileged connection to the desktop
toolkit.

## Python flow

1. `AdbManager` discovers authorized devices and reads manufacturer, model,
   Android release and SDK properties.
2. `PackageScanner` lists installed packages, retrieves available metadata and
   classifies system/user, OEM-known, potentially unnecessary and unknown apps.
   Unknown packages remain unsafe to disable.
3. `PackageRemover` checks protected packages, system status (on the selected
   device serial) and normalized
   OEM/generic rule buckets. Only explicit `remove` entries can proceed, after
   the user types a confirmation phrase. The mutation uses `pm disable-user`.
4. `StateManager` records disable and re-enable events. A metadata snapshot is
   stored separately and explicitly marked non-restorable.
5. `PerformanceMonitor` captures RAM, `/data` capacity and optional Android
   `am start -W` timings. It compares numeric values without inferring an
   improvement.

Configuration is under `config/`: `package_rules.json` contains OEM/model and
generic categories; `protected_packages.json` blocks essential packages;
`state.json` contains action history. Metadata snapshots are stored in
`backups/metadata/`.

## Android flow

`MainActivity` has separate HOME and launcher intent filters and single-task
behavior. Home provides quick-launch icons; App drawer shows launchable packages;
Installed apps lists visible packages with search and system/user filters.
Privacy reads PackageManager's current dangerous runtime permission grants and
links to Android app settings; it does not enumerate special access or history.
History imports the Python state JSON, and Performance imports Python before/after
measurement JSON. These are explicit read-only file handoffs. Strings and plural
forms are in English, Telugu and Hindi resources with an in-app language selector.
The manifest includes a launcher intent query and requests `QUERY_ALL_PACKAGES`
for full inventory/permission review; store policy approval may be needed. The
APK does not connect to ADB or modify other packages.

## Verification status

Automated Python tests cover scanning/classification, malformed rules, protected
and unknown package denial, confirmation rejection, state recording, export and
measurement parsing. `assembleDebug` and `lintDebug` compile and inspect the
Android project. A successful build does not verify Home selection, PackageManager
results, permissions or UI navigation on a physical device; those tests remain
outstanding. No real-device performance comparison has been performed.
