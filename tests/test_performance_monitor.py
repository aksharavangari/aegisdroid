import pytest

from aegisdroid.benchmark.performance_monitor import PerformanceMonitor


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
