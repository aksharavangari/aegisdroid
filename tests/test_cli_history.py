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
