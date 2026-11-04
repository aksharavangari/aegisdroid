"""Conservative package classification and scan behavior."""

import json

import pytest

from aegisdroid.device.adb_manager import AdbResult, DeviceInfo
from aegisdroid.scanner.package_scanner import PackageScanError, PackageScanner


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
        == "potentially_unnecessary"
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
