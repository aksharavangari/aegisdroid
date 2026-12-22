# AegisDroid safety policy

## Package changes

The Python toolkit's current package change is `pm disable-user`; it does not
uninstall packages. The command is limited to a package explicitly present in
the generic or matching OEM `remove` allowlist. Unknown, uncertain, `keep`,
system and protected packages are denied. `config/package_rules.json` starts
with empty allowlists. Malformed rule JSON loads as empty rules, which also
blocks changes.

Before the ADB mutation, the user must type the exact `disable PACKAGE` phrase.
The command checks protected/system/rule eligibility both before and after that
prompt. The device serial is passed explicitly when selected. `restore PACKAGE`
requires a recorded disable and the exact `enable PACKAGE` phrase, then invokes
`pm enable`. This enables the package for that Android user; Android behavior
can vary by package and OS version. No package mutation is automatic.

When requested, AegisDroid stores `pm dump` output as a metadata snapshot in
`backups/metadata/<device>/`. It is not an APK or application-data backup and
cannot restore an uninstalled app. The state record identifies the actual
`pm disable-user` action, whether a metadata snapshot was stored, its path, and
that app data was not backed up. These files may contain device/package details;
protect them as local data.

## Android APK

The APK uses PackageManager and standard Android UI APIs. It does not run ADB,
request root, uninstall, or disable applications. Installed app visibility and
permission details depend on Android version and OEM behavior. The HOME intent
filter is compiled into the app, but actual default-home selection and runtime
behavior require verification on a physical Android device.

The manifest declares `QUERY_ALL_PACKAGES`, `INTERNET`, `ACCESS_NETWORK_STATE`,
`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` and `WAKE_LOCK`. The VPN
service is bound with `BIND_VPN_SERVICE`; the notification listener is bound
with `BIND_NOTIFICATION_LISTENER_SERVICE` and is not exported.

## VPN and DNS filtering

The Android app includes a local VPN service (`VpnService`) that creates a TUN
interface and filters DNS traffic in DNS-only mode (UDP/53). The service does
not use root, does not proxy or intercept TCP/53, and does not perform HTTPS
interception or TLS inspection. Essential domains and user allowlists take
precedence over blocklist entries; unknown domains are forwarded by default.
DNS forwarding failures are not counted as blocks.

Encrypted DNS (DoH/DoT/Private DNS) may bypass filtering. Only best-effort
indicators for known DoH resolver IPs are available (toggle in the Ad Blocking
screen). Notification filtering is opt-in and conservative.

## ADB and classification limits

- Use one authorized device; specify `--device SERIAL` when needed.
- Do not treat an OEM classification as proof an app is safe to disable.
- Add packages to an explicit allowlist only after reviewing device-specific
  impact. Protected package checks cannot be overridden by the rules.
- Performance commands collect measurements. They do not declare improvement;
  compare repeated snapshots under recorded, comparable conditions. The report
  flags differing recorded conditions or available device identity values, and
  app launch timing is one `am start -W` sample rather than a repeated benchmark.
- `audit-permissions` reads requested dangerous permissions and ADB-reported
  grants for Android user 0. Missing grant-state data is reported as unknown;
  special access and permission history are outside its scope.
- Metadata snapshots do not back up APKs, user data or device state.
- Security observations are exact package identifier matches or, only when
  `scan --analyze-sdk-signatures` is requested, static DEX package-string
  matches. APK splits are copied to a temporary host directory for the scan;
  ADB read access varies and the directory is temporary. A match is not proof
  of SDK initialization, actual data collection, maliciousness or a safe
  removal target. No runtime traffic analysis is performed. Sources and
  confidence are included in scan JSON.

## Recovery

For a package disabled by AegisDroid, use `python -m aegisdroid.main
restore PACKAGE --device SERIAL`, confirm the exact prompt, or use Android's
package manager through ADB with `adb -s SERIAL shell pm enable PACKAGE`.
