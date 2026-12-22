# AegisDroid

AegisDroid is a device-management and privacy toolkit with two components:

1. **Native Android HOME app** – provides an on-device launcher, installed-app overview, privacy information and DNS-based protection.
2. **Python desktop toolkit** – provides USB/ADB inventory, permission audits, evidence-based package analysis, reversible package disabling and performance snapshots.

The Android APK does not perform ADB, root, uninstall or package-disable operations.

## Project Setup

The repository contains two components:

- The Python desktop toolkit: source under `src/aegisdroid/`, shared configuration under `config/`, tests under `tests/`, and setup/install helper under `scripts/`.
- The native Android app: sources under `launcher/android/`.

Setup and running instructions are provided per component below.

## Latest Release

**AegisDroid v1.2.0**

- Version: 1.2
- Version Code: 3
- Package Name: `org.aegisdroid.app`
- Minimum Android Version: Android 6.0 (SDK 23)
- Build Type: Debug
- Release Tag: `v1.2.0`

**Download:**
- [Download AegisDroid v1.2.0 APK](https://code.swecha.org/akshara.vangari/aegisdroid/-/releases/v1.2.0/downloads/app-debug.apk)
- [View GitLab Release](https://code.swecha.org/akshara.vangari/aegisdroid/-/releases/v1.2.0)

## Python Desktop Toolkit

### Requirements

- Python 3.10+
- Android SDK Platform Tools (`adb`)
- One authorized Android device with USB debugging enabled

### Installation

From the repository root:

```sh
bash scripts/install.sh
source .venv/bin/activate
```

### Device Inventory and Scanning

```sh
python -m aegisdroid.main check
python -m aegisdroid.main devices
python -m aegisdroid.main scan
python -m aegisdroid.main scan --device SERIAL --json scan.json
python -m aegisdroid.main scan --device SERIAL --json scan.json --analyze-sdk-signatures
python -m aegisdroid.main audit-permissions --device SERIAL
```

The scanner reports device identity and installed package information available through ADB. It classifies system and user applications and applies manufacturer/model rules for Samsung, Xiaomi, Redmi, POCO, OnePlus, Google/Pixel, Motorola, Vivo, iQOO, OPPO and Realme.

Unknown and uncertain packages are not eligible for disabling. Packages must be reviewed and explicitly allowlisted before a disable operation can proceed.

### SDK Signature Analysis

Scan JSON can include evidence-backed exact package identifier observations for curated advertising, analytics and telemetry components.

The optional `--analyze-sdk-signatures` option reads accessible installed APK splits into a temporary host directory and searches DEX strings for curated SDK package signatures.

A DEX match does not prove that an SDK was initialized or transmitted data. No network or runtime behavior is inspected.

Each observation includes its source, confidence and explanation. Unknown apps are not automatically classified as malicious. These observations never add packages to the removal allowlist or trigger device changes.

### Reversible Package Management

The only package modification currently implemented is `pm disable-user` for an allowlisted, non-system, non-protected package.

```sh
python -m aegisdroid.main disable PACKAGE --device SERIAL
python -m aegisdroid.main restore PACKAGE --device SERIAL
```

The disable operation requires the exact confirmation phrase:

```text
disable PACKAGE
```

Restoration requires:

```text
enable PACKAGE
```

ADB package-manager metadata snapshots are written under `backups/metadata/`. They do not contain APK files or application data and cannot restore an uninstalled app.

No package operation runs automatically.

### Permission Auditing

The `audit-permissions` command reads Android's dangerous permission list and per-package `dumpsys package` grant states for user 0.

It reports granted, denied and unknown states separately. Missing dump entries are not treated as denied.

The command is read-only and does not inspect special app access or permission history.

### Export and Import History

Export recorded desktop actions:

```sh
python -m aegisdroid.main export-history --output aegisdroid-history.json
```

The Android app can import this JSON through the system document picker to view recorded actions. Import is read-only and does not allow the APK to execute ADB commands.

## Performance Snapshots

Performance snapshots record:

- RAM information from `/proc/meminfo`
- `/data` storage capacity from `df`
- Device identity
- Capture timestamp
- Operator-supplied test conditions

Optional application launch timing uses Android `am start -W`. It reports Android's start timing, not rendered-frame latency.

Capture before and after under comparable conditions:

```sh
python -m aegisdroid.main measure --output before.json --conditions "rebooted; idle 5 min; screen 50%; Wi-Fi on" --launch-package com.example.app
```

Perform the documented change manually, then repeat:

```sh
python -m aegisdroid.main measure --output after.json --conditions "rebooted; idle 5 min; screen 50%; Wi-Fi on" --launch-package com.example.app

python -m aegisdroid.main compare-measurements before.json after.json --output comparison.json
```

The comparison reports raw deltas and whether recorded conditions and available device identity fields match. It does not independently establish that a change improved performance.

## Android Application

The native Kotlin Android app is located in [`launcher/android`](launcher/android/README.md).

### Features

- Quick-launch Home interface
- Application drawer with installed-app discovery
- Searchable installed application inventory
- Device information
- PackageManager-based dangerous-permission overview
- Read-only history and performance snapshot import
- Live available RAM and `/data` storage information
- English, Telugu and Hindi language support
- D-pad and keyboard navigation
- Focus management and restoration
- Background application loading
- DNS-based ad and tracker filtering
- Local VPN-based DNS filtering with essential-domain protection
- Opt-in promotional notification filtering
- AdGuard Private DNS guided flow
- HTTPS trusted blocklist source management

The application reports system/user application flags and does not identify ad trackers solely from package names.

The app manifest declares `QUERY_ALL_PACKAGES`, `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` and `WAKE_LOCK`. The VPN service is bound with `BIND_VPN_SERVICE`; the notification listener is bound with `BIND_NOTIFICATION_LISTENER_SERVICE` and is not exported.

The Privacy screen can import desktop scan JSON reports to display package observations and their source metadata. It does not scan APK contents itself.

### DNS Protection

AegisDroid uses DNS-based filtering through a local VPN service. The service creates a TUN interface and intercepts DNS traffic in DNS-only mode (UDP/53). Eligible queries are forwarded upstream to numeric DNS resolvers; blocked domains receive a synthesized NXDOMAIN response.

The filtering policy prioritizes essential domains and user allowlists before eligible blocklist entries. Unknown domains are forwarded by default to preserve connectivity.

The VPN service also provides:

- A short, bounded DNS response cache for forwarded queries.
- Best-effort blocking of known DoH resolver IPs (toggle available in the Ad Blocking screen).
- An optional HTTPS trusted blocklist source with validation and rollback.
- Essential-domain protection and allowlist precedence; DNS forwarding failures are not counted as blocks.

DNS filtering is best-effort and does not guarantee that every advertisement or tracker will be blocked. It does not perform HTTPS interception, TLS inspection or content filtering; encrypted DNS (DoH/DoT/Private DNS) may bypass filtering.

The Android APK does not use root access, perform HTTPS interception or execute desktop ADB package-management operations.

### Android Installation

The v1.2.0 debug APK has been installed and launched on a physical Android device, as recorded in the v1.2.0 release verification (see [Release Verification](#release-verification)). This documentation does not re-verify device behavior. HOME runtime and default Home selection on a physical device remain unverified.

To install the debug APK using ADB:

```sh
adb install -r launcher/android/app/build/outputs/apk/debug/app-debug.apk
```

To select AegisDroid as the default Home application, use Android Settings:

**Settings → Apps → Default apps → Home app**

Menu names may vary by Android version and manufacturer.

### Android Build

Build requirements:

- Java 21
- Android SDK Platform 35
- Android Build Tools 35.0.0

Build using the existing Gradle wrapper:

```sh
cd launcher/android
./gradlew assembleDebug
```

Generated APK:

```text
launcher/android/app/build/outputs/apk/debug/app-debug.apk
```

`QUERY_ALL_PACKAGES` is declared for application inventory. Application visibility and metadata can vary by Android version and distribution policy. Permission details should be reviewed in Android Settings.

## Tests and Documentation

Run the Python test suite:

```sh
PYTHONPATH=. .venv/bin/python -m pytest -q
```

The project includes automated checks for the scanner, evidence rules, optional static DEX signature analysis, package safety gates, state records, performance parsers and Android functionality.

### Current verification (2026-12-22)

- Python suite: 93 passed (`PYTHONPATH=. .venv/bin/python -m pytest -q`).
- Android JVM unit tests: 31 passed, 0 failures (4 test classes: `DnsCorrelationStoreTest`, `DnsFilteringEngineTest`, `DnsPacketUtilsTest`, `VpnLifecycleTest`).
- Android lint: 0 errors; 44 pre-existing warnings (unused resources, text localization, target SDK, newer dependency versions).
- Debug APK build: `assembleDebug` successful.
- Instrumentation tests (2, in `AdBlockingInstrumentationSmokeTest`) require a connected device; not run.
- The curated blocklist (`config/ad_domains.json`) and the bundled Android asset are byte-identical (SHA-256 `1c1d3625b2a77080b49e5ec609a86c964ccd6e26f0cb1ff24cada1ef2b0be09a`).

Additional documentation:

- [Architecture](docs/architecture.md)
- [Safety Policy](docs/safety.md)
- [Android README](launcher/android/README.md)
- [Third-Party Notices](THIRD_PARTY_NOTICES.md)

## Release Verification

The entries below are the historical results recorded for the v1.2.0 release. See [Current verification](#current-verification-2026-12-22) for the results of the open-source preparation pass.

- GitLab Release: `v1.2.0`
- Release commit: `0cc93a1c4c81a5b5ccfc02f7e2c53f47c3da104d`
- Debug APK build: Successful
- APK signature verification: Successful (v1 and v2)
- Python tests: 93 passed
- Android unit tests: Successful
- Android lint: Successful
- Physical-device APK installation and launch: Successfully tested

**APK SHA-256:**

```text
3994376f497871017dbdbb9ac89e536e911dee57444b292f57f05c047fd5aa43
```

## Limitations and Privacy Considerations

- DNS-only filtering cannot block first-party ads, hardcoded-IP ads, shared essential-domain ads, or all in-app ads; filtering is best-effort.
- Encrypted DNS (DoH/DoT/Private DNS) may bypass filtering; only best-effort known-DoH-resolver indicators are provided.
- The DNS-only single-`VpnService` architecture does not provide per-packet originating-app (UID) attribution; attribution is domain/source level only.
- The Python toolkit only modifies packages through the explicitly confirmed `pm disable-user`/`restore` flow; no package operation runs automatically.
- The Android app does not scan APK contents, does not collect browsing content, and does not connect to the desktop toolkit.
- Metadata snapshots and scan JSON contain device/package details; treat them as local data.

## License

AegisDroid is licensed under the MIT License. See [`LICENSE`](LICENSE).

The MIT license applies to the original AegisDroid code and content. Third-party components (Gradle wrapper, Kotlin, AndroidX libraries, Python dependencies) are distributed under their own licenses; see [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for the recorded attribution and license information.
