import pytest

from aegisdroid.benchmark.performance_monitor import PerformanceMonitor
from aegisdroid.device.adb_manager import AdbResult


def test_parse_ram_and_storage_units():
    ram = PerformanceMonitor.parse_meminfo(
        "MemTotal: 1000 kB\nMemFree: 250 kB\nMemAvailable: 500 kB\n"
    )
    disk = PerformanceMonitor.parse_df(
        "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/data 1000 400 600 40% /data\n"
    )
    assert ram["MemAvailable"] == 512000
    assert disk == {
        "total_bytes": 1024000,
        "used_bytes": 409600,
        "available_bytes": 614400,
    }


def test_compare_requires_same_device():
    with pytest.raises(ValueError, match="same device"):
        PerformanceMonitor.compare_snapshots(
            {"device": {"serial": "a"}}, {"device": {"serial": "b"}}
        )


def test_compare_rejects_missing_or_invalid_measurements():
    with pytest.raises(ValueError, match="device serial"):
        PerformanceMonitor.compare_snapshots(
            {"device": {}, "ram_bytes": {}, "storage_bytes": {}},
            {"device": {}, "ram_bytes": {}, "storage_bytes": {}},
        )
    with pytest.raises(TypeError, match="ram_bytes"):
        PerformanceMonitor.compare_snapshots(
            {"device": {"serial": "x"}, "storage_bytes": {"used_bytes": 1}},
            {
                "device": {"serial": "x"},
                "storage_bytes": {"used_bytes": 2},
            },
        )
    with pytest.raises(ValueError, match="integer byte values"):
        PerformanceMonitor.compare_snapshots(
            {
                "device": {"serial": "x"},
                "ram_bytes": {"MemAvailable": "10"},
                "storage_bytes": {"used_bytes": 1},
            },
            {
                "device": {"serial": "x"},
                "ram_bytes": {"MemAvailable": 12},
                "storage_bytes": {"used_bytes": 2},
            },
        )


def test_compare_reports_raw_delta_without_claiming_improvement():
    before = {
        "device": {"serial": "x"},
        "ram_bytes": {"MemAvailable": 10},
        "storage_bytes": {"used_bytes": 5},
    }
    after = {
        "device": {"serial": "x"},
        "ram_bytes": {"MemAvailable": 12},
        "storage_bytes": {"used_bytes": 8},
    }
    result = PerformanceMonitor.compare_snapshots(before, after)
    assert result["deltas_after_minus_before"] == {
        "ram_bytes": {"MemAvailable": 2},
        "storage_bytes": {"used_bytes": 3},
    }
    assert "no performance improvement is inferred" in result["interpretation"]


def test_compare_marks_mismatched_conditions_and_device_context():
    before = {
        "device": {"serial": "x", "model": "Pixel A"},
        "conditions": "idle, Wi-Fi on",
        "ram_bytes": {"MemAvailable": 10},
        "storage_bytes": {"used_bytes": 5},
    }
    after = {
        "device": {"serial": "x", "model": "Pixel B"},
        "conditions": "busy, Wi-Fi off",
        "ram_bytes": {"MemAvailable": 12},
        "storage_bytes": {"used_bytes": 8},
    }
    result = PerformanceMonitor.compare_snapshots(before, after)
    assert result["conditions_match"] is False
    assert result["device_identity_match"] is False
    assert result["conditions_match"] is False
    assert result["deltas_after_minus_before"]["ram_bytes"] == {"MemAvailable": 2}


def test_compare_validates_nested_app_launch_measurements():
    before = {
        "device": {"serial": "x"},
        "ram_bytes": {"MemAvailable": 10},
        "storage_bytes": {"used_bytes": 5},
        "app_launch": {"package": "com.example.app", "timings_ms": {"totaltime": 100}},
    }
    after = {
        **before,
        "app_launch": {"package": "com.example.app", "timings_ms": {"totaltime": 80}},
    }
    result = PerformanceMonitor.compare_snapshots(before, after)
    assert result["deltas_after_minus_before"]["app_launch_ms"] == {"totaltime": -20}

    malformed = {**after, "app_launch": {"package": "com.example.app"}}
    with pytest.raises(ValueError, match="timings must be objects"):
        PerformanceMonitor.compare_snapshots(before, malformed)


def test_compare_marks_identical_nonempty_conditions_as_matching():
    before = {
        "device": {"serial": "x", "model": "Pixel"},
        "conditions": "idle, screen on",
        "ram_bytes": {"MemAvailable": 10},
        "storage_bytes": {"used_bytes": 5},
    }
    after = {
        **before,
        "ram_bytes": {"MemAvailable": 11},
        "storage_bytes": {"used_bytes": 6},
    }
    result = PerformanceMonitor.compare_snapshots(before, after)
    assert result["conditions_match"] is True
    assert result["device_identity_match"] is True


def test_app_launch_measurement_uses_android_timing_output():
    commands = []

    class FakeAdb:
        def _run_adb(self, args):
            commands.append(args)
            if "resolve-activity" in args:
                return AdbResult(
                    True,
                    "com.example.app/.MainActivity\n",
                    "",
                    0,
                )
            return AdbResult(
                True,
                "ThisTime: 180\nTotalTime: 240\nWaitTime: 260\n",
                "",
                0,
            )

    result = PerformanceMonitor(FakeAdb()).measure_app_launch(
        "com.example.app", "emulator-5554"
    )
    assert result == {"thistime": 180, "totaltime": 240, "waittime": 260}
    assert any("resolve-activity" in command for command in commands)
    assert any("am" in command and "start" in command for command in commands)


def test_app_launch_measurement_rejects_invalid_package_without_adb_call():
    class FakeAdb:
        def _run_adb(self, args):
            raise AssertionError("ADB must not run for invalid package input")

    with pytest.raises(ValueError, match="Invalid Android package"):
        PerformanceMonitor(FakeAdb()).measure_app_launch("-n com.evil/.Activity")
