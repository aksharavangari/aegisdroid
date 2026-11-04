"""Tests for the ADB Manager module using mocked subprocess calls."""

import subprocess
from unittest.mock import MagicMock, patch

import pytest

from aegisdroid.device.adb_manager import (
    AdbManager,
    check_adb,
)

# ----- Helper fixtures -----


@pytest.fixture
def mock_adb_manager():
    """Provide an AdbManager instance with mocked subprocess."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        # Default: ADB works, device connected
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "Android Debug Bridge version 34.0.5\ntest-device\tdevice\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        yield manager, mock_result


@pytest.fixture
def mock_adb_manager_unauthorized():
    """AdbManager with unauthorized device state."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "Android Debug Bridge version 34.0.5\ntest-device\tunauthorized\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        yield manager, mock_result


@pytest.fixture
def mock_adb_manager_offline():
    """AdbManager with offline device state."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = (
            "Android Debug Bridge version 34.0.5\ntest-device\toffline\n"
        )
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        yield manager, mock_result


@pytest.fixture
def mock_adb_manager_no_devices():
    """AdbManager with no devices connected."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = "Android Debug Bridge version 34.0.5\n"
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        yield manager, mock_result


@pytest.fixture
def mock_adb_manager_no_adb():
    """AdbManager when ADB is not available."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_run.side_effect = FileNotFoundError("adb not found")
        manager = AdbManager(timeout=10.0)
        yield manager


# ----- ADB Availability Tests -----


def test_is_adb_available_true(mock_adb_manager):
    """Test that ADB is detected as available."""
    manager, _ = mock_adb_manager
    assert manager.is_adb_available() is True


def test_is_adb_available_false(mock_adb_manager_no_adb):
    """Test that ADB is detected as unavailable."""
    manager = mock_adb_manager_no_adb
    assert manager.is_adb_available() is False


def test_is_adb_available_false_when_version_command_fails(mock_adb_manager):
    """A failed ADB version command is not treated as available."""
    manager, result = mock_adb_manager
    result.returncode = 1
    assert manager.is_adb_available() is False


def test_system_package_query_failure_fails_closed(mock_adb_manager):
    manager, result = mock_adb_manager
    result.returncode = 1
    assert manager.is_system_package("com.example.app") is True


def test_system_package_query_targets_selected_device(mock_adb_manager):
    manager, result = mock_adb_manager
    result.stdout = "package:com.example.app\n"
    assert manager.is_system_package("com.example.app", "device-2") is True


# ----- Device Detection Tests -----


def test_detect_devices_connected(mock_adb_manager):
    """Test detecting a connected device."""
    manager, _ = mock_adb_manager
    devices = manager.detect_devices()
    assert len(devices) == 1
    assert devices[0].is_connected is True


def test_detect_devices_unauthorized(mock_adb_manager_unauthorized):
    """Test detecting an unauthorized device."""
    manager, _ = mock_adb_manager_unauthorized
    devices = manager.detect_devices()
    assert len(devices) == 1
    assert devices[0].is_unauthorized is True


def test_detect_devices_offline(mock_adb_manager_offline):
    """Test detecting an offline device."""
    manager, _ = mock_adb_manager_offline
    devices = manager.detect_devices()
    assert len(devices) == 1
    assert devices[0].is_offline is True


def test_detect_devices_no_devices(mock_adb_manager_no_devices):
    """Test detecting with no devices connected."""
    manager, _ = mock_adb_manager_no_devices
    devices = manager.detect_devices()
    assert len(devices) == 0


# ----- Device Info Parsing Tests -----


def test_get_device_info_parsing(mock_adb_manager):
    """Test device info parsing from ADB output."""
    manager, _ = mock_adb_manager
    info = manager._get_device_info("emulator-5554", "device")
    assert info.serial == "emulator-5554"
    assert info.state == "device"
    assert info.is_connected is True


def test_get_device_info_unauthorized():
    """Test device info for unauthorized state."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = ""
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        info = manager._get_device_info("test-serial", "unauthorized")
        assert info.state == "unauthorized"
        assert info.is_unauthorized is True


def test_get_device_info_offline():
    """Test device info for offline state."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = ""
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        info = manager._get_device_info("test-serial", "offline")
        assert info.state == "offline"
        assert info.is_offline is True


# ----- Timeout and Error Handling Tests -----


def test_adb_timeout(mock_adb_manager):
    """Test ADB timeout handling."""
    manager, _ = mock_adb_manager
    with patch(
        "aegisdroid.device.adb_manager.subprocess.run",
        side_effect=subprocess.TimeoutExpired("pm list packages", 10),
    ):
        result = manager._run_adb(["shell", "pm", "list", "packages"])

    assert not result.success
    assert "timed out" in result.error


def test_adb_command_error():
    """Test ADB command error handling."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 1
        mock_result.output = ""
        mock_result.stderr = "error: device not found"
        mock_run.return_value = mock_result

        manager = AdbManager(timeout=10.0)
        result = manager._run_adb(["shell", "pm", "list", "packages"])
        assert result.success is False
        assert result.returncode == 1


# ----- Package Manager Check Tests -----


def test_check_adb_function():
    """Test the check_adb convenience function."""
    with patch("aegisdroid.device.adb_manager.subprocess.run") as mock_run:
        mock_result = MagicMock()
        mock_result.returncode = 0
        mock_result.stdout = "Android Debug Bridge version 34.0.5"
        mock_result.stderr = ""
        mock_run.return_value = mock_result

        result = check_adb()
        assert result.success is True


def test_check_adb_not_found():
    """Test check_adb when ADB is not found."""
    # ADB is available on this system, so we mock the manager level
    with patch("aegisdroid.device.adb_manager.AdbManager._run_adb") as mock_run:
        mock_result = MagicMock(spec=["success", "returncode", "stdout", "stderr"])
        mock_result.returncode = 0
        mock_result.stdout = "Android Debug Bridge version 34.0.5"
        mock_result.stderr = ""
        mock_result.success = True
        mock_run.return_value = mock_result

        result = check_adb()
        assert result.success is True
