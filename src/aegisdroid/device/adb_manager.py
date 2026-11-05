"""
ADB Manager for AegisDroid

Provides ADB functionality:
- Check if ADB is installed
- Detect connected Android devices
- Handle device states: device, unauthorized, offline
- Retrieve manufacturer, model, Android version, SDK version
- Safe subprocess usage (never shell=True)
- Error handling for missing ADB, command failures, timeouts
"""

import logging
import subprocess
import time
from dataclasses import dataclass

logger = logging.getLogger(__name__)


@dataclass
class DeviceInfo:
    """Information about an Android device."""

    serial: str
    state: str  # "device", "unauthorized", "offline", etc.
    manufacturer: str
    model: str
    android_version: str
    sdk_version: int
    sdk_int: int
    product: str = ""
    device_name: str = ""

    @property
    def is_connected(self) -> bool:
        return self.state == "device"

    @property
    def is_unauthorized(self) -> bool:
        return self.state == "unauthorized"

    @property
    def is_offline(self) -> bool:
        return self.state == "offline"

    def __str__(self) -> str:
        return f"Device({self.serial}): {self.manufacturer} {self.model} Android {self.android_version} ({self.sdk_int})"


@dataclass
class AdbResult:
    """Result of an ADB command execution."""

    success: bool
    output: str
    error: str
    returncode: int


class AdbManager:
    """Manages ADB operations for detecting and interacting with Android devices."""

    def __init__(self, adb_path: str | None = None, timeout: float = 10.0):
        """
        Initialize the ADB manager.

        Args:
            adb_path: Path to the adb binary. If None, will search in PATH.
            timeout: Timeout in seconds for ADB commands.
        """
        self.adb_path = adb_path or self._find_adb()
        self.timeout = timeout

    def _find_adb(self) -> str:
        """Find the adb binary in the system PATH."""
        import shutil

        adb = shutil.which("adb")
        if adb is None:
            raise AdbNotFoundError(
                "ADB not found in PATH. Please install Android SDK platform-tools."
            )
        return adb

    def is_adb_available(self) -> bool:
        """Check if ADB is installed and accessible."""
        try:
            return self._run_adb(["version"]).success
        except AdbNotFoundError:
            return False

    def _run_adb(self, args: list[str], timeout: float | None = None) -> AdbResult:
        """
        Run an ADB command safely without shell=True.

        Args:
            args: ADB command arguments list.
            timeout: Timeout in seconds.

        Returns:
            AdbResult with success status, output, error, and return code.

        Raises:
            AdbCommandError: If the command fails.
        """
        cmd = [self.adb_path] + args
        try:
            result = subprocess.run(
                cmd,
                capture_output=True,
                text=True,
                timeout=(timeout or self.timeout),
                check=False,
            )
            return AdbResult(
                success=result.returncode == 0,
                output=result.stdout.strip(),
                error=result.stderr.strip(),
                returncode=result.returncode,
            )
        except subprocess.TimeoutExpired:
            logger.error(f"ADB command timed out: {args}")
            return AdbResult(
                success=False,
                output="",
                error=f"Command timed out after {(timeout or self.timeout)} seconds",
                returncode=-1,
            )
        except FileNotFoundError:
            logger.error(f"ADB binary not found: {self.adb_path}")
            raise AdbNotFoundError(f"ADB binary not found: {self.adb_path}")
        except OSError as e:
            logger.error(f"ADB command error: {e}")
            return AdbResult(
                success=False,
                output="",
                error=str(e),
                returncode=-1,
            )

    def detect_devices(self) -> list[DeviceInfo]:
        """
        Detect connected Android devices.

        Returns:
            List of DeviceInfo objects for each detected device.

        Raises:
            AdbNotFoundError: If ADB is not available.
        """
        if not self.is_adb_available():
            raise AdbNotFoundError("ADB is not available.")

        result = self._run_adb(["devices"])
        if not result.success:
            raise AdbCommandError(f"Failed to list devices: {result.error}")

        devices = []
        lines = result.output.splitlines()
        # Skip header line "List of devices"
        for line in lines[1:]:
            line = line.strip()
            if not line:
                continue
            parts = line.split("\t")
            if len(parts) >= 2:
                serial = parts[0]
                state = parts[1]
                try:
                    info = self._get_device_info(serial, state)
                    devices.append(info)
                except AdbNotFoundError as e:
                    logger.warning(f"Failed to get info for device {serial}: {e}")
                    # Add device with known state
                    devices.append(
                        DeviceInfo(
                            serial=serial,
                            state=state,
                            manufacturer="Unknown",
                            model="Unknown",
                            android_version="Unknown",
                            sdk_version=0,
                            sdk_int=0,
                        )
                    )

        return devices

    def _get_device_info(self, serial: str, state: str) -> DeviceInfo:
        """Get detailed information about a specific device."""
        if state != "device":
            return DeviceInfo(
                serial=serial,
                state=state,
                manufacturer="Unknown",
                model="Unknown",
                android_version="Unknown",
                sdk_version=0,
                sdk_int=0,
            )

        # Get manufacturer
        manuf_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.product.manufacturer"]
        )
        manufacturer = (
            manuf_result.output.strip() if manuf_result.success else "Unknown"
        )

        # Get model
        model_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.product.model"]
        )
        model = model_result.output.strip() if model_result.success else "Unknown"

        # Get Android version
        version_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.build.version.release"]
        )
        android_version = (
            version_result.output.strip() if version_result.success else "Unknown"
        )

        # Get SDK version
        sdk_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.build.version.sdk"]
        )
        sdk_version = (
            int(sdk_result.output.strip())
            if sdk_result.success and sdk_result.output.strip().isdigit()
            else 0
        )

        # Get SDK Int
        sdk_int_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.build.version.sdk"]
        )
        sdk_int = (
            int(sdk_int_result.output.strip())
            if sdk_int_result.success and sdk_int_result.output.strip().isdigit()
            else 0
        )

        # Get product
        product_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.product.name"]
        )
        product = product_result.output.strip() if product_result.success else ""

        # Get device name
        device_result = self._run_adb(
            ["-s", serial, "shell", "getprop", "ro.product.device"]
        )
        device_name = device_result.output.strip() if device_result.success else ""

        return DeviceInfo(
            serial=serial,
            state=state,
            manufacturer=manufacturer,
            model=model,
            android_version=android_version,
            sdk_version=sdk_version,
            sdk_int=sdk_int,
            product=product,
            device_name=device_name,
        )

    def get_current_device(self) -> DeviceInfo | None:
        """
        Get information about the current/default device.

        Returns:
            DeviceInfo for the current device, or None if no device is connected.
        """
        result = self._run_adb(["devices"])
        if not result.success or not result.output.strip():
            return None

        lines = result.output.splitlines()
        for line in lines[1:]:
            line = line.strip()
            if not line:
                continue
            parts = line.split("\t")
            if len(parts) >= 2 and parts[1] == "device":
                serial = parts[0]
                return self._get_device_info(serial, "device")

        return None

    def is_system_package(
        self, package_name: str, device_serial: str | None = None
    ) -> bool:
        """
        Check if a package is a system package.

        Args:
            package_name: The package name to check.

        Returns:
            True if the package is a system package, False otherwise.
        """
        args = ["-s", device_serial] if device_serial else []
        result = self._run_adb(
            args + ["shell", "pm", "list", "packages", "-s", package_name]
        )
        if not result.success:
            # A failed query cannot establish that a package is a user app.
            logger.warning(
                "Could not verify system status for %s; treating it as protected",
                package_name,
            )
            return True
        return any(
            line.strip() == f"package:{package_name}"
            for line in result.output.splitlines()
        )

    def wait_for_device(self, timeout: float | None = None) -> bool:
        """
        Wait for a device to be connected and authorized.

        Args:
            timeout: Maximum time to wait in seconds.

        Returns:
            True if device became available, False if timeout.
        """
        timeout = timeout or self.timeout
        start = time.time()
        while time.time() - start < timeout:
            try:
                devices = self.detect_devices()
                if devices and devices[0].is_connected:
                    return True
            except (AdbNotFoundError, AdbCommandError):
                pass
            time.sleep(0.5)
        return False

    def authorize_device(self) -> bool:
        """
        Try to authorize an unauthorized device.

        Returns:
            True if authorization successful or device was already authorized.
        """
        result = self._run_adb(["authorize"])
        if result.success:
            return True
        # Check if device is listed as unauthorized
        devices = self.detect_devices()
        for dev in devices:
            if dev.is_unauthorized:
                # Try to re-authorize
                auth_result = self._run_adb(
                    [
                        "-s",
                        dev.serial,
                        "shell",
                        "settings",
                        "put",
                        "secure",
                        "user_setup_complete",
                        "1",
                    ]
                )
                return auth_result.success
        return False


class AdbNotFoundError(Exception):
    """Raised when ADB is not found in the system."""


class AdbCommandError(Exception):
    """Raised when an ADB command fails."""

    def __init__(self, message: str):
        super().__init__(message)
        self.message = message


# Convenience function for quick ADB checks
def check_adb(timeout: float = 10.0) -> AdbResult:
    """
    Quick check ADB availability and basic status.

    Args:
        timeout: Timeout in seconds.

    Returns:
        AdbResult with availability status.
    """
    manager = AdbManager(timeout=timeout)
    return manager._run_adb(["version"])
