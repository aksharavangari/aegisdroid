"""Conservative package classification and scan behavior."""

import json
import zipfile
from pathlib import Path

import pytest

from aegisdroid.device.adb_manager import AdbResult, DeviceInfo
from aegisdroid.scanner.package_scanner import PackageScanError, PackageScanner
from config.package_intelligence import PackageIntelligence


def test_classifier_keeps_unknown_system_package_unknown():
    assert (
        PackageScanner.classify(
            {"package": "vendor.mystery.service", "is_system": True}, "Samsung"
        )
        == "unknown"
    )
    assert (
        PackageScanner.classify(
            {"package": "com.android.vendor.extension", "is_system": True}
        )
        == "unknown"
    )


def test_classifier_distinguishes_user_essential_and_oem():
    assert (
        PackageScanner.classify({"package": "com.example.app", "is_system": False})
        == "user_installed"
    )
    assert (
        PackageScanner.classify({"package": "com.android.settings", "is_system": True})
        == "essential_system"
    )
    assert (
        PackageScanner.classify(
            {"package": "com.miui.analytics", "is_system": True}, "Xiaomi"
        )
        == "known_oem"
    )
    assert (
        PackageScanner.classify(
            {"package": "com.samsung.android.calendar", "is_system": True}, "Samsung"
        )
        == "known_oem"
    )


def test_configured_oem_rules_drive_scanner_classification(tmp_path):
    from config.package_rules import PackageRulesManager

    path = tmp_path / "rules.json"
    path.write_text(
        json.dumps(
            {
                "generic": {"remove": [], "keep": [], "uncertain": ["vendor.unknown"]},
                "oem": {
                    "xiaomi": {"default": {"keep": ["com.vendor.keep"]}, "models": {}},
                    "poco": {
                        "default": {"remove": ["com.vendor.review"]},
                        "models": {},
                    },
                },
            }
        )
    )
    scanner = PackageScanner(object(), rules_mgr=PackageRulesManager(str(path)))

    assert (
        scanner.classify_with_rules(
            {"package": "com.vendor.keep", "is_system": True}, "Xiaomi", "POCO F6"
        )
        == "known_oem"
    )
    assert (
        scanner.classify_with_rules(
            {"package": "com.vendor.review", "is_system": True}, "Xiaomi", "POCO F6"
        )
        == "potentially_unnecessary"
    )
    assert (
        scanner.classify_with_rules(
            {"package": "vendor.unknown", "is_system": True}, "Xiaomi", "POCO F6"
        )
        == "unknown"
    )
    assert (
        scanner.classify_with_rules(
            {"package": "vendor.mystery", "is_system": True}, "Xiaomi", "POCO F6"
        )
        == "unknown"
    )


def test_system_flag_comes_from_adb_subset():
    class FakeAdb:
        def _run_adb(self, args):
            if "-s" in args:
                return AdbResult(True, "package:com.android.settings\n", "", 0)
            return AdbResult(
                True, "package:com.android.settings\npackage:com.example.app\n", "", 0
            )

    packages = PackageScanner(FakeAdb()).list_packages()
    assert {p["package"] for p in packages if p["is_system"]} == {
        "com.android.settings"
    }
    assert (
        next(p for p in packages if p["package"] == "com.example.app")["install_type"]
        == "user"
    )


def test_scan_rejects_unauthorized_device():
    class FakeAdb:
        def detect_devices(self):
            return [
                DeviceInfo(
                    "phone", "unauthorized", "Unknown", "Unknown", "Unknown", 0, 0
                )
            ]

    with pytest.raises(PackageScanError, match="unauthorized"):
        PackageScanner(FakeAdb()).scan()


def test_json_export(tmp_path):
    target = tmp_path / "scan.json"
    PackageScanner.export_json({"packages": []}, target)
    assert json.loads(target.read_text()) == {"packages": []}


def test_evidence_signals_match_exact_package_ids_and_keep_provenance():
    intelligence = PackageIntelligence()
    analytics = intelligence.signals_for("com.miui.analytics")
    assert analytics
    assert analytics[0]["category"] == "telemetry"
    assert analytics[0]["source_url"].startswith("https://")
    assert analytics[0]["confidence"] == "medium"
    assert "does not confirm" in analytics[0]["explanation"]
    assert analytics[0]["translations"]["te"]["explanation"]
    assert analytics[0]["translations"]["hi"]["explanation"]
    assert intelligence.signals_for("com.miui.analytics.helper") == []
    assert intelligence.signals_for("com.example.unknown") == []


def test_ad_services_is_identified_as_platform_not_tracker_or_malware():
    scanner = PackageScanner(object())
    package = {"package": "com.google.android.adservices.api", "is_system": True}
    assert scanner.classify_with_rules(package, "Google", "Pixel 9") == "known_oem"
    finding = scanner.intelligence.signals_for(package["package"])[0]
    assert finding["category"] == "advertising_framework"
    assert "not evidence" in finding["explanation"]


def test_unity_ads_signature_has_official_source_and_localized_limitations():
    intelligence = PackageIntelligence()
    finding = next(
        item
        for item in intelligence.signatures_in(b"Lcom/unity3d/ads/UnityAds;")
        if item["label"] == "Unity Ads SDK"
    )
    assert finding["category"] == "advertising_sdk"
    assert finding["source_url"].startswith("https://docs.unity.com/")
    assert "does not prove" in finding["explanation"]
    assert finding["translations"]["te"]["explanation"]
    assert finding["translations"]["hi"]["explanation"]


def test_oem_prefixes_cover_requested_manufacturers_without_bloat_claims():
    packages = (
        "com.samsung.feature",
        "com.miui.feature",
        "com.xiaomi.feature",
        "com.oneplus.feature",
        "com.oplus.feature",
        "com.google.feature",
        "com.motorola.feature",
        "com.vivo.feature",
        "com.iqoo.feature",
        "com.oppo.feature",
        "com.coloros.feature",
        "com.realme.feature",
    )
    for package_name in packages:
        assert (
            PackageScanner.classify({"package": package_name, "is_system": True})
            == "known_oem"
        )
    assert (
        PackageScanner.classify({"package": "com.vendor.unknown", "is_system": True})
        == "unknown"
    )


def test_corrupt_package_intelligence_fails_closed(tmp_path):
    path = tmp_path / "intelligence.json"
    path.write_text("{broken")
    intelligence = PackageIntelligence(path)
    assert intelligence.load_error
    assert intelligence.signals_for("com.miui.analytics") == []
    assert intelligence.oem_for("com.samsung.android.bixby.agent") == set()


def test_package_intelligence_rejects_missing_localized_evidence(tmp_path):
    path = tmp_path / "intelligence.json"
    path.write_text(
        json.dumps(
            {
                "schema_version": 1,
                "privacy_signals": [
                    {
                        "package": "com.example.signal",
                        "category": "telemetry",
                        "label": "Example",
                        "confidence": "medium",
                        "explanation": "Static evidence only.",
                        "source_name": "Example source",
                        "source_url": "https://example.org/evidence",
                        "translations": {"te": {"label": "స్థానిక"}},
                    }
                ],
            }
        )
    )
    intelligence = PackageIntelligence(path)
    assert intelligence.load_error
    assert intelligence.signals_for("com.example.signal") == []


def test_package_intelligence_rejects_non_https_evidence_urls(tmp_path):
    path = tmp_path / "intelligence.json"
    data = json.loads(
        (
            Path(__file__).resolve().parents[1] / "config/package_intelligence.json"
        ).read_text()
    )
    data["privacy_signals"][0]["source_url"] = "http://example.org/evidence"
    path.write_text(json.dumps(data))
    intelligence = PackageIntelligence(path)
    assert intelligence.load_error
    assert intelligence.signals_for("com.miui.analytics") == []


def test_scan_exports_evidence_for_exact_package_matches():
    class FakeAdb:
        def _run_adb(self, args):
            packages = "package:com.miui.analytics\npackage:com.vendor.unknown\n"
            if args[-1] == "-s":
                return AdbResult(
                    True,
                    "package:com.miui.analytics\npackage:com.vendor.unknown\n",
                    "",
                    0,
                )
            return AdbResult(True, packages, "", 0)

    device = DeviceInfo("serial", "device", "Xiaomi", "POCO F6", "15", 35, 35)
    report = PackageScanner(FakeAdb()).scan(device=device, include_metadata=False)
    analytics, unknown = report["packages"]
    assert report["schema_version"] == 1
    assert report["intelligence_status"] == "loaded"
    assert analytics["category"] == "potentially_unnecessary"
    assert analytics["removal_recommendation"] == "review_required"
    assert analytics["privacy_indicators"][0]["source_url"].startswith("https://")
    assert analytics["privacy_indicators"][0]["source_name"]
    assert analytics["privacy_indicators"][0]["confidence"] in {
        "low",
        "medium",
        "high",
    }
    assert unknown["privacy_indicators"] == []
    assert unknown["category"] == "unknown"
    assert unknown["removal_recommendation"] == "never_assume_safe"


def test_optional_dex_signature_scan_is_read_only_and_reports_provenance(tmp_path):
    commands = []

    class FakeAdb:
        def _run_adb(self, args):
            commands.append(args)
            if "path" in args:
                return AdbResult(True, "package:/data/app/sample/base.apk\n", "", 0)
            if "stat" in args:
                return AdbResult(True, "4096\n", "", 0)
            if "pull" in args:
                with zipfile.ZipFile(args[-1], "w") as apk:
                    apk.writestr("classes.dex", b"Lcom/google/android/gms/ads/AdView;")
                return AdbResult(True, "1 file pulled", "", 0)
            if args[-1] == "-s":
                return AdbResult(True, "package:com.example.ads\n", "", 0)
            return AdbResult(True, "package:com.example.ads\n", "", 0)

    device = DeviceInfo("serial", "device", "Google", "Pixel", "15", 35, 35)
    report = PackageScanner(FakeAdb()).scan(
        device=device,
        include_metadata=False,
        analyze_sdk_signatures=True,
    )
    app = report["packages"][0]
    assert app["sdk_scan_status"] == "complete"
    assert app["privacy_indicators"][0]["category"] == "advertising_sdk"
    assert app["privacy_indicators"][0]["evidence_type"] == (
        "DEX class-package string match"
    )
    assert app["privacy_indicators"][0]["source_url"].startswith("https://")
    assert all(
        not any(token in command for token in ("disable-user", "uninstall", "enable"))
        for command in commands
    )


def test_optional_dex_scan_skips_apk_over_size_limit_before_pull():
    commands = []

    class FakeAdb:
        def _run_adb(self, args):
            commands.append(args)
            if "path" in args:
                return AdbResult(True, "package:/data/app/sample/base.apk\n", "", 0)
            if "stat" in args:
                return AdbResult(True, "157286401\n", "", 0)
            if args[-1] == "-s":
                return AdbResult(True, "package:com.example.ads\n", "", 0)
            return AdbResult(True, "package:com.example.ads\n", "", 0)

    scanner = PackageScanner(FakeAdb())
    findings, status = scanner._scan_sdk_signatures("com.example.ads", "serial")
    assert findings == []
    assert status == "partial"
    assert not any("pull" in command for command in commands)


def test_optional_dex_scan_marks_unavailable_size_probe_partial():
    class FakeAdb:
        def _run_adb(self, args):
            if "path" in args:
                return AdbResult(True, "package:/data/app/sample/base.apk\n", "", 0)
            if "stat" in args:
                return AdbResult(False, "", "stat unsupported", 1)
            return AdbResult(True, "", "", 0)

    findings, status = PackageScanner(FakeAdb())._scan_sdk_signatures(
        "com.example.ads", "serial"
    )
    assert findings == []
    assert status == "partial"


def test_optional_dex_scan_rejects_oversized_uncompressed_dex(monkeypatch):
    import aegisdroid.scanner.package_scanner as scanner_module

    monkeypatch.setattr(scanner_module, "MAX_DEX_ENTRY_BYTES", 4)

    class FakeAdb:
        def _run_adb(self, args):
            if "path" in args:
                return AdbResult(True, "package:/data/app/sample/base.apk\n", "", 0)
            if "stat" in args:
                return AdbResult(True, "4096\n", "", 0)
            if "pull" in args:
                with zipfile.ZipFile(args[-1], "w") as apk:
                    apk.writestr("classes.dex", b"12345")
                return AdbResult(True, "1 file pulled", "", 0)
            return AdbResult(True, "", "", 0)

    findings, status = PackageScanner(FakeAdb())._scan_sdk_signatures(
        "com.example.ads", "serial"
    )
    assert findings == []
    assert status == "partial"
