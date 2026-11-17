import json
from pathlib import Path


ESSENTIAL_DOMAINS = {
    "youtube.com", "googlevideo.com", "ytimg.com", "youtu.be",
    "google.com", "gstatic.com", "googleapis.com", "android.com",
    "microsoft.com", "windowsupdate.com", "live.com", "apple.com", "icloud.com",
    "whatsapp.com", "whatsapp.net", "github.com", "githubusercontent.com",
    "f-droid.org", "wikipedia.org", "wikimedia.org",
}

POPULAR_APP_SERVICE_DOMAINS = {
    "play.google.com", "accounts.google.com", "maps.googleapis.com",
    "login.microsoftonline.com", "office.com",
    "web.whatsapp.com", "api.whatsapp.net",
}

CRITICAL_CONNECTIVITY_DOMAINS = {
    # YouTube/playback, identity, banking/payment-common platforms, auth/update basics
    "youtube.com", "googlevideo.com", "ytimg.com", "youtu.be",
    "google.com", "gstatic.com", "googleapis.com", "android.com", "googleusercontent.com",
    "accounts.google.com", "play.google.com",
    "microsoft.com", "live.com", "office.com", "login.microsoftonline.com", "windowsupdate.com",
    "apple.com", "icloud.com",
    "whatsapp.com", "whatsapp.net",
}


def _load_config(path: str):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def _is_or_subdomain_of(domain: str, parent: str) -> bool:
    domain = domain.lower().strip().strip(".")
    parent = parent.lower().strip().strip(".")
    return domain == parent or domain.endswith("." + parent)


def test_curated_blocklists_never_block_essential_or_popular_service_domains():
    for p in ["config/ad_domains.json", "launcher/android/app/src/main/assets/ad_domains.json"]:
        data = _load_config(p)
        blocked = {item.get("domain", "").lower().strip(".") for item in data.get("domains", [])}
        allow = {d.lower().strip(".") for d in data.get("default_allowlist", [])}
        for domain in ESSENTIAL_DOMAINS | POPULAR_APP_SERVICE_DOMAINS:
            assert domain not in blocked, f"{domain} must not be in blocklist ({p})"
        # blocklist must not contain subdomains of critical/essential connectivity domains
        for b in blocked:
            for critical in CRITICAL_CONNECTIVITY_DOMAINS:
                assert not _is_or_subdomain_of(b, critical), f"{b} must not block/subdomain essential {critical} ({p})"
        # critical essentials should be explicitly allowlisted
        for domain in ["youtube.com", "googlevideo.com", "ytimg.com", "googleapis.com", "gstatic.com"]:
            assert domain in allow, f"{domain} should be in default_allowlist ({p})"


def test_config_and_asset_blocklists_are_synchronized():
    cfg = _load_config("config/ad_domains.json")
    asset = _load_config("launcher/android/app/src/main/assets/ad_domains.json")
    assert [d.get("domain") for d in cfg.get("domains", [])] == [d.get("domain") for d in asset.get("domains", [])]
    assert cfg.get("default_allowlist", []) == asset.get("default_allowlist", [])


def test_config_domains_are_normalized_and_categorized_for_phase3_intelligence():
    data = _load_config("config/ad_domains.json")
    seen = set()
    allowed_categories = {"advertising", "tracking", "analytics", "attribution", "telemetry"}
    for item in data.get("domains", []):
        d = item.get("domain", "").strip().lower()
        assert d and "." in d
        assert d == d.strip(".")
        assert d not in seen, f"duplicate domain in config: {d}"
        seen.add(d)
        assert item.get("category"), f"missing category for {d}"
        assert item.get("category").lower() in allowed_categories, f"unexpected category for {d}"
        assert item.get("confidence"), f"missing confidence for {d}"
        assert item.get("source"), f"missing source attribution for {d}"
