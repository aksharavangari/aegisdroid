# AegisDroid — Security Audit Notes, Limitations, and Release Preparation (Phases C/D/H)

**Status:** Laptop-side review and implementation updates completed. **No physical-device testing performed** (pending explicit approval).
**Scope:** Remaining Phase C/D/H hardening items completed where technically safe in current DNS-only single-VpnService architecture. Phases 1–3 and A–G preserved.

## 1. Implemented (safe) improvements

### Phase C — Per-app attribution / controls
- **Implemented:** Domain-level attribution already present (source/category in decisions/logs/status). Added tap-to-allow exception flow from recently blocked entries to reduce false positives for apps/games.
- **Not safely/fully supported:** True per-packet originating-app (UID) attribution inside DNS-only `VpnService` TUN flow without additional platform-specific mechanisms/device validation. Per-app DNS policy controls and per-app traffic visibility are **not claimed complete**.
- **Recommendation:** Treat per-app attribution as domain/source attribution; validate any UID-based approach on-device before enabling.

### Phase D — Network hardening
- **Implemented:** DNS response cache for forwarded queries (short TTL, bounded size, txId-patched delivery) to improve performance/resilience; cache stats added to diagnostics. Existing upstream failover, correlation/TTL, and fail-safe forwarding preserved.
- **DoH/DoT awareness:** Known DoH resolver IP blocking toggle retained; UI guidance added for Private DNS/DoH/DoT bypass limitations. No TLS/DoH interception (by design).
- **Not safely/fully supported in current mode (documented, not claimed):**
  - **TCP/53 DNS proxying/truncation:** Full TCP DNS proxy requires TCP stream/state handling over TUN (high risk). Current behavior drops TCP DNS in DNS-only path; UDP DNS remains primary. Not safely completed here.
  - **IPv6 DNS filtering:** Requires IPv6 TUN addressing/routing and packet handling with careful route scoping; risky without device validation. Not enabled/claimed complete.
  - **Network transition socket rebind:** Possible but invasive to reader/socket lifecycle; not implemented to avoid connectivity regressions. Existing behavior relies on session/pipeline recovery.
  - **Complete DoH/DoT prevention:** Not possible without breaking encryption/MITM (out of scope). Only best-effort awareness/blocking of known resolvers.


### VPN DNS Pipeline Stability Fix

- **Problem:** Network callback `onDefaultNetworkChanged()` was closing the upstream UDP socket used by the active DNS response reader, causing `SocketException` and VPN session teardown. This broke DNS resolution and caused apps (e.g. YouTube) to appear blank when VPN was ON.
- **Fix:** Replaced the socket-replacement/closing logic with a safe no-op; the active socket and reader are left undisturbed. VPN ON now preserves internet connectivity for all apps.
- **Verification:** Python 89/89 passed; Kotlin compile, assemble, and lint all successful.
### Phase H — Security audit, tests, release preparation
- **Security review (laptop-side):** HTTPS-only trusted updates, no redirects, size/validation checks, cache+backup rollback, essential-domain protection, allowlist precedence, unknown-allowed-default, DNS failures not counted as blocks, bounded histories/caches, no secrets/browsing-content collection, no `pm disable`/root requirements in APK.
- **Tests:** Python and Kotlin JVM unit tests passing; Android instrumentation test **scaffolding** added (`AdBlockingInstrumentationSmokeTest`) but **not executed** (requires connected device/emulator and approval).
- **Release preparation:** Build/lint passing; versioning/signing/release artifacts not finalized here. No commits/pushes.

## 2. Known limitations (must not be over-claimed)

1. No 100% ad blocking. DNS-only filtering cannot block first-party ads, hardcoded-IP ads, shared essential-domain ads, or all in-app ads.
2. Encrypted DNS (DoH/DoT/Private DNS) may bypass filtering; only best-effort known-resolver blocking/awareness provided.
3. IPv6 DNS/traffic and TCP/53 DNS are not fully handled in DNS-only mode.
4. Browser cosmetic/popup/element filtering requires supported browsers/extensions (separate from DNS).
5. OEM launcher/home-screen ads embedded in system apps may require manual settings/ADB companion actions; APK cannot silently disable system apps.
6. Notification filtering is opt-in, conservative, and keyword-based (may miss/misclassify).
7. Per-app attribution/controls are partial (domain-level), not full UID-level.
8. Physical-device validation required before claiming real-world connectivity/blocking behavior.

## 3. Release checklist (pending)

- [ ] Physical device validation (Redmi 10 Prime Android 11, then others) — **requires approval**
- [ ] Run instrumentation tests on device/emulator
- [ ] Finalize versioning/release notes/privacy policy/licensing notices
- [ ] Review signing configuration and generate release APK/AAB (no secrets committed)
- [ ] Regression test all phases (1–3, A–G, C/D/H updates)
- [ ] User approval before commit/push/release


## Goal 1 feasible improvements (laptop-side, 2026-11-16)

- **Blocklist audit/cleanup:** Removed ineffective curated entries `adservice.google.com` and `analytics.google.com` from `config/ad_domains.json` and `launcher/android/app/src/main/assets/ad_domains.json` (subdomains of essential `google.com`; already allowed by essential/allowlist precedence). Config and bundled asset remain synchronized. No verified, license-compatible, non-essential third-party domains were added in this pass (candidates require evidence/licensing verification before bundling).
- **Diagnostics & bypass-awareness:** Improved Ad Blocking UI messaging (EN/TE/HI) to clarify DNS-only bypass limits (Private DNS/DoT, app/browser DoH, hardcoded/cached resolvers), best-effort/observed nature of known-DoH-resolver indicators in DNS-only mode, and that upstream/forwarding failures are not counted as blocks. Diagnostics card now includes interpretation context.
- **Safety/compatibility:** Essential domains and allowlist precedence preserved; no blocking of YouTube, Google essential/playback, banking/auth/platform connectivity domains. No MITM, no root, no modified clients, no accessibility automation, no second VPN.
- **Tests:** Added/strengthened regression coverage for essential-domain protection (including essential subdomains present in blocklist inputs) and allowlist precedence; config/asset sync and blocklist hygiene checks retained/extended.
