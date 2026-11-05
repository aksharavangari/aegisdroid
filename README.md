# AegisDroid

AegisDroid has two parts: a native Android HOME app for an on-device overview,
and a Python desktop toolkit for USB/ADB inventory, audits, reversible package
disabling and raw performance measurements. The Android APK does not perform
ADB, root, uninstall or disable operations.

## Python desktop toolkit

Requirements: Python 3.10+ and Android SDK Platform Tools (`adb`). From the
repository root, install the Python toolkit and connect one authorized Android
device with USB debugging enabled:

```sh
bash scripts/install.sh
source .venv/bin/activate
python -m aegisdroid.main check
python -m aegisdroid.main devices
python -m aegisdroid.main scan
python -m aegisdroid.main scan --device SERIAL --json scan.json
python -m aegisdroid.main scan --device SERIAL --json scan.json --analyze-sdk-signatures
python -m aegisdroid.main audit-permissions --device SERIAL
```

The scanner reports device identity and installed package information available
through ADB. It classifies system/user apps and applies manufacturer/model rules
for Samsung, Xiaomi, Redmi, POCO, OnePlus, Google/Pixel, Motorola, Vivo, iQOO,
OPPO and Realme. Unknown and uncertain packages are not eligible for disabling.
The default rule file contains no removal allowlist entries, so packages must be
reviewed and explicitly allowlisted before the disable command can proceed.

Scan JSON can include evidence-backed exact package identifier observations for
curated advertising, analytics and telemetry components. The opt-in
`--analyze-sdk-signatures` option pulls readable installed APK splits into a
temporary host directory and searches DEX strings for curated SDK package
signatures. APK read access varies; a DEX match is not proof that an SDK was
initialized or transmitted data, and no network/runtime behavior is inspected.
Each observation includes a source, confidence and explanation. The scanner
does not label unknown apps malicious. These observations never add packages to
the removal allowlist and do not trigger device changes.

The only package modification currently implemented is `pm disable-user` for
an allowlisted, non-system, non-protected package. It asks you to type the exact
`disable PACKAGE` phrase. The operation is per Android user and can be reversed
with `restore PACKAGE`, which asks for `enable PACKAGE`. ADB package-manager
metadata snapshots are written under `backups/metadata/`; they do not include
the APK or app data and cannot restore an uninstalled app. No operation runs
automatically.

`audit-permissions` reads Android's dangerous permission list and per-package
`dumpsys package` grant states for user 0. It reports granted, denied and
unknown states separately; missing dump entries are not treated as denied.
The command is read-only and does not inspect special app access or permission
history.

```sh
python -m aegisdroid.main disable PACKAGE --device SERIAL
python -m aegisdroid.main restore PACKAGE --device SERIAL
python -m aegisdroid.main export-history --output aegisdroid-history.json
```

The Android app can import this JSON through the system document picker to view
recorded actions; the import is read-only and does not let the APK run ADB.

### Performance snapshots

Snapshots record RAM from `/proc/meminfo`, `/data` capacity from `df`, device
identity, capture time and the operator-supplied test conditions. Optional app
launch timing uses Android `am start -W`; it launches the selected app and
reports Android's start timing, not rendered-frame latency. Capture before and
after under comparable conditions, then compare the raw values:

```sh
python -m aegisdroid.main measure --output before.json --conditions "rebooted; idle 5 min; screen 50%; Wi-Fi on" --launch-package com.example.app
# Perform the documented change manually, then repeat with the same conditions:
python -m aegisdroid.main measure --output after.json --conditions "rebooted; idle 5 min; screen 50%; Wi-Fi on" --launch-package com.example.app
python -m aegisdroid.main compare-measurements before.json after.json --output comparison.json
```

The comparison reports raw deltas only. It does not establish that a change
improved performance. It marks whether recorded conditions and available device
identity fields match; mismatches make the raw values less comparable. App launch
timing is a single `am start -W` result and may include warm-start effects. No
device measurement has been run as part of this code change.

## Android app

The native Kotlin app is in [`launcher/android`](launcher/android/README.md). It
offers a quick-launch Home, icon app drawer, searchable installed-app inventory,
device information, a PackageManager-based overview of declared dangerous
permissions with current granted/not-granted status per visible app,
read-only history and performance snapshot import, plus a live snapshot of
available device RAM and `/data` storage. Live values are current readings, not
measured savings. A language selector supports English, Telugu and Hindi. It
only reports system/user app flags; it does not identify ad/trackers from
package names. The manifest includes a launcher query
and requests broader package visibility for full inventory/permission review;
store distribution may require policy approval. Choose it in Android Settings
under **Default apps → Home app** (the exact menu labels vary by OEM).
The first HOME launch and default-launcher selection have not yet been tested on
a physical Android device.

After building, install the debug APK on a connected device with:

```sh
adb install -r launcher/android/app/build/outputs/apk/debug/app-debug.apk
```

Then select **AegisDroid** in the device's Home app chooser or in
**Settings → Apps → Default apps → Home app**. Menu names vary by Android/OEM.

Build with the existing wrapper, Java 21 and Android SDK Platform 35 / Build
Tools 35.0.0:

```sh
cd launcher/android
./gradlew assembleDebug
```

APK: `launcher/android/app/build/outputs/apk/debug/app-debug.apk`.
`QUERY_ALL_PACKAGES` is declared for inventory; app visibility and metadata vary
by Android release and distribution policy. Permission details should be
reviewed in Android Settings. The Privacy screen can import the desktop scan's
JSON report to show the package observations and their source metadata; it does
not scan APK contents itself.

## Tests and documentation

```sh
PYTHONPATH=. .venv/bin/python -m pytest -q
```

See [architecture](docs/architecture.md) and [safety policy](docs/safety.md).
The implemented scanner, evidence rules, optional static DEX signature scan,
safety gate, state records, performance parsers and Android compilation have
automated checks. Physical-device launcher behavior, device-specific APK read
access, real performance comparisons, OEM-specific rule coverage and permission
history coverage remain unverified or limited.
