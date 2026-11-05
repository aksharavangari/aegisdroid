"""
State Manager for AegisDroid

Manages the state of backups, removals, and restoration operations.
Handles persistent state across sessions using JSON configuration.
"""

import json
import logging
import re
from pathlib import Path
from typing import Any

from aegisdroid.device.adb_manager import AdbManager

logger = logging.getLogger(__name__)


class StateManager:
    """
    Manages application state, backup records, and restoration tracking.

    State is persisted to a JSON file for cross-session consistency.
    """

    def __init__(self, state_path: str | None = None):
        """
        Initialize the state manager.

        Args:
            state_path: Path to the state JSON file. Defaults to config/state.json.
        """
        if state_path is None:
            state_path = str(
                Path(__file__).resolve().parents[3] / "config" / "state.json"
            )
        self.state_path = Path(state_path)
        self.state: dict[str, Any] = {}
        self._load()

    def _load(self) -> None:
        """Load state from the JSON file."""
        if self.state_path.exists():
            try:
                with open(self.state_path, "r", encoding="utf-8") as f:
                    self.state = json.load(f)
                logger.info(f"Loaded state from {self.state_path}")
            except (OSError, json.JSONDecodeError) as e:
                logger.warning(f"Failed to load state file: {e}, starting fresh")
                self.state = {}
        else:
            self.state = {}
            # Ensure config directory exists
            self.state_path.parent.mkdir(parents=True, exist_ok=True)
            self._save()

    def _save(self) -> None:
        """Save state to the JSON file."""
        try:
            with open(self.state_path, "w", encoding="utf-8") as f:
                json.dump(self.state, f, indent=2, ensure_ascii=False)
            logger.info(f"Saved state to {self.state_path}")
        except OSError as e:
            logger.error(f"Failed to save state: {e}")

    def record_removal(
        self,
        package_name: str,
        action: str = "disabled",
        device_serial: str = "",
        details: dict[str, Any] | None = None,
    ) -> None:
        """
        Record a package removal or disposal action.

        Args:
            package_name: The package name that was acted upon.
            action: The action taken (e.g., "disabled", "removed", "backed_up").
            device_serial: The serial of the device the action was performed on.
        """
        key = f"{device_serial}:{package_name}" if device_serial else package_name
        if key not in self.state:
            self.state[key] = []

        entry = {
            "action": action,
            "package": package_name,
            "device_serial": device_serial,
            "timestamp": __import__("time").time(),
        }
        if details:
            entry["details"] = details
        self.state[key].append(entry)
        self._save()

    def record_backup(self, package_name: str, device_serial: str = "") -> None:
        """
        Record a package backup operation.

        Args:
            package_name: The package name that was backed up.
            device_serial: The serial of the device the backup was from.
        """
        self.record_removal(
            package_name,
            action="metadata_snapshot",
            device_serial=device_serial,
            details={"restorable": False, "app_data_included": False},
        )

    def can_restore(self, package_name: str, device_serial: str = "") -> bool:
        """
        Check if a package can be restored.

        Args:
            package_name: The package name to check.
            device_serial: The serial of the device.

        Returns:
            True if the package has a recorded removal that can be reversed.
        """
        key = f"{device_serial}:{package_name}" if device_serial else package_name
        entries = self.state.get(key, [])
        # Only a recorded disable can be reversed; metadata snapshots are not backups.
        for entry in entries:
            if entry.get("action") == "disabled" and not entry.get("undone", False):
                return True
        return False

    def get_removal_history(
        self, package_name: str, device_serial: str = ""
    ) -> list[dict]:
        """
        Get the removal history for a package.

        Args:
            package_name: The package name to check.
            device_serial: The serial of the device.

        Returns:
            List of removal/backup entries for the package.
        """
        key = f"{device_serial}:{package_name}" if device_serial else package_name
        return self.state.get(key, [])

    def undo_last_removal(
        self, package_name: str, device_serial: str = "", adb_manager=None
    ) -> bool:
        """
        Attempt to undo the last removal operation for a package.

        Re-enables a disabled package after exact interactive confirmation.

        Args:
            package_name: The package name to restore.
            device_serial: The serial of the device.

        Returns:
            True if the undo operation was attempted.
        """
        if not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+", package_name or ""):
            return False
        key = f"{device_serial}:{package_name}" if device_serial else package_name
        entries = self.state.get(key, [])

        target = next(
            (
                entry
                for entry in reversed(entries)
                if entry.get("action") == "disabled" and not entry.get("undone", False)
            ),
            None,
        )
        if target is None:
            return False
        phrase = f"enable {package_name}"
        try:
            approved = (
                input(
                    f"Re-enable {package_name} for Android user? Type '{phrase}' to continue: "
                ).strip()
                == phrase
            )
        except (EOFError, KeyboardInterrupt):
            approved = False
        if not approved:
            return False

        if adb_manager is None:
            adb_manager = AdbManager()
        args = ["-s", device_serial] if device_serial else []
        result = adb_manager._run_adb(args + ["shell", "pm", "enable", package_name])
        if not result.success:
            logger.error("Failed to re-enable %s: %s", package_name, result.error)
            return False
        target["undone"] = True
        self.record_removal(
            package_name,
            action="enabled",
            device_serial=device_serial,
            details={"operation": "pm enable", "reverses": "disabled"},
        )
        return True
