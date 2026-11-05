"""Read-only ADB permission audit parsing and reporting tests."""

from unittest.mock import patch

import pytest

from aegisdroid.auditor.privacy_auditor import PrivacyAuditor
from aegisdroid.device.adb_manager import AdbResult

DANGEROUS_LIST = """
dangerous permissions:
group:android.permission-group.CAMERA
  permission:android.permission.CAMERA
group:android.permission-group.LOCATION
  permission:android.permission.ACCESS_FINE_LOCATION
"""
PACKAGE_DUMP = """
Package [com.example.app]:
  requested permissions:
    android.permission.CAMERA
    android.permission.ACCESS_FINE_LOCATION
    android.permission.INTERNET
  install permissions:
    android.permission.INTERNET: granted=true, flags=[ GRANTED_BY_DEFAULT ]
  User 0:
    runtime permissions:
      android.permission.CAMERA: granted=true, flags=[ USER_SET ]
      android.permission.ACCESS_FINE_LOCATION: granted=false, flags=[ USER_SET ]
"""


class FakeAdb:
    def __init__(self, dump: str = PACKAGE_DUMP):
        self.dump = dump
        self.commands: list[list[str]] = []

    def _run_adb(self, args):
        self.commands.append(args)
        if "list" in args:
            return AdbResult(True, DANGEROUS_LIST, "", 0)
        return AdbResult(True, self.dump, "", 0)


def test_audit_package_returns_only_dangerous_requested_permissions_with_state():
    adb = FakeAdb()
    result = PrivacyAuditor(adb).audit_package_permissions(
        "com.example.app", "emulator-5554"
    )
    assert result == {
        "package": "com.example.app",
        "user_id": 0,
        "audit_status": "complete",
        "permissions": [
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.CAMERA",
        ],
        "permission_states": [
            {"name": "android.permission.ACCESS_FINE_LOCATION", "status": "denied"},
            {"name": "android.permission.CAMERA", "status": "granted"},
        ],
        "granted_permissions": ["android.permission.CAMERA"],
        "denied_permissions": ["android.permission.ACCESS_FINE_LOCATION"],
        "unknown_permissions": [],
        "total": 2,
    }
    assert adb.commands[0][:3] == ["-s", "emulator-5554", "shell"]
    assert "dumpsys" in adb.commands[1]


def test_missing_permission_state_is_unknown_not_denied():
    dump = "requested permissions:\n  android.permission.CAMERA\n"
    result = PrivacyAuditor(FakeAdb(dump)).audit_package_permissions("com.example.app")
    assert result["permission_states"] == [
        {"name": "android.permission.CAMERA", "status": "unknown"}
    ]
    assert result["denied_permissions"] == []


def test_permission_audit_uses_user_zero_grants_when_dumps_include_multiple_users():
    dump = """
    requested permissions:
      android.permission.CAMERA
    User 0:
      runtime permissions:
        android.permission.CAMERA: granted=true, flags=[]
    User 10:
      runtime permissions:
        android.permission.CAMERA: granted=false, flags=[]
    """
    result = PrivacyAuditor(FakeAdb(dump)).audit_package_permissions("com.example.app")
    assert result["granted_permissions"] == ["android.permission.CAMERA"]
    assert result["denied_permissions"] == []


def test_invalid_package_is_rejected_before_adb():
    adb = FakeAdb()
    assert PrivacyAuditor(adb).audit_package_permissions("bad;package") is None
    assert adb.commands == []


def test_unrecognized_dump_fails_closed():
    auditor = PrivacyAuditor(FakeAdb("unrecognized manufacturer output"))
    assert auditor.audit_package_permissions("com.example.app") is None


def test_audit_all_excludes_system_apps_by_default(mock_adb_manager):
    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)
    packages = [
        {"package": "com.example.app", "is_system": False},
        {"package": "com.android.settings", "is_system": True},
    ]
    with (
        patch(
            "aegisdroid.auditor.privacy_auditor.PackageScanner.list_packages",
            return_value=packages,
        ),
        patch.object(
            auditor, "audit_package_permissions", return_value={"package": "ok"}
        ) as audit,
    ):
        assert auditor.audit_all_packages_privacy() == [{"package": "ok"}]
    audit.assert_called_once_with("com.example.app", None)


def test_audit_all_keeps_packages_with_unavailable_results_visible(mock_adb_manager):
    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)
    packages = [{"package": "com.example.app", "is_system": False}]
    with (
        patch(
            "aegisdroid.auditor.privacy_auditor.PackageScanner.list_packages",
            return_value=packages,
        ),
        patch.object(auditor, "audit_package_permissions", return_value=None),
    ):
        results = auditor.audit_all_packages_privacy()
    assert results[0]["package"] == "com.example.app"
    assert results[0]["audit_status"] == "unavailable"


def test_overprivileged_review_counts_granted_only_and_validates_threshold(
    mock_adb_manager,
):
    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)
    results = [
        {
            "package": "com.example.app",
            "granted_permissions": ["p1", "p2", "p3", "p4", "p5"],
        },
        {"package": "com.denied.app", "granted_permissions": [], "total": 20},
    ]
    with patch.object(auditor, "audit_all_packages_privacy", return_value=results):
        assert auditor.find_overprivileged_packages(threshold=5) == [
            {
                "package": "com.example.app",
                "permission_count": 5,
                "permissions": ["p1", "p2", "p3", "p4", "p5"],
            }
        ]
        with pytest.raises(ValueError, match="at least 1"):
            auditor.find_overprivileged_packages(threshold=0)


def test_dangerous_permission_summary_is_structured_and_caches_result():
    adb = FakeAdb()
    auditor = PrivacyAuditor(adb)
    summary = auditor.get_dangerous_permissions_summary()
    assert summary == {
        "permissions": [
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.CAMERA",
        ],
        "total": 2,
        "raw": False,
    }
    assert auditor.get_dangerous_permissions_summary() == summary
    assert len(adb.commands) == 1
