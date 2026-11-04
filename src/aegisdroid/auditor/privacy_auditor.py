"""
Privacy Auditor for AegisDroid

Audits privacy-related permissions and settings for installed packages.
"""

import logging

from aegisdroid.device.adb_manager import AdbManager
from aegisdroid.scanner.package_scanner import PackageScanner

logger = logging.getLogger(__name__)


class PrivacyAuditor:
    """Audits privacy-related permissions and settings for Android packages."""

    def __init__(self, adb_manager: AdbManager):
        """
        Initialize the privacy auditor.

        Args:
            adb_manager: An initialized AdbManager instance.
        """
        self.adb = adb_manager

    def audit_package_permissions(self, package_name: str) -> dict | None:
        """
        Audit permissions for a specific package.

        Args:
            package_name: The package name to audit.

        Returns:
            Dict with permission audit results, or None if audit failed.
        """
        result = self.adb._run_adb(["shell", "pm", "permissions", package_name, "-d"])
        if not result.success:
            logger.error(
                f"Failed to audit permissions for {package_name}: {result.error}"
            )
            return None

        # Parse permission audit output
        permissions = []
        lines = result.output.splitlines()
        for line in lines:
            line = line.strip()
            if line and (
                "ProtectionLevel" in line or "android.permission" in line.lower()
            ):
                permissions.append(line)

        return {
            "package": package_name,
            "permissions": permissions,
            "total": len(permissions),
        }

    def audit_all_packages_privacy(self, include_system: bool = False) -> list[dict]:
        """
        Audit privacy for all installed packages.

        Args:
            include_system: Whether to include system packages in audit.

        Returns:
            List of dicts with privacy audit results per package.
        """
        scanner = PackageScanner(self.adb)
        packages = scanner.list_packages(include_system=include_system)
        results = []

        for pkg in packages:
            pkg_info = self.audit_package_permissions(pkg["package"])
            if pkg_info:
                results.append(pkg_info)

        return results

    def find_overprivileged_packages(self, threshold: int = 5) -> list[dict]:
        """
        Find packages with potentially overprivileged permissions.

        Args:
            threshold: Minimum number of permissions to flag.

        Returns:
            List of packages exceeding the permission threshold.
        """
        results = self.audit_all_packages_privacy(include_system=False)
        overprivileged = []

        for pkg_result in results:
            if pkg_result.get("total", 0) >= threshold:
                overprivileged.append(
                    {
                        "package": pkg_result["package"],
                        "permission_count": pkg_result["total"],
                        "permissions": pkg_result["permissions"][:threshold],
                    }
                )

        return overprivileged

    def get_dangerous_permissions_summary(self) -> dict:
        """
        Get summary of dangerous permissions across all packages.

        Returns:
            Dict with dangerous permission summary.
        """
        result = self.adb._run_adb(["shell", "pm", "list", "permissions", "-d", "-g"])
        if not result.success:
            return {"error": "Failed to list dangerous permissions"}

        return {"output": result.output, "raw": True}
