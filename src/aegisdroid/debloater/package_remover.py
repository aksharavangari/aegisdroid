"""
Package Remover for AegisDroid

Provides safe package removal functionality with protected package lists
and OEM-specific rules. Never removes system packages blindly.
"""

import json
import logging
import re
import time
from pathlib import Path

_project_root = Path(__file__).resolve().parents[3]

from aegisdroid.device.adb_manager import AdbManager, AdbResult, DeviceInfo
from config.package_rules import PackageRulesManager
from config.protected_packages import ProtectedPackageManager

logger = logging.getLogger(__name__)


class PackageRemover:
    """
    Safe package remover for Android devices.

    Features:
    - Protected package list enforcement
    - OEM-specific package rules
    - System package detection and prevention of removal
    - Backup of removed packages
    - No root required for eligible packages
    """

    def __init__(
        self,
        adb_manager: AdbManager,
        protected_mgr: ProtectedPackageManager | None = None,
        rules_mgr: PackageRulesManager | None = None,
        state_manager=None,
    ):
        """
        Initialize the package remover.

        Args:
            adb_manager: An initialized AdbManager instance.
            protected_mgr: Optional ProtectedPackageManager instance.
        """
        self.adb = adb_manager
        self.protected_mgr = protected_mgr or ProtectedPackageManager()
        self.rules_mgr = rules_mgr or PackageRulesManager()
        self.state_manager = state_manager
        self._removed_packages: list[dict] = []
        self.backup_dir = Path(_project_root) / "backups" / "metadata"

    def is_system_package(
        self, package_name: str, device_info: DeviceInfo | None = None
    ) -> bool:
        """
        Check if a package is a system package.

        Args:
            package_name: The package name to check.

        Returns:
            True if the package is a system package, False otherwise.
        """
        return self.adb.is_system_package(
            package_name, device_info.serial if device_info else None
        )

    def is_package_eligible_for_removal(
        self, package_name: str, device_info: DeviceInfo
    ) -> bool:
        """
        Check if a package is eligible for removal.

        A package is eligible if:
        1. It's not in the protected package list
        2. It's not a system package (or is marked as removable)
        3. It passes OEM-specific rules

        Args:
            package_name: The package name to check.
            device_info: Device information for OEM rule matching.

        Returns:
            True if the package is eligible for removal.
        """
        if not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+", package_name or ""):
            return False
        # Check protected list first
        if self.protected_mgr.is_protected(package_name):
            logger.info(
                f"Package {package_name} is in protected list, skipping removal"
            )
            return False

        # Check if it's a system package
        if self.is_system_package(package_name, device_info):
            logger.warning(
                f"Package {package_name} is a system package, removal not recommended without root"
            )
            return False

        # Unknown and uncertain packages are never eligible. Only explicit
        # allowlist entries can reach the reversible disable operation.
        return self._check_oem_rules(package_name, device_info)

    def _check_oem_rules(self, package_name: str, device_info: DeviceInfo) -> bool:
        """
        Check OEM-specific package rules.

        Args:
            package_name: The package name to check.
            device_info: Device information for OEM rule matching.

        Returns:
            True if the package passes OEM rules.
        """
        if device_info is not None:
            rules = self.rules_mgr.get_oem_rules(
                device_info.manufacturer, device_info.model
            )
            if package_name in rules["keep"] or package_name in rules["uncertain"]:
                return False
            if package_name in rules["remove"]:
                return True
        return self._check_generic_rules(package_name)

    def _check_generic_rules(self, package_name: str) -> bool:
        """
        Check generic package classification rules.

        Args:
            package_name: The package name to check.

        Returns:
            True if the package is generally considered safe to remove.
        """
        rules = self.rules_mgr.get_generic_rules()
        if package_name in rules["keep"] or package_name in rules["uncertain"]:
            return False
        return package_name in rules["remove"]

    @staticmethod
    def _interactive_confirmation(package_name: str) -> bool:
        """Require the user to type the exact disable phrase; EOF cancels safely."""
        phrase = f"disable {package_name}"
        try:
            response = input(
                f"This will disable {package_name} for the current Android user. Type '{phrase}' to continue: "
            )
        except (EOFError, KeyboardInterrupt):
            return False
        return response.strip() == phrase

    def remove_package(
        self, package_name: str, device_info: DeviceInfo, backup: bool = True
    ) -> AdbResult:
        """
        Remove a package from the Android device.

        This compatibility method only performs reversible per-user disabling.
        The caller must pass through the interactive confirmation gate.

        Args:
            package_name: The package name to remove.
            device_info: Device information for OEM rule matching.
            backup: Whether to backup the package before removal.

        Returns:
            AdbResult with the operation status.

        Raises:
            AdbCommandError: If the removal command fails.
            ValueError: If the package is not eligible for disabling.
        """
        if not self.is_package_eligible_for_removal(package_name, device_info):
            raise ValueError(f"Package {package_name} is not eligible for disabling")

        if not self._interactive_confirmation(package_name):
            return AdbResult(
                False, "", "Cancelled by user; no device changes were made.", 1
            )

        # Recheck protections immediately before any state-changing ADB command.
        if self.protected_mgr.is_protected(package_name) or self.is_system_package(
            package_name, device_info
        ):
            raise ValueError(
                f"Package {package_name} became protected or system; refusing to disable it"
            )
        if not self._check_oem_rules(package_name, device_info):
            raise ValueError(
                f"Package {package_name} is no longer allowlisted for disabling"
            )

        # Backup if requested
        snapshot = None
        if backup:
            snapshot = self.backup_package(
                package_name, device_info.serial if device_info else None
            )
            if not snapshot.success:
                return AdbResult(
                    False,
                    "",
                    f"Could not record package metadata before disabling: {snapshot.error}",
                    snapshot.returncode,
                )

        # Use pm disable-user for safe disabling (reversible)
        # pm uninstall only works for user-installed packages
        args = ["-s", device_info.serial] if device_info and device_info.serial else []
        result = self.adb._run_adb(args + ["shell", "pm", "disable-user", package_name])

        if result.success:
            logger.info(f"Successfully disabled package: {package_name}")
            self._removed_packages.append(
                {
                    "package": package_name,
                    "action": "disabled",
                    "timestamp": time.time(),
                    "device_serial": device_info.serial if device_info else "",
                    "metadata_snapshot": bool(snapshot),
                    "restorable": True,
                }
            )
            state_manager = self.state_manager
            if state_manager is None:
                from aegisdroid.backup.state_manager import StateManager

                state_manager = StateManager()
                self.state_manager = state_manager
            state_manager.record_removal(
                package_name,
                action="disabled",
                device_serial=device_info.serial if device_info else "",
                details={
                    "operation": "pm disable-user",
                    "restorable": True,
                    "metadata_snapshot": bool(snapshot),
                    "metadata_snapshot_path": (
                        json.loads(snapshot.output).get("path") if snapshot else None
                    ),
                    "snapshot_type": "package_manager_metadata" if snapshot else None,
                    "app_data_backed_up": False,
                },
            )
        else:
            logger.error(f"Failed to disable package {package_name}: {result.error}")

        return result

    def backup_package(
        self, package_name: str, device_serial: str | None = None
    ) -> AdbResult:
        """
        Capture a package-manager metadata snapshot. This is not an APK or
        application-data backup and cannot restore the application.

        Args:
            package_name: The package name to backup.

        Returns:
            AdbResult with backup status.
        """
        # Get package info for backup
        args = ["-s", device_serial] if device_serial else []
        info_result = self.adb._run_adb(args + ["shell", "pm", "dump", package_name])
        if info_result.success:
            backup_data = {
                "package": package_name,
                "artifact_type": "package_manager_metadata_snapshot",
                "restorable": False,
                "app_data_included": False,
                "output": info_result.output,
                "timestamp": time.time(),
            }
            serial_slug = re.sub(r"[^A-Za-z0-9._-]", "_", device_serial or "default")
            package_slug = re.sub(r"[^A-Za-z0-9._-]", "_", package_name)
            target_dir = self.backup_dir / serial_slug
            target_dir.mkdir(parents=True, exist_ok=True)
            target = target_dir / f"{package_slug}-{time.time_ns()}.json"
            backup_data["path"] = str(target)
            try:
                target.write_text(json.dumps(backup_data, indent=2), encoding="utf-8")
            except OSError as exc:
                logger.error(
                    "Could not save metadata snapshot for %s: %s", package_name, exc
                )
                return AdbResult(
                    False, "", f"Could not save metadata snapshot: {exc}", -1
                )
            logger.info(f"Backed up package info for: {package_name}")
            return AdbResult(
                success=True,
                output=json.dumps(backup_data),
                error="",
                returncode=0,
            )
        else:
            logger.warning(f"Could not dump package info for backup: {package_name}")
            return AdbResult(
                success=False,
                output="",
                error="Failed to dump package information",
                returncode=-1,
            )

    def list_removed_packages(self) -> list[dict]:
        """List packages that have been removed/disabled during this session."""
        return self._removed_packages.copy()

    def get_safety_status(self, package_name: str, device_info: DeviceInfo) -> dict:
        """
        Get safety status for a package removal attempt.

        Args:
            package_name: The package name to check.
            device_info: Device information.

        Returns:
            Dict with safety classification and recommendations.
        """
        eligible = self.is_package_eligible_for_removal(package_name, device_info)
        is_protected = self.protected_mgr.is_protected(package_name)
        is_system = self.is_system_package(package_name, device_info)
        status = {
            "package": package_name,
            "is_protected": is_protected,
            "is_system": is_system,
            "eligible_for_removal": eligible,
            "recommendation": "eligible_for_reversible_disable_after_confirmation"
            if eligible
            else "do_not_disable",
        }

        if status["is_protected"]:
            status["reason"] = "Package is in the protected list"
        elif status["is_system"]:
            status["reason"] = "Package is a system/application component"
        elif not status["eligible_for_removal"]:
            status["reason"] = "Does not pass OEM or generic rules"
        else:
            status["reason"] = "Eligible for removal"

        return status
