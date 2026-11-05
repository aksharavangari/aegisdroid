import json
from types import SimpleNamespace

from aegisdroid import main


def test_export_history_writes_current_state(monkeypatch, tmp_path):
    expected = {
        "serial:com.example.app": [{"action": "disabled", "package": "com.example.app"}]
    }
    monkeypatch.setattr(main, "StateManager", lambda: SimpleNamespace(state=expected))
    output = tmp_path / "history.json"
    main.export_history(str(output))
    assert json.loads(output.read_text()) == expected


def test_compare_measurements_reports_malformed_snapshot_without_crashing(
    tmp_path, capsys
):
    before = tmp_path / "before.json"
    after = tmp_path / "after.json"
    before.write_text("[]")
    after.write_text("{}")

    main.compare_measurements(str(before), str(after))

    assert "Comparison failed:" in capsys.readouterr().out


def test_audit_permissions_command_displays_selected_device_results(
    monkeypatch, capsys
):
    device = SimpleNamespace(
        serial="emulator-5554",
        manufacturer="Google",
        model="Pixel",
        android_version="15",
        sdk_int=35,
    )
    packages = [
        {
            "package": "com.example.app",
            "audit_status": "complete",
            "permissions": ["android.permission.CAMERA"],
            "permission_states": [
                {"name": "android.permission.CAMERA", "status": "granted"}
            ],
            "granted_permissions": ["android.permission.CAMERA"],
            "denied_permissions": [],
            "unknown_permissions": [],
            "total": 1,
        }
    ]

    class FakeAuditor:
        def __init__(self, _adb):
            pass

        def audit_all_packages_privacy(self, include_system, device_serial):
            assert include_system is True
            assert device_serial == device.serial
            return packages

    monkeypatch.setattr(main, "AdbManager", lambda: object())
    monkeypatch.setattr(main, "_select_authorized_device", lambda *_args: device)
    monkeypatch.setattr(main, "PrivacyAuditor", FakeAuditor)
    main.audit_permissions(device=device.serial, include_system=True)

    output = capsys.readouterr().out.lower()
    assert "com.example.app" in output
    assert "android.permission.camera" in output
    assert "unknown" in output
