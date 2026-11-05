"""Protected Package Manager for AegisDroid.

Manages the list of packages that are protected from removal.
These are typically system-critical applications that should never
be removed without explicit user confirmation.

The list is loaded from config/protected_packages.json.
"""

import json
from pathlib import Path

# Determine project root (directory containing this config module)
# config/protected_packages.py is at the project root, so parent is the project root
_PROJECT_ROOT = Path(__file__).parent.parent.resolve()

# Path to protected packages JSON file
PROTECTED_PACKAGES_PATH = _PROJECT_ROOT / "config" / "protected_packages.json"


class ProtectedPackageManager:
    """Manages protected package list for AegisDroid."""

    def __init__(self, protected_path: str = str(PROTECTED_PACKAGES_PATH)):
        """
        Initialize the protected package manager.

        Args:
            protected_path: Path to the protected packages JSON file.
        """
        self.protected_path = Path(protected_path)
        self._protected_set: set[str] = set()
        self.load_error: str | None = None
        self._load()

    def _load(self) -> None:
        """Load protected packages from the JSON configuration file."""
        if self.protected_path.exists():
            try:
                with open(self.protected_path, "r", encoding="utf-8") as f:
                    data = json.load(f)
                # Support both list format and dict format
                if isinstance(data, list):
                    if not all(isinstance(item, str) and item.strip() for item in data):
                        raise TypeError(
                            "protected package list must contain non-empty strings"
                        )
                    self._protected_set = {item.strip().lower() for item in data}
                elif isinstance(data, dict):
                    # Could have format {"packages": [...]} or similar
                    for value in data.values():
                        if isinstance(value, list):
                            if not all(
                                isinstance(item, str) and item.strip() for item in value
                            ):
                                raise TypeError(
                                    "protected package groups must contain non-empty strings"
                                )
                            self._protected_set.update(
                                item.strip().lower() for item in value
                            )
                        elif isinstance(value, str):
                            self._protected_set.add(value.strip().lower())
                        else:
                            raise TypeError("invalid protected package configuration")
                else:
                    raise TypeError(
                        "protected package configuration must be a list or object"
                    )
                # logger info skipped
            except (OSError, json.JSONDecodeError, TypeError) as exc:
                self._protected_set = set()
                self.load_error = str(exc)
        else:
            # Create default empty file
            self.protected_path.parent.mkdir(parents=True, exist_ok=True)
            with open(self.protected_path, "w", encoding="utf-8") as f:
                json.dump([], f, indent=2)
            self._protected_set = set()

    def is_protected(self, package_name: str) -> bool:
        """
        Check if a package is in the protected list.

        Args:
            package_name: The package name to check.

        Returns:
            True if the package is protected, False otherwise.
        """
        # Normalize package name (lowercase, strip)
        normalized = package_name.strip().lower()
        # A malformed protection list must never turn protection off.
        return self.load_error is not None or normalized in self._protected_set

    def add_package(self, package_name: str) -> None:
        """
        Add a package to the protected list.

        Args:
            package_name: The package name to protect.
        """
        normalized = package_name.strip().lower()
        self._protected_set.add(normalized)
        # Save to file
        self.protected_path.parent.mkdir(parents=True, exist_ok=True)
        with open(self.protected_path, "w", encoding="utf-8") as f:
            json.dump(sorted(self._protected_set), f, indent=2)

    def remove_package(self, package_name: str) -> None:
        """
        Remove a package from the protected list.

        Args:
            package_name: The package name to remove from protection.
        """
        normalized = package_name.strip().lower()
        self._protected_set.discard(normalized)
        self.protected_path.parent.mkdir(parents=True, exist_ok=True)
        with open(self.protected_path, "w", encoding="utf-8") as f:
            json.dump(sorted(self._protected_set), f, indent=2)

    def get_protected_packages(self) -> list[str]:
        """Get the full list of protected package names."""
        return sorted(self._protected_set)


# Convenience instance
_default_mgr = None


def get_protected_manager() -> ProtectedPackageManager:
    """Get the default protected package manager instance."""
    global _default_mgr
    if _default_mgr is None:
        _default_mgr = ProtectedPackageManager()
    return _default_mgr
