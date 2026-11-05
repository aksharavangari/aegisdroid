"""Tests for the State Manager module."""

import os
import tempfile
from unittest.mock import patch

from aegisdroid.backup.state_manager import StateManager
from aegisdroid.device.adb_manager import AdbResult


def test_state_manager_load_save():
    """Test loading and saving state."""
    with tempfile.TemporaryDirectory() as tmpdir:
        state_path = os.path.join(tmpdir, "test_state.json")
        mgr = StateManager(state_path=state_path)

        # Record some actions
        mgr.record_removal("com.example.app", "disabled", "serial1")
        mgr.record_backup("com.another.app", "serial1")

        # State file should exist
        assert os.path.exists(state_path)

        # Load new manager from same path - should have recorded data
        mgr2 = StateManager(state_path=state_path)
        assert mgr2.can_restore("com.example.app", "serial1") is True


def test_only_disabled_apps_are_restorable():
    """A metadata snapshot is not an APK or app-data backup."""
    with tempfile.TemporaryDirectory() as tmpdir:
        state_path = os.path.join(tmpdir, "test_state.json")
        mgr = StateManager(state_path=state_path)

        # A package-manager snapshot alone cannot restore an app.
        mgr.record_backup("com.backup.app")
        assert mgr.can_restore("com.backup.app") is False

        # Package with disabled status should be restorable
        mgr.record_removal("com.disabled.app", "disabled")
        assert mgr.can_restore("com.disabled.app") is True


def test_state_manager_history():
    """Test removal history retrieval."""
    with tempfile.TemporaryDirectory() as tmpdir:
        state_path = os.path.join(tmpdir, "test_state.json")
        mgr = StateManager(state_path=state_path)

        mgr.record_removal("com.app1", "disabled", "serial1")
        mgr.record_removal("com.app1", "backed_up", "serial2")

        history = mgr.get_removal_history("com.app1", "serial1")
        assert len(history) == 1
        assert history[0]["action"] == "disabled"


def test_state_manager_undo_requires_confirmation_and_enables_package():
    with tempfile.TemporaryDirectory() as tmpdir:
        state_path = os.path.join(tmpdir, "test_state.json")
        mgr = StateManager(state_path=state_path)
        mgr.record_removal("com.app", "disabled", "serial1")

        class FakeAdb:
            def __init__(self):
                self.args = None

            def _run_adb(self, args):
                self.args = args
                return AdbResult(True, "", "", 0)

        adb = FakeAdb()
        with patch("builtins.input", return_value="no"):
            assert mgr.undo_last_removal("com.app", "serial1", adb_manager=adb) is False
        assert adb.args is None
        with patch("builtins.input", return_value="enable com.app"):
            assert mgr.undo_last_removal("com.app", "serial1", adb_manager=adb) is True
        assert adb.args == ["-s", "serial1", "shell", "pm", "enable", "com.app"]
        assert mgr.can_restore("com.app", "serial1") is False
