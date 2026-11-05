"""Read-only ADB audit of requested dangerous permission grant states."""

import logging
import re

from aegisdroid.device.adb_manager import AdbManager
from aegisdroid.scanner.package_scanner import PackageScanner

logger = logging.getLogger(__name__)
_PACKAGE_NAME = re.compile(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+")
_PERMISSION_NAME = re.compile(r"[A-Za-z0-9_.]+")
_GRANTED_LINE = re.compile(
    r"^(?P<permission>[A-Za-z0-9_.]+):\s*granted=(?P<granted>true|false)\b"
)


class PrivacyAuditor:
    """Audit requested Android dangerous permissions without changing grants."""

    def __init__(self, adb_manager: AdbManager):
        self.adb = adb_manager
        self._dangerous_permissions: dict[str | None, set[str]] = {}

    @staticmethod
    def parse_dangerous_permission_list(text: str) -> set[str]:
        """Extract permission identifiers from `pm list permissions -g -d` output."""
        return {
            match.group(1)
            for line in text.splitlines()
            if (match := re.match(r"\s*permission:([A-Za-z0-9_.]+)\s*$", line))
        }

    @staticmethod
    def parse_package_permission_dump(
        text: str, dangerous_permissions: set[str], user_id: int = 0
    ) -> tuple[set[str], dict[str, bool]] | None:
        """Read requested permissions and reported install/runtime grant states.

        A permission absent from a grant-state section is reported as unknown rather
        than inferred as denied. The dump format can vary across Android releases.
        """
        requested: set[str] = set()
        grants: dict[str, bool] = {}
        section = ""
        current_user: int | None = None
        found_requested_section = False
        for raw_line in text.splitlines():
            line = raw_line.strip()
            normalized = line.lower()
            user_match = re.fullmatch(r"user\s+(\d+):", normalized)
            if user_match:
                current_user = int(user_match.group(1))
                section = ""
                continue
            if normalized == "requested permissions:":
                section = "requested"
                found_requested_section = True
                continue
            if normalized in {"install permissions:", "runtime permissions:"}:
                section = "grant"
                continue
            if re.fullmatch(r"[a-z][a-z ]*:", normalized):
                section = ""
                continue
            if section == "requested":
                if _PERMISSION_NAME.fullmatch(line) and "." in line:
                    requested.add(line)
            elif section == "grant":
                match = _GRANTED_LINE.match(line)
                # Install grants are package-wide; runtime grants are scoped to a user.
                # Dumps that omit a User heading are treated as the default-user view.
                if match and (current_user in (None, user_id)):
                    grants[match.group("permission")] = match.group("granted") == "true"
        if not found_requested_section:
            return None
        relevant = requested.intersection(dangerous_permissions)
        return relevant, {name: grants[name] for name in relevant if name in grants}

    def _load_dangerous_permissions(self, device_serial: str | None) -> set[str] | None:
        if device_serial in self._dangerous_permissions:
            return self._dangerous_permissions[device_serial]
        args = ["-s", device_serial] if device_serial else []
        result = self.adb._run_adb(
            args + ["shell", "pm", "list", "permissions", "-g", "-d"]
        )
        if not result.success:
            logger.warning("Could not list dangerous permissions: %s", result.error)
            return None
        permissions = self.parse_dangerous_permission_list(result.output)
        if not permissions:
            logger.warning("ADB returned no parseable dangerous permission names")
            return None
        self._dangerous_permissions[device_serial] = permissions
        return permissions

    def audit_package_permissions(
        self,
        package_name: str,
        device_serial: str | None = None,
        user_id: int = 0,
    ) -> dict | None:
        """Return dangerous requested permissions and known grant states for a package."""
        if not _PACKAGE_NAME.fullmatch(package_name or ""):
            return None
        dangerous = self._load_dangerous_permissions(device_serial)
        if dangerous is None:
            return None
        args = ["-s", device_serial] if device_serial else []
        result = self.adb._run_adb(args + ["shell", "dumpsys", "package", package_name])
        if not result.success:
            logger.warning(
                "Could not read permission state for %s: %s", package_name, result.error
            )
            return None
        parsed = self.parse_package_permission_dump(result.output, dangerous, user_id)
        if parsed is None:
            logger.warning(
                "No requested-permissions section in dump for %s", package_name
            )
            return None
        requested, grants = parsed
        states = [
            {
                "name": permission,
                "status": (
                    "granted"
                    if grants.get(permission) is True
                    else "denied"
                    if grants.get(permission) is False
                    else "unknown"
                ),
            }
            for permission in sorted(requested)
        ]
        return {
            "package": package_name,
            "user_id": user_id,
            "audit_status": "complete",
            "permissions": [state["name"] for state in states],
            "permission_states": states,
            "granted_permissions": [
                state["name"] for state in states if state["status"] == "granted"
            ],
            "denied_permissions": [
                state["name"] for state in states if state["status"] == "denied"
            ],
            "unknown_permissions": [
                state["name"] for state in states if state["status"] == "unknown"
            ],
            "total": len(states),
        }

    def audit_all_packages_privacy(
        self, include_system: bool = False, device_serial: str | None = None
    ) -> list[dict]:
        """Audit packages, excluding system packages unless explicitly requested."""
        packages = PackageScanner(self.adb).list_packages(device=device_serial)
        if not include_system:
            packages = [package for package in packages if not package["is_system"]]
        results = []
        for package in packages:
            result = self.audit_package_permissions(package["package"], device_serial)
            if result is None:
                results.append(
                    {
                        "package": package["package"],
                        "user_id": 0,
                        "audit_status": "unavailable",
                        "permissions": [],
                        "permission_states": [],
                        "granted_permissions": [],
                        "denied_permissions": [],
                        "unknown_permissions": [],
                        "total": 0,
                    }
                )
            else:
                results.append(result)
        return results

    def find_overprivileged_packages(
        self, threshold: int = 5, device_serial: str | None = None
    ) -> list[dict]:
        """List apps with many granted dangerous permissions for human review."""
        if threshold < 1:
            raise ValueError("threshold must be at least 1")
        results = self.audit_all_packages_privacy(
            include_system=False, device_serial=device_serial
        )
        return [
            {
                "package": item["package"],
                "permission_count": len(item["granted_permissions"]),
                "permissions": item["granted_permissions"][:threshold],
            }
            for item in results
            if len(item["granted_permissions"]) >= threshold
        ]

    def get_dangerous_permissions_summary(
        self, device_serial: str | None = None
    ) -> dict:
        """Return dangerous permission identifiers, or an explicit error."""
        permissions = self._load_dangerous_permissions(device_serial)
        if permissions is None:
            return {
                "error": "Could not retrieve a parseable dangerous permission list",
                "permissions": [],
                "raw": False,
            }
        return {
            "permissions": sorted(permissions),
            "total": len(permissions),
            "raw": False,
        }
