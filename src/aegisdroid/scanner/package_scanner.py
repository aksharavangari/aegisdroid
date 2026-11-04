"""Installed package discovery and conservative OEM classification via ADB."""

import json
import logging
import re
from pathlib import Path

from aegisdroid.device.adb_manager import AdbManager, DeviceInfo
from config.package_rules import PackageRulesManager, get_package_rules_manager

logger = logging.getLogger(__name__)

ESSENTIAL_PACKAGES = {
    "android",
    "com.android.settings",
    "com.android.systemui",
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
    "com.android.phone",
    "com.android.providers.settings",
    "com.android.providers.media",
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
}
OEM_RULES = {
    "samsung": {
        "com.samsung.android.bixby.agent",
        "com.samsung.android.game.gamehome",
        "com.samsung.android.app.spage",
    },
    "xiaomi": {"com.miui.analytics", "com.miui.msa.global", "com.miui.cleanmaster"},
    "redmi": {"com.miui.analytics", "com.miui.msa.global", "com.miui.cleanmaster"},
    "poco": {"com.miui.analytics", "com.miui.msa.global", "com.miui.cleanmaster"},
    "oneplus": {"com.oneplus.opbugreportlite", "com.oneplus.membership"},
    "google": {"com.google.android.apps.tips"},
    "pixel": {"com.google.android.apps.tips"},
    "motorola": {"com.motorola.genie"},
    "vivo": {"com.vivo.easyshare"},
    "iqoo": {"com.vivo.easyshare"},
    "oppo": {"com.coloros.video"},
    "realme": {"com.coloros.video"},
}
OEM_ALIASES = {
    "samsung": ("samsung",),
    "xiaomi": ("xiaomi",),
    "redmi": ("redmi",),
    "poco": ("poco",),
    "oneplus": ("oneplus",),
    "google": ("google", "pixel"),
    "motorola": ("motorola",),
    "vivo": ("vivo",),
    "iqoo": ("iqoo",),
    "oppo": ("oppo",),
    "realme": ("realme",),
}


class PackageScanError(RuntimeError):
    """Raised when an ADB package scan cannot safely proceed."""


class PackageScanner:
    """Scans installed packages and attaches metadata and a cautious category."""

    def __init__(
        self, adb_manager: AdbManager, rules_mgr: PackageRulesManager | None = None
    ):
        self.adb = adb_manager
        self.rules_mgr = rules_mgr or get_package_rules_manager()

    def _package_set(self, args: list[str]) -> set[str]:
        result = self.adb._run_adb(args)
        if not result.success:
            message = result.error or "ADB package query failed"
            lowered = message.lower()
            if "unauthorized" in lowered:
                raise PackageScanError(
                    "Device is unauthorized; unlock it and accept the USB debugging prompt."
                )
            if "offline" in lowered:
                raise PackageScanError(
                    "Device is offline; reconnect it and check adb devices."
                )
            if "device not found" in lowered or "no devices" in lowered:
                raise PackageScanError("No authorized Android device is connected.")
            raise PackageScanError(message)
        return {
            m.group(1)
            for line in result.output.splitlines()
            if (m := re.match(r"\s*package:([^\s]+)", line))
        }

    def list_packages(
        self, include_system: bool = False, device: str | None = None
    ) -> list[dict]:
        """List app packages. By default list all installed apps; false retains legacy expectations."""
        # `pm list packages` includes all apps. Query the two explicit subsets to establish
        # system status accurately, while retaining the historical include_system behavior.
        prefix = ["-s", device] if device else []
        all_packages = self._package_set(prefix + ["shell", "pm", "list", "packages"])
        system_packages = self._package_set(
            prefix + ["shell", "pm", "list", "packages", "-s"]
        )
        if include_system:
            selected = system_packages
        else:
            selected = all_packages
        return [
            {
                "name": p,
                "package": p,
                "is_system": p in system_packages,
                "install_type": "system" if p in system_packages else "user",
            }
            for p in sorted(selected)
        ]

    def get_package_info(
        self, package_name: str, device: str | None = None
    ) -> dict | None:
        prefix = ["-s", device] if device else []
        result = self.adb._run_adb(prefix + ["shell", "pm", "dump", package_name])
        if not result.success:
            logger.debug(
                "Could not read metadata for %s: %s", package_name, result.error
            )
            return None
        info: dict = {"package": package_name}
        for line in result.output.splitlines():
            line = line.strip()
            for key in (
                "versionName",
                "versionCode",
                "flags",
                "sharedUserId",
                "installerPackageName",
            ):
                match = re.match(rf"{key}=(.*)", line)
                if match:
                    value = match.group(1).strip()
                    if key == "versionCode":
                        try:
                            value = int(value.split()[0])
                        except (ValueError, IndexError):
                            pass
                    info[key] = value
        return info

    def is_system_package(self, package_name: str) -> bool:
        return package_name in self._package_set(
            ["shell", "pm", "list", "packages", "-s", package_name]
        )

    def get_all_package_names(self) -> list[str]:
        return [p["package"] for p in self.list_packages()]

    def filter_user_packages(self, packages: list[dict]) -> list[dict]:
        return [p for p in packages if not p.get("is_system", False)]

    @staticmethod
    def classify(package: dict, manufacturer: str = "Unknown") -> str:
        name = package.get("package", "")
        if name in ESSENTIAL_PACKAGES:
            return "essential_system"
        if not package.get("is_system", False):
            return "user_installed"
        manufacturer_key = (manufacturer or "").lower()
        aliases = next(
            (values for key, values in OEM_ALIASES.items() if key in manufacturer_key),
            (),
        )
        if any(name in OEM_RULES.get(alias, set()) for alias in aliases):
            return "potentially_unnecessary"
        # OEM namespace is a useful attribution signal, not evidence that removal is safe.
        oem_prefixes = (
            "com.samsung.",
            "com.miui.",
            "com.xiaomi.",
            "com.oneplus.",
            "com.google.",
            "com.motorola.",
            "com.vivo.",
            "com.iqoo.",
            "com.oppo.",
            "com.coloros.",
            "com.realme.",
        )
        if name.startswith(oem_prefixes):
            return "known_oem"
        return "unknown"

    def classify_with_rules(
        self, package: dict, manufacturer: str = "Unknown", model: str = ""
    ) -> str:
        """Apply explicit local OEM rules before conservative built-in attribution.

        A configured ``remove`` entry is only a review candidate, never a safe-to-remove
        decision. Unknown and uncertain packages remain unknown/protected by the remover.
        """
        name = package.get("package", "")
        if name in ESSENTIAL_PACKAGES:
            return "essential_system"

        manufacturer_key = (manufacturer or "").strip().lower()
        model_key = (model or "").strip().lower()
        # OEM product names can differ from Build.MANUFACTURER (for example Redmi/POCO
        # devices reported as Xiaomi, or Pixel devices reported as Google).
        aliases = {manufacturer_key}
        for brand, variants in OEM_ALIASES.items():
            if any(
                variant in manufacturer_key or variant in model_key
                for variant in variants
            ):
                aliases.add(brand)
                aliases.update(variants)
        configured = {"remove": [], "keep": [], "uncertain": []}
        for alias in aliases:
            if alias:
                bucket = self.rules_mgr.get_oem_rules(alias, model)
                for kind, current in configured.items():
                    configured[kind] = list(dict.fromkeys(current + bucket[kind]))
        configured_entry = next(
            (
                kind
                for kind in ("keep", "uncertain", "remove")
                if name in configured[kind]
            ),
            None,
        )
        if configured_entry == "keep":
            return "known_oem"
        if configured_entry == "uncertain":
            return "unknown"
        if configured_entry == "remove" and package.get("is_system", False):
            return "potentially_unnecessary"

        generic = self.rules_mgr.get_generic_rules()
        if name in generic["keep"]:
            return "known_oem"
        if name in generic["uncertain"]:
            return "unknown"
        if name in generic["remove"] and package.get("is_system", False):
            return "potentially_unnecessary"
        return self.classify(package, manufacturer)

    def scan(
        self, device: DeviceInfo | None = None, include_metadata: bool = True
    ) -> dict:
        """Return JSON-serializable device and app inventory; metadata failures are nonfatal."""
        if device is None:
            devices = self.adb.detect_devices()
            authorized = [d for d in devices if d.is_connected]
            if not authorized:
                states = (
                    ", ".join(f"{d.serial}: {d.state}" for d in devices)
                    or "no devices found"
                )
                raise PackageScanError(f"No authorized Android device ({states}).")
            if len(authorized) != 1:
                raise PackageScanError(
                    "Multiple devices connected; choose one with --device SERIAL."
                )
            device = authorized[0]
        if not device.is_connected:
            raise PackageScanError(
                f"Device {device.serial} is {device.state}; an authorized online device is required."
            )
        packages = self.list_packages(device=device.serial)
        for item in packages:
            metadata = (
                self.get_package_info(item["package"], device=device.serial)
                if include_metadata
                else None
            )
            if metadata:
                item.update(metadata)
            item["category"] = self.classify_with_rules(
                item, device.manufacturer, device.model
            )
            item["removal_recommendation"] = (
                "review_required"
                if item["category"] == "potentially_unnecessary"
                else "never_assume_safe"
            )
        return {
            "device": {
                "serial": device.serial,
                "manufacturer": device.manufacturer,
                "model": device.model,
                "android_version": device.android_version,
                "sdk_version": device.sdk_version,
                "sdk_int": device.sdk_int,
                "product": device.product,
                "device_name": device.device_name,
            },
            "packages": packages,
        }

    @staticmethod
    def export_json(scan: dict, destination: str | Path) -> None:
        Path(destination).write_text(
            json.dumps(scan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )
