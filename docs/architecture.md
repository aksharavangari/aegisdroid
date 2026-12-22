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
   `PackageIntelligence` adds source/confidence/explanation records for exact
   package IDs. Its optional DEX scan pulls readable APK splits to temporary
   host storage and checks a curated SDK signature list. Inaccessible APKs are
   recorded as partial/unavailable. A signature match does not establish SDK
   initialization or network activity. Unknown packages remain unsafe to disable.
3. `PackageRemover` checks protected packages, system status (on the selected
   device serial) and normalized
   OEM/generic rule buckets. Only explicit `remove` entries can proceed, after
   the user types a confirmation phrase. The mutation uses `pm disable-user`.
4. `StateManager` records disable and re-enable events. A metadata snapshot is
   stored separately and explicitly marked non-restorable.
5. `PerformanceMonitor` captures RAM, `/data` capacity and optional Android
   `am start -W` timings. Comparisons validate nested timing values, flag
   different conditions/device identity and report numeric deltas without
   inferring improvement. The launch timing is a single Android-reported value.
6. `PrivacyAuditor` reads the dangerous permission list and package dump through
   ADB, reports requested grant states for user 0, and leaves missing state as
   unknown. It does not inspect special app access or permission history.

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
History imports the Python state JSON, Privacy imports the Python package scan
JSON, and Performance imports Python before/after measurement JSON. These are
explicit read-only file handoffs. Strings and plural
forms are in English, Telugu and Hindi resources with an in-app language selector.
The manifest includes a launcher intent query and requests `QUERY_ALL_PACKAGES`
for full inventory/permission review; store policy approval may be needed. The
APK does not connect to ADB or modify other packages.

The `adblock` package adds a local VPN service (`AegisDroidVpnService`) that
creates a TUN interface and filters DNS traffic in DNS-only mode (UDP/53).
It provides essential-domain protection and allowlist precedence before
blocklist entries, a bounded DNS response cache for forwarded queries,
best-effort blocking of known DoH resolver IPs, and an optional HTTPS
trusted blocklist source with validation and rollback. An opt-in
notification listener filters promotional notifications conservatively.
The app also provides an AdGuard Private DNS guided flow and OEM/browser
protection screens.

## Verification status

Automated Python tests cover scanning/classification, malformed rules, protected
and unknown package denial, confirmation rejection, state recording, export and
measurement parsing. `assembleDebug` and `lintDebug` compile and inspect the
Android project. The recorded v1.2.0 release verification states that the v1.2.0
debug APK was installed and launched on a physical Android device (see the root
`README.md` and `RELEASE_NOTES.md`). A successful build does not verify Home
selection, PackageManager results, permissions or UI navigation on a physical
device; those tests remain outstanding. Instrumentation tests on a device
require a connected device and remain unexecuted.
