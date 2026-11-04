import json

from aegisdroid.debloater.package_remover import PackageRemover
from config.package_rules import PackageRulesManager
from config.protected_packages import ProtectedPackageManager


def test_malformed_rules_fail_closed(mock_adb_manager, tmp_path):
    manager, _ = mock_adb_manager
    path = tmp_path / "bad.json"
    path.write_text('{"generic": [broken')
    rules = PackageRulesManager(str(path))
    assert rules.load_error
    assert rules.get_generic_rules() == {"remove": [], "keep": [], "uncertain": []}
    remover = PackageRemover(manager, rules_mgr=rules)
    remover.is_system_package = lambda _package, _device=None: False
    assert not remover.is_package_eligible_for_removal("com.example.unknown", None)


def test_default_rules_path_points_to_project_config():
    manager = PackageRulesManager()
    assert manager.rules_path.name == "package_rules.json"
    assert manager.rules_path.parent.name == "config"
    assert manager.rules_path.exists()
    json.loads(manager.rules_path.read_text())


def test_malformed_protected_list_blocks_every_package(tmp_path):
    path = tmp_path / "protected.json"
    path.write_text('["com.safe", 7]')
    protected = ProtectedPackageManager(str(path))
    assert protected.load_error
    assert protected.is_protected("com.example.anything")


def test_oem_rules_parse_supported_bucket_and_legacy_layout(tmp_path):
    path = tmp_path / "rules.json"
    path.write_text(
        json.dumps(
            {
                "oem": {
                    "samsung": {
                        "default": {"keep": ["com.keep"]},
                        "models": {"galaxy s": {"remove": ["com.allow"]}},
                    }
                },
                "xiaomi": {"models": {"redmi note": {"uncertain": ["com.review"]}}},
                "generic": {"remove": [], "keep": [], "uncertain": []},
            }
        )
    )
    rules = PackageRulesManager(str(path))
    assert rules.get_oem_rules("Samsung", "Galaxy S24")["keep"] == ["com.keep"]
    assert rules.get_oem_rules("Samsung", "Galaxy S24")["remove"] == ["com.allow"]
    assert rules.get_oem_rules("Xiaomi", "Redmi Note 13")["uncertain"] == ["com.review"]
