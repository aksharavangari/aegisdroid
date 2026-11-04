"""Package Rules Manager for AegisDroid.

Manages OEM-specific and generic package classification rules.
Rules determine which packages are safe to remove, which should be kept,
and which are uncertain and require manual review.

Rules are loaded from config/package_rules.json, organized by manufacturer
and by generic categories.
"""

import json
import logging
from pathlib import Path
from typing import Any

# Determine the project root (directory containing this config module)
# config/package_rules.py is at the project root, so parent is the project root
_PROJECT_ROOT = Path(__file__).resolve().parent.parent

# Path to package rules JSON file
PACKAGE_RULES_PATH = _PROJECT_ROOT / "config" / "package_rules.json"


class PackageRulesManager:
    """Manages package classification rules for AegisDroid."""

    def __init__(self, rules_path: str = str(PACKAGE_RULES_PATH)):
        """
        Initialize the package rules manager.

        Args:
            rules_path: Path to the package rules JSON file.
        """
        self.rules_path = Path(rules_path)
        self._rules: dict[str, Any] = {}
        self.load_error: str | None = None
        self._load()

    @staticmethod
    def _empty_bucket() -> dict[str, list[str]]:
        return {name: [] for name in ("remove", "keep", "uncertain")}

    @classmethod
    def _bucket(cls, raw: Any) -> dict[str, list[str]]:
        """Normalize a rule bucket; malformed buckets fail closed as empty."""
        if not isinstance(raw, dict):
            return cls._empty_bucket()
        if isinstance(raw.get("packages"), dict):
            raw = raw["packages"]
        normalized = cls._empty_bucket()
        for name in normalized:
            values = raw.get(name, [])
            if isinstance(values, list) and all(
                isinstance(item, str) for item in values
            ):
                normalized[name] = list(
                    dict.fromkeys(item.strip() for item in values if item.strip())
                )
        return normalized

    def _load(self) -> None:
        """Load package rules from the JSON configuration file."""
        if not self.rules_path.exists():
            self._rules = {}
            return
        try:
            with self.rules_path.open("r", encoding="utf-8") as stream:
                loaded = json.load(stream)
            if not isinstance(loaded, dict):
                raise TypeError("rules root must be a JSON object")
            self._rules = loaded
        except (json.JSONDecodeError, OSError, TypeError) as exc:
            self.load_error = str(exc)
            self._rules = {}
            logging.getLogger(__name__).warning(
                "Ignoring invalid package rules at %s: %s", self.rules_path, exc
            )

    def get_oem_rules(self, manufacturer: str, model: str) -> dict[str, list[str]]:
        """
        Get OEM-specific package rules for a device.

        Args:
            manufacturer: The device manufacturer (e.g., samsung, xiaomi).
            model: The device model (e.g., Galaxy S23, Redmi Note).

        Returns:
            List of rule dicts for the specified OEM. Returns empty list
            if no OEM rules match.
        """
        manufacturer_key = (manufacturer or "").lower().strip()
        model_key = (model or "").lower().strip()
        oem_root = self._rules.get("oem")
        if not isinstance(oem_root, dict):
            # Read the previously documented manufacturer-at-root layout.
            oem_root = {
                key: value for key, value in self._rules.items() if key != "generic"
            }
        raw = oem_root.get(manufacturer_key)
        if raw is None and oem_root is not self._rules:
            raw = self._rules.get(manufacturer_key, {})
        if raw is None:
            raw = {}
        if not isinstance(raw, dict):
            return self._empty_bucket()

        result = self._empty_bucket()
        if any(name in raw for name in result):
            return self._bucket(raw)
        # New schema: oem -> manufacturer -> default / models.
        default = raw.get("default")
        if default is not None:
            self._merge(result, self._bucket(default))
        models = raw.get("models")
        if not isinstance(models, dict):
            # Legacy schema: manufacturer -> model -> packages/rule bucket.
            models = {key: value for key, value in raw.items() if key != "default"}
        for model_name, bucket in models.items():
            key = str(model_name).lower().strip()
            if key == model_key or (
                key and model_key and (key in model_key or model_key in key)
            ):
                self._merge(result, self._bucket(bucket))
        return result

    def get_generic_rules(self) -> dict[str, list[str]]:
        """
        Get generic package classification rules.

        Returns:
            List of dicts with 'remove', 'keep', 'uncertain' package name lists.
        """
        return self._bucket(self._rules.get("generic", {}))

    @staticmethod
    def _merge(target: dict[str, list[str]], source: dict[str, list[str]]) -> None:
        for key, packages in target.items():
            target[key] = list(dict.fromkeys(packages + source[key]))

    def add_oem_rule(
        self, manufacturer: str, model: str, rule_type: str, packages: list[str]
    ) -> None:
        """
        Add an OEM-specific rule.

        Args:
            manufacturer: The device manufacturer.
            model: The device model.
            rule_type: One of "remove", "keep", "uncertain".
            packages: List of package names.
        """
        manufacturer_lower = manufacturer.lower().strip()
        model_lower = model.lower().strip()

        self._validate_rule_type(rule_type)
        oem = self._rules.setdefault("oem", {})
        manufacturer_rules = oem.setdefault(manufacturer_lower, {}).setdefault(
            "models", {}
        )
        bucket = manufacturer_rules.setdefault(model_lower, self._empty_bucket())
        bucket[rule_type] = list(dict.fromkeys(bucket[rule_type] + packages))
        self._save()

    def add_generic_rule(self, rule_type: str, packages: list[str]) -> None:
        """
        Add a generic package rule.

        Args:
            rule_type: One of "remove", "keep", "uncertain".
            packages: List of package names.
        """
        self._validate_rule_type(rule_type)
        generic = self._rules.setdefault("generic", self._empty_bucket())
        generic[rule_type] = list(dict.fromkeys(generic[rule_type] + packages))
        self._save()

    @staticmethod
    def _validate_rule_type(rule_type: str) -> None:
        if rule_type not in {"remove", "keep", "uncertain"}:
            raise ValueError("rule_type must be remove, keep, or uncertain")

    def _save(self) -> None:
        """Save rules to the JSON configuration file."""
        self.rules_path.parent.mkdir(parents=True, exist_ok=True)
        with open(self.rules_path, "w", encoding="utf-8") as f:
            json.dump(self._rules, f, indent=2, ensure_ascii=False)


# Convenience instance
_default_rules_mgr = None


def get_package_rules_manager() -> PackageRulesManager:
    """Get the default package rules manager instance."""
    global _default_rules_mgr
    if _default_rules_mgr is None:
        _default_rules_mgr = PackageRulesManager()
    return _default_rules_mgr
