"""Tests for the Package Scanner module using mocked ADB calls."""

from unittest.mock import MagicMock, patch

from aegisdroid.scanner.package_scanner import PackageScanner


def test_list_packages():
    """Test listing packages with mocked ADB."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = "package:com.android.settings\npackage:com.android.systemui\npackage:com.example.app\n"
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        scanner = PackageScanner(manager)

        packages = scanner.list_packages(include_system=False)
        assert len(packages) == 3
        assert any("com.android.settings" in p["package"] for p in packages)


def test_list_system_packages():
    """Test listing system packages."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "package:com.android.settings\npackage:com.android.systemui\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        scanner = PackageScanner(manager)

        packages = scanner.list_packages(include_system=True)
        assert len(packages) == 2


def test_is_system_package_true():
    """Test identifying a system package."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = "package:com.android.settings\n"
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        scanner = PackageScanner(manager)

        is_system = scanner.is_system_package("com.android.settings")
        assert is_system is True


def test_is_system_package_false():
    """Test identifying a user package as not system."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = ""
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        scanner = PackageScanner(manager)

        # When output is empty, package is not found as system
        is_system = scanner.is_system_package("com.example.user.app")
        assert is_system is False


def test_get_package_info():
    """Test getting package info."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "package:com.example.app\n"
            "versionName=1.0\n"
            "versionCode=1\n"
            "flags=0x85200010\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        scanner = PackageScanner(manager)

        info = scanner.get_package_info("com.example.app")
        assert info is not None
        assert info.get("versionName") == "1.0"
        assert info.get("versionCode") == 1


def test_filter_user_packages():
    """Test filtering user packages."""
    from aegisdroid.device.adb_manager import AdbManager

    with patch("aegisdroid.device.adb_manager.subprocess.run"):
        # Mock list_packages
        mock_packages = [
            {"package": "com.android.settings"},
            {"package": "com.example.app"},
        ]
        with (
            patch.object(PackageScanner, "list_packages", return_value=mock_packages),
            patch.object(PackageScanner, "get_package_info") as mock_get_info,
        ):
            mock_get_info.side_effect = [
                {"flags": "0x85200010"},  # system-like flags
                {"flags": "0x00000000"},  # user flags
            ]

            user_pkgs = PackageScanner(AdbManager(timeout=10.0)).filter_user_packages(
                mock_packages
            )
            # At least one should be filtered as user package
            assert len(user_pkgs) > 0
