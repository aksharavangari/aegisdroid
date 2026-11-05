"""Repository helper scripts must run from the project root, not scripts/."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"


def test_helper_scripts_resolve_project_root():
    for name in ("install.sh", "run.sh", "restore.sh"):
        source = (SCRIPTS / name).read_text()
        assert '$(dirname "$0")/..' in source


def test_run_and_restore_helpers_delegate_to_python_cli():
    run = (SCRIPTS / "run.sh").read_text()
    restore = (SCRIPTS / "restore.sh").read_text()
    assert '"$PROJECT_DIR/.venv/bin/python" -m aegisdroid.main "$@"' in run
    assert '"$PYTHON" -m aegisdroid.main restore "$@"' in restore
