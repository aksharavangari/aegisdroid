"""Load evidence-carrying, exact package identifier observations."""

import json
import re
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

PACKAGE_INTELLIGENCE_PATH = (
    Path(__file__).resolve().parent / "package_intelligence.json"
)
_PACKAGE_ID = re.compile(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+")
_SIGNATURE_PREFIX = re.compile(r"(?:[A-Za-z_][A-Za-z0-9_]*\.)+")


class PackageIntelligence:
    """Read a small local catalogue; never infers behavior for unknown packages."""

    def __init__(self, path: str | Path = PACKAGE_INTELLIGENCE_PATH):
        self.path = Path(path)
        self.load_error: str | None = None
        self._signals: dict[str, list[dict[str, Any]]] = {}
        self._sdk_signatures: list[dict[str, Any]] = []
        self._oem_packages: dict[str, set[str]] = {}
        self._load()

    def _load(self) -> None:
        try:
            data: Any = json.loads(self.path.read_text(encoding="utf-8"))
            if not isinstance(data, dict):
                raise TypeError("package intelligence root must be an object")
            if (
                type(data.get("schema_version")) is not int
                or data["schema_version"] != 1
            ):
                raise TypeError("package intelligence schema_version must be 1")
            signals = data.get("privacy_signals", [])
            if not isinstance(signals, list):
                raise TypeError("privacy_signals must be a list")
            for item in signals:
                if not isinstance(item, dict) or not all(
                    isinstance(item.get(key), str) and item[key].strip()
                    for key in (
                        "package",
                        "category",
                        "label",
                        "confidence",
                        "explanation",
                        "source_name",
                        "source_url",
                    )
                ):
                    raise TypeError("every privacy signal needs evidence metadata")
                if not _PACKAGE_ID.fullmatch(item["package"]):
                    raise TypeError(
                        "privacy signal package must be an Android package ID"
                    )
                if item["confidence"] not in {"low", "medium", "high"}:
                    raise TypeError("confidence must be low, medium, or high")
                self._validate_source_url(item["source_url"])
                self._validate_translations(item)
                if "classification" in item and item["classification"] not in {
                    "known_oem",
                    "potentially_unnecessary",
                }:
                    raise TypeError("privacy signal classification is not supported")
                self._signals.setdefault(item["package"], []).append(dict(item))
            signatures = data.get("sdk_signatures", [])
            if not isinstance(signatures, list):
                raise TypeError("sdk_signatures must be a list")
            for item in signatures:
                required = (
                    "signature_prefix",
                    "category",
                    "label",
                    "confidence",
                    "explanation",
                    "source_name",
                    "source_url",
                )
                if not isinstance(item, dict) or not all(
                    isinstance(item.get(key), str) and item[key].strip()
                    for key in required
                ):
                    raise TypeError("every SDK signature needs evidence metadata")
                if not _SIGNATURE_PREFIX.fullmatch(item["signature_prefix"]):
                    raise TypeError(
                        "SDK signature must be a dotted class-package prefix"
                    )
                if item["confidence"] not in {"low", "medium", "high"}:
                    raise TypeError("confidence must be low, medium, or high")
                self._validate_source_url(item["source_url"])
                self._validate_translations(item)
                self._sdk_signatures.append(dict(item))
            oem_packages = data.get("oem_packages", [])
            if not isinstance(oem_packages, list):
                raise TypeError("oem_packages must be a list")
            for item in oem_packages:
                if not isinstance(item, dict) or not isinstance(
                    item.get("package"), str
                ):
                    raise TypeError("OEM package entries need a package identifier")
                if not _PACKAGE_ID.fullmatch(item["package"]):
                    raise TypeError("OEM package must be an Android package ID")
                manufacturers = item.get("manufacturers", [item.get("manufacturer")])
                if not isinstance(manufacturers, list) or not all(
                    isinstance(manufacturer, str) and manufacturer
                    for manufacturer in manufacturers
                ):
                    raise TypeError("OEM package entries need manufacturer names")
                self._oem_packages.setdefault(item["package"], set()).update(
                    manufacturers
                )
        except (OSError, json.JSONDecodeError, TypeError) as error:
            self.load_error = str(error)
            self._signals.clear()
            self._sdk_signatures.clear()
            self._oem_packages.clear()

    @staticmethod
    def _validate_source_url(source_url: str) -> None:
        parsed = urlparse(source_url)
        if parsed.scheme != "https" or not parsed.hostname:
            raise TypeError("evidence source_url must be an HTTPS URL")

    @staticmethod
    def _validate_translations(item: dict[str, Any]) -> None:
        translations = item.get("translations")
        if not isinstance(translations, dict):
            raise TypeError("evidence entries must include localized explanations")
        for language in ("te", "hi"):
            localized = translations.get(language)
            if not isinstance(localized, dict) or any(
                not isinstance(localized.get(field), str)
                or not localized[field].strip()
                for field in ("label", "explanation")
            ):
                raise TypeError(
                    f"evidence translations require label and explanation for {language}"
                )

    def signals_for(self, package_name: str) -> list[dict[str, Any]]:
        """Return exact package-id matches; no substring or namespace threat claims."""
        return [dict(signal) for signal in self._signals.get(package_name, [])]

    def oem_for(self, package_name: str) -> set[str]:
        return set(self._oem_packages.get(package_name, set()))

    def signatures_in(self, dex_payload: bytes) -> list[dict[str, Any]]:
        """Match curated class-package byte strings found in a DEX payload."""
        matches = []
        for signature in self._sdk_signatures:
            marker = b"L" + signature["signature_prefix"].replace(".", "/").encode()
            if marker in dex_payload:
                matches.append(dict(signature))
        return matches
