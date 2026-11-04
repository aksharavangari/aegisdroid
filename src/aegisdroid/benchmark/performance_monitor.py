"""Repeatable, raw Android performance snapshots; no improvement is inferred."""

import logging
import re
from datetime import datetime, timezone

from ..device.adb_manager import AdbManager, DeviceInfo

logger = logging.getLogger(__name__)


class PerformanceMonitor:
    """Capture RAM, /data storage and optional Android app start timings."""

    def __init__(self, adb_manager: AdbManager):
        self.adb = adb_manager
        self.baseline_metrics: dict | None = None
        self.post_metrics: dict | None = None

    @staticmethod
    def parse_meminfo(text: str) -> dict[str, int]:
        values = {
            name: int(value) * 1024
            for name, value in re.findall(
                r"^(MemTotal|MemAvailable|MemFree):\s+(\d+)\s+kB", text, re.MULTILINE
            )
        }
        return values

    @staticmethod
    def parse_df(text: str) -> dict[str, int]:
        for line in reversed(text.splitlines()):
            columns = line.split()
            if len(columns) >= 6 and columns[-1] == "/data":
                try:
                    total, used, available = map(int, columns[1:4])
                    return {
                        "total_bytes": total * 1024,
                        "used_bytes": used * 1024,
                        "available_bytes": available * 1024,
                    }
                except ValueError:
                    break
        raise ValueError("Could not parse df output for /data")

    def _run(self, args, serial: str | None):
        return self.adb._run_adb((["-s", serial] if serial else []) + args)

    def measure_app_launch(
        self, package: str, serial: str | None = None
    ) -> dict[str, int]:
        """Ask Android to start the package's launcher activity and parse am start -W."""
        if not re.fullmatch(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+", package):
            raise ValueError("Invalid Android package name")
        resolved = self._run(
            [
                "shell",
                "cmd",
                "package",
                "resolve-activity",
                "--brief",
                "--user",
                "0",
                "-a",
                "android.intent.action.MAIN",
                "-c",
                "android.intent.category.LAUNCHER",
                "-p",
                package,
            ],
            serial,
        )
        if not resolved.success:
            raise RuntimeError(
                f"Could not resolve launcher activity for {package}: {resolved.error}"
            )
        components = re.findall(
            r"(?:[A-Za-z0-9_]+\.)+[A-Za-z0-9_]+/(?:\.?[A-Za-z0-9_.$]+)", resolved.output
        )
        if not components:
            raise RuntimeError(f"No launcher activity found for {package}")
        started = self._run(
            ["shell", "am", "start", "-W", "-n", components[-1]], serial
        )
        if not started.success:
            raise RuntimeError(
                f"Could not start {package}: {started.error or started.output}"
            )
        timing = {
            key.lower(): int(value)
            for key, value in re.findall(
                r"^(ThisTime|TotalTime|WaitTime):\s*(\d+)", started.output, re.MULTILINE
            )
        }
        if not timing:
            raise RuntimeError("Android did not return app launch timings")
        return timing

    def capture_snapshot(
        self,
        device: DeviceInfo,
        conditions: str = "",
        launch_package: str | None = None,
    ) -> dict:
        memory = self._run(["shell", "cat", "/proc/meminfo"], device.serial)
        storage = self._run(["shell", "df", "-k", "/data"], device.serial)
        if not memory.success or not storage.success:
            raise RuntimeError(
                f"Snapshot failed (RAM: {memory.error}; storage: {storage.error})"
            )
        ram_values = self.parse_meminfo(memory.output)
        if "MemTotal" not in ram_values or "MemAvailable" not in ram_values:
            raise RuntimeError(
                "Android did not expose MemTotal and MemAvailable in /proc/meminfo"
            )
        snapshot = {
            "schema_version": 1,
            "captured_at": datetime.now(timezone.utc).isoformat(),
            "device": {
                "serial": device.serial,
                "manufacturer": device.manufacturer,
                "model": device.model,
                "android_version": device.android_version,
                "sdk": device.sdk_int,
            },
            "conditions": conditions,
            "measurement_method": {
                "ram": "/proc/meminfo MemTotal/MemAvailable/MemFree",
                "storage": "df -k /data; 1K blocks converted to bytes",
                "app_launch": "adb am start -W Android TotalTime/ThisTime/WaitTime",
            },
            "ram_bytes": ram_values,
            "storage_bytes": self.parse_df(storage.output),
        }
        if launch_package:
            snapshot["app_launch"] = {
                "package": launch_package,
                "timings_ms": self.measure_app_launch(launch_package, device.serial),
            }
        return snapshot

    @staticmethod
    def compare_snapshots(before: dict, after: dict) -> dict:
        if before.get("device", {}).get("serial") != after.get("device", {}).get(
            "serial"
        ):
            raise ValueError("Snapshots must be from the same device serial")
        deltas = {}
        for group in ("ram_bytes", "storage_bytes"):
            deltas[group] = {
                key: after[group][key] - value
                for key, value in before.get(group, {}).items()
                if key in after.get(group, {})
            }
        if "app_launch" in before and "app_launch" in after:
            first, second = before["app_launch"], after["app_launch"]
            if first.get("package") != second.get("package"):
                raise ValueError("App launch measurements must use the same package")
            deltas["app_launch_ms"] = {
                key: second["timings_ms"][key] - value
                for key, value in first["timings_ms"].items()
                if key in second["timings_ms"]
            }
        return {
            "schema_version": 1,
            "before": before,
            "after": after,
            "deltas_after_minus_before": deltas,
            "interpretation": "Raw differences only; no performance improvement is inferred.",
        }

    # Keep the previous API for callers, while making its raw nature explicit.
    def capture_baseline(self) -> dict:
        device = self.adb.get_current_device()
        if device is None or not device.is_connected:
            raise RuntimeError("No authorized ADB device is connected")
        self.baseline_metrics = self.capture_snapshot(device)
        return self.baseline_metrics

    def capture_post_metrics(self) -> dict:
        self.post_metrics = self.capture_baseline()
        return self.post_metrics

    def compare_metrics(self) -> dict | None:
        if self.baseline_metrics is None or self.post_metrics is None:
            return None
        return self.compare_snapshots(self.baseline_metrics, self.post_metrics)
