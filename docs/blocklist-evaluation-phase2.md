# Phase 2 Blocklist Evaluation (AegisDroid)

**Date:** 2026-11-13
**Scope:** Phase 2 – Intelligent DNS Ad Blocking Engine (laptop-side evaluation; no device/APK install).
**Purpose:** Evaluate AdAway, StevenBlack, OISD, and HaGeZi blocklists for potential use in AegisDroid DNS filtering. Verify list URLs, licenses, maintenance status, and redistribution requirements before any bundling/integration decision.
**Constraints applied:** No blind blocking of unknown/suspicious domains; allowlist/essential-domain precedence preserved; DNS-only, single-`VpnService` architecture unchanged; no HTTPS interception/content inspection; no app exclusions to hide VPN issues.

> Note: Requested references `docs/ad-blocking-research.md` and `docs/complete-implementation-roadmap.md` were not present in `docs/`; corresponding planning context was reviewed from `.opencode/plan/ad-blocking-research.md`, `.opencode/plan/complete-implementation-roadmap.md`, `docs/comparative-adblock-architecture.md`, and Phase 1 plan.

## 1. Evaluation criteria

| Criterion | Why it matters for AegisDroid |
|---|---|
| **Official URL / source** | Must use trusted, canonical, HTTPS sources only. |
| **License** | Bundling/redistribution in APK/assets or mirrors requires compatible, clear license terms. |
| **Maintenance / freshness** | Stale lists reduce effectiveness; actively maintained lists with issue tracking preferred. |
| **Format / DNS compatibility** | Hosts/domain lists are compatible with DNS blocking; cosmetic/browser rules are not DNS-compatible. |
| **False-positive risk** | Unknown domains must be allowed by default; aggressive lists can break essential apps/services. |
| **Redistribution requirements** | Attribution, share-alike, non-commercial, or copyleft terms may constrain bundling in AegisDroid. |
| **Scope fit** | Prefer verified third-party ad/tracker domains; avoid categories likely to break auth/payments/media/updates/content. |

## 2. Findings

### 2.1 AdAway

| Item | Finding (from official sources reviewed) |
|---|---|
| **Project** | AdAway (open-source Android ad blocker; hosts-file/VPN-based non-root mode). |
| **Official site/repo** | https://adaway.org/ ; https://github.com/AdAway/AdAway |
| **Default hosts source (commonly referenced)** | https://raw.githubusercontent.com/AdAway/adaway.github.io/master/hosts.txt (and project host-source configuration/docs). |
| **License** | AdAway application is GPLv3+ (project). The default hosts list content/license has historically been presented separately (commonly CC BY 3.0 in ecosystem references, e.g. StevenBlack source table lists AdAway hosts as CC BY 3.0); **license/attribution for the exact hosts artifact must be confirmed from the source file/repo before bundling**. |
| **Maintenance** | Actively maintained project with ongoing releases/issues/discussions; hosts sources are curated/community-influenced. |
| **Format** | Hosts format (`0.0.0.0 domain`) — DNS-compatible after normalization. |
| **False-positive profile** | Generally mobile-focused ad/tracker blocking; relatively conservative compared to very large aggregated lists, but still requires allowlist/essential-domain protection and user rollback. |
| **Redistribution** | App code (GPLv3+) and hosts data may have different terms. **Bundling hosts data in AegisDroid requires verified license/attribution compliance for the selected AdAway source artifact.** |

**Assessment:** Good candidate as a *trusted external source option* (user-selected/configured, HTTPS, validated, cached with rollback) once exact data-license/attribution is verified. Not auto-bundled in this phase without explicit redistribution confirmation.

### 2.2 StevenBlack (Unified hosts)

| Item | Finding (from official sources reviewed) |
|---|---|
| **Project** | StevenBlack/hosts — unified hosts aggregator with base and extension variants. |
| **Official repo** | https://github.com/StevenBlack/hosts |
| **Primary raw URL (base unified)** | https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts |
| **License** | Repository/license for aggregation tooling and StevenBlack’s own contributions is **MIT** (per repo badge/readme context). **However, unified outputs include data from many upstream sources with different licenses** (e.g. AdAway CC BY 3.0, KADhosts CC BY-SA 4.0, MVPS CC BY-NC-SA 4.0, minecraft-hosts CC0-1.0, others with custom/non-commercial terms) as listed in the project’s source table. |
| **Maintenance** | Very actively maintained (frequent commits/releases/CI; large community). |
| **Format** | Hosts format — DNS-compatible; large (tens of thousands+ domains depending on variant). |
| **False-positive profile** | Base adware+malware is moderate; extension variants (social/porn/gambling/fakenews) greatly increase breakage/risk and are not suitable for default conservative DNS filtering. Size can impact memory/performance on low-end devices. |
| **Redistribution** | **Complex/mixed upstream licensing.** Redistributing a bundled unified artifact may impose attribution, share-alike, or **non-commercial** obligations depending on included sources/variants. Requires careful license audit before bundling. |

**Assessment:** Strong, well-maintained source, but **redistribution/bundling is high-risk without per-variant license audit**. Suitable only as an *advanced, user-opt-in external source* with clear warnings, validation, and rollback; **not bundled by default in Phase 2**.

### 2.3 OISD

| Item | Finding (from official sources reviewed) |
|---|---|
| **Project** | OISD blocklist (domain blocking focused on low false positives / usability). |
| **Official site** | https://oisd.nl/ |
| **Common list endpoints (project-documented historically)** | OISD publishes multiple list sizes/formats (e.g. big/small, domains/abp/hosts variants) via official download links on oisd.nl. |
| **License** | **Not clearly stated as a standard open-source redistribution license on the reviewed homepage content.** Terms of use/redistribution permissions are not explicit from fetched material. |
| **Maintenance** | Actively maintained and widely used; emphasizes curation and low false positives. |
| **Format** | Available in DNS-compatible domain/hosts/adblock-style variants (format depends on chosen list). |
| **False-positive profile** | Marketed as low false-positive / "passes the girlfriend-test" style usability; still requires local allowlist/essential-domain protection and rollback. |
| **Redistribution** | **Unclear from reviewed material.** Must not be bundled/redistributed in-app without explicit permission/license confirmation from OISD. |

**Assessment:** Attractive for false-positive-conscious blocking, but **license/redistribution terms are insufficiently verified** for bundling. Treat as **external, user-configured source only if terms allow and after validation**; defer bundling.

### 2.4 HaGeZi DNS Blocklists

| Item | Finding (from official sources reviewed) |
|---|---|
| **Project** | HaGeZi DNS Blocklists (multi-tier lists: Light/Normal/Pro/Pro++/Ultimate, plus TIF, NRD, etc.). |
| **Official repo** | https://github.com/hagezi/dns-blocklists |
| **Example raw URLs** | https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/pro-onlydomains.txt (and other tier/format variants documented in README). |
| **License** | **GPL-3.0** (repository license). |
| **Maintenance** | Very actively maintained (large project, frequent updates, extensive documentation, issue tracker/discussions). |
| **Format** | Multiple DNS-compatible formats (domains/wildcard/adblock/dnsmasq/rpz/hosts variants). Tiers vary in aggressiveness and breakage risk. |
| **False-positive profile** | Tier-dependent: Light/Normal/Pro aim for lower breakage; Pro++/Ultimate more aggressive with higher breakage risk. Project documents referral/functional tradeoffs in aggressive tiers. |
| **Redistribution** | **GPL-3.0** permits redistribution under GPL terms (copyleft, source/license/notice obligations). Bundling or mirroring list artifacts in AegisDroid requires GPL-compatible compliance handling and attribution; integration approach must be reviewed against AegisDroid licensing/distribution model. |

**Assessment:** High-quality, well-documented, actively maintained. **License is clear (GPL-3.0) but copyleft implications require product/legal review before bundling.** Technically suitable as *external, opt-in, validated source* (tiered) with strict defaults (prefer conservative tiers), but **not bundled in this phase** without compliance decision.

## 3. Comparative summary

| List | Maintenance | License clarity | DNS format | False-positive risk (typical) | Redistribution/bundling status (Phase 2) |
|---|---|---|---|---|---|
| **AdAway** | Active | Data license needs artifact-level confirmation | Hosts | Low–moderate | **Defer bundling**; verify attribution/license |
| **StevenBlack** | Very active | Mixed upstream licenses in unified outputs | Hosts | Moderate to high (by variant/size) | **Defer bundling**; license audit required |
| **OISD** | Active | Unclear from reviewed sources | Domains/hosts variants | Low (claimed) | **Defer bundling**; permission/license unclear |
| **HaGeZi** | Very active | Clear (GPL-3.0) | Multiple DNS formats | Low to high (tier-dependent) | **Defer bundling**; GPL compliance review required |

## 4. Phase 2 decision and implementation implications

1. **No third-party lists bundled in this phase.** Due to mixed/unclear redistribution constraints and need for product/license review, Phase 2 retains/strengthens the **curated, first-party configurable** AegisDroid blocklist/allowlist (`ad_domains.json`, bundled asset + validated cache) as the default safe baseline.
2. **Engine hardened for future external sources:** Safe HTTPS download (no redirects), strict validation, size/structure checks, caching, and **last-known-good rollback** implemented so trusted user-configured sources can be added later without risking connectivity or persistent bad state.
3. **Conservative filtering policy:** Unknown domains allowed by default; **allowlist and essential-domain protection take precedence**; blocking limited to verified/configured ad/tracker-domain matches (category/confidence-aware policy support added in engine) to minimize false positives and preserve essential connectivity.
4. **Connectivity-first safety:** DNS forwarding failures/timeouts are treated as failures/diagnostics, never as successful blocks; no multiple VPN services; no app exclusions/split tunneling.
5. **Recommended future adoption order (after compliance/validation):** (a) small curated/mobile-focused sources with clear redistribution terms (e.g. verified AdAway/Peter Lowe data terms), (b) conservative HaGeZi tier (e.g. Light/Normal/Pro) if GPL compliance is acceptable, (c) OISD only with explicit permission/terms, (d) StevenBlack base variants only after upstream license audit — all opt-in, validated, and rollback-protected.

## 5. Limitations of this evaluation

- Conducted from available public documentation/pages fetched in this environment; **not a legal opinion**.
- Exact, current license texts/terms for specific downloadable artifacts (especially OISD and AdAway hosts data artifact) should be re-verified at integration time.
- No runtime/device efficacy or false-positive measurement performed (Phase 2 laptop-side scope; device testing deferred per instructions).
- Browser-level cosmetic filtering and OEM/notification controls are out of scope for Phase 2.

## Phase A expansion (2026-11-13, curated, no third-party bundling)

- Expanded curated internal blocklist from 71 to 174 domains (config + asset kept in sync).
- Added mobile app/game ad network endpoints (Unity Ads, AppLovin, ironSource, Vungle, Chartboost, AdColony, Pangle/ByteDance, Mintegral, StartApp, Smaato, Liftoff, etc.), additional attribution/analytics/telemetry endpoints (Amplitude, AppMetrica, Braze, Firebase/Crashlytics endpoints where not covered by allowlisted parents), and conservative OEM ad/tracking endpoints (Xiaomi/MIUI, Samsung) that are known ad/recommendation/telemetry services (not core system).
- No essential/allowlisted domains added; subdomains of allowlisted/essential parents (e.g. googleapis.com) intentionally not added to blocklist (engine allowlist/essential precedence applies).
- No third-party lists bundled or redistributed; all additions are curated entries with source attribution.
- Limitations unchanged: DNS-only filtering cannot block first-party ads, hardcoded IP ads, encrypted DNS (DoH/DoT) bypass, shared-content-domain ads, or provide cosmetic filtering.
