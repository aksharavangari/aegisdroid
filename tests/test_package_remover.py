"""Safety tests for AegisDroid's reversible package-disable path."""

import json
from unittest.mock import patch

import pytest

from aegisdroid.backup.state_manager import StateManager
from aegisdroid.debloater.package_remover import PackageRemover
from aegisdroid.device.adb_manager import AdbResult
from config.package_rules import PackageRulesManager
from config.protected_packages import ProtectedPackageManager


def make_remover(manager, tmp_path, packages, protected=()):
    rules_file = tmp_path / "rules.json"
    rules_file.write_text(
        json.dumps({"generic": {"remove": list(packages), "keep": [], "uncertain": []}})
    )
    protected_file = tmp_path / "protected.json"
    protected_file.write_text(json.dumps(list(protected)))
    remover = PackageRemover(
        manager,
        ProtectedPackageManager(str(protected_file)),
        PackageRulesManager(str(rules_file)),
        StateManager(str(tmp_path / "state.json")),
    )
    remover.backup_dir = tmp_path / "backups"
    remover.is_system_package = lambda _package, _device=None: False
    return remover


def test_unknown_package_is_not_eligible(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    remover = make_remover(manager, tmp_path, [])
    assert remover.is_package_eligible_for_removal("com.example.unknown", None) is False


def test_protected_package_is_blocked_even_if_allowlisted(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    remover = make_remover(
        manager, tmp_path, ["com.example.keep"], ["com.example.keep"]
    )
    assert remover.is_package_eligible_for_removal("com.example.keep", None) is False


def test_confirmation_rejection_makes_no_adb_calls(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    remover = make_remover(manager, tmp_path, ["com.example.allowed"])
    with (
        patch.object(manager, "_run_adb") as run,
        patch("builtins.input", return_value="no"),
    ):
        result = remover.remove_package("com.example.allowed", None)
    assert result.success is False
    assert "no device changes" in result.error
    run.assert_not_called()


def test_allowed_disable_is_typed_and_recorded_as_disable(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    remover = make_remover(manager, tmp_path, ["com.example.allowed"])
    with (
        patch.object(
            manager, "_run_adb", return_value=AdbResult(True, "package dump", "", 0)
        ) as run,
        patch("builtins.input", return_value="disable com.example.allowed"),
    ):
        result = remover.remove_package("com.example.allowed", None)
    assert result.success is True
    command = run.call_args.args[0]
    assert command[-3:] == ["pm", "disable-user", "com.example.allowed"]
    entry = remover.state_manager.get_removal_history("com.example.allowed")[0]
    assert entry["action"] == "disabled"
    assert entry["details"]["operation"] == "pm disable-user"
    assert entry["details"]["restorable"] is True
    assert entry["details"]["metadata_snapshot"] is True
    assert entry["details"]["snapshot_type"] == "package_manager_metadata"
    assert (tmp_path / "backups").is_dir()
    assert entry["details"]["metadata_snapshot_path"].endswith(".json")
    assert entry["details"]["app_data_backed_up"] is False


def test_remove_path_rechecks_protected_list(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    remover = make_remover(manager, tmp_path, ["com.example.allowed"])
    remover.protected_mgr.add_package("com.example.allowed")
    with (
        patch.object(manager, "_run_adb") as run,
        patch("builtins.input", return_value="disable com.example.allowed"),
        pytest.raises(ValueError, match="not eligible"),
    ):
        remover.remove_package("com.example.allowed", None)
    run.assert_not_called()
