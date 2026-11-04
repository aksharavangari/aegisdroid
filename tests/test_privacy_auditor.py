"""Tests for the Privacy Auditor module using mocked ADB calls."""

from unittest.mock import MagicMock, patch

from aegisdroid.auditor.privacy_auditor import PrivacyAuditor


def test_audit_package_permissions():
    """Test auditing permissions for a package."""
    from aegisdroid.auditor.privacy_auditor import PrivacyAuditor
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "Permissions:\n"
            "  android.permission.INTERNET\n"
            "  android.permission.ACCESS_NETWORK_STATE\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        auditor = PrivacyAuditor(manager)

        result = auditor.audit_package_permissions("com.example.app")
        assert result is not None
        assert "android.permission.INTERNET" in result.get("permissions", [])


def test_audit_all_packages(mock_adb_manager):
    """Test auditing all packages."""

    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)

    with patch(
        "aegisdroid.scanner.package_scanner.PackageScanner.list_packages"
    ) as mock_list_packages:
        mock_list_packages.return_value = [{"package": "com.example.app"}]

        with patch.object(auditor, "audit_package_permissions") as mock_audit:
            mock_audit.return_value = {
                "package": "com.example.app",
                "permissions": ["PERMISSION"],
                "total": 1,
            }

            results = auditor.audit_all_packages_privacy(include_system=False)
            assert len(results) == 1
            assert results[0]["package"] == "com.example.app"


def test_find_overprivileged_packages(mock_adb_manager):
    """Test finding overprivileged packages."""

    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)

    with patch.object(manager, "_run_adb") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = ""
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        with patch.object(auditor, "audit_all_packages_privacy") as mock_audit:
            mock_audit.return_value = [
                {
                    "package": "com.example.app",
                    "permissions": ["p1", "p2", "p3", "p4", "p5", "p6"],
                    "total": 6,
                },
                {"package": "com.safe.app", "permissions": ["p1"], "total": 1},
            ]

            overpriv = auditor.find_overprivileged_packages(threshold=5)
            assert len(overpriv) == 1
            assert overpriv[0]["package"] == "com.example.app"


def test_dangerous_permissions_summary(mock_adb_manager):
    """Test getting dangerous permissions summary."""

    manager, _ = mock_adb_manager
    auditor = PrivacyAuditor(manager)

    with patch.object(manager, "_run_adb") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = "dangerous permission list\n"
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        summary = auditor.get_dangerous_permissions_summary()
        assert summary is not None
