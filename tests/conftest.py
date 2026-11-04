"""Shared fixtures for AegisDroid tests."""

from unittest.mock import MagicMock, patch

import pytest

from aegisdroid.device.adb_manager import AdbManager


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
