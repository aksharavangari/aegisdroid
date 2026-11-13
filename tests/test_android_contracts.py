"""Static contract checks for Android behavior unavailable to host-side pytest."""

import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "launcher" / "android" / "app" / "src" / "main"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def test_manifest_exposes_home_and_launcher_entry_points_and_app_visibility():
    manifest = ET.parse(ANDROID / "AndroidManifest.xml").getroot()
    activity = manifest.find("application/activity")
    assert activity is not None
    filters = activity.findall("intent-filter")
    pairs = [
        (actions, categories)
        for item in filters
        for actions in [
            {node.get(ANDROID_NS + "name") for node in item.findall("action")}
        ]
        for categories in [
            {node.get(ANDROID_NS + "name") for node in item.findall("category")}
        ]
    ]
    assert (
        {"android.intent.action.MAIN"},
        {"android.intent.category.HOME", "android.intent.category.DEFAULT"},
    ) in pairs
    assert (
        {"android.intent.action.MAIN"},
        {"android.intent.category.LAUNCHER"},
    ) in pairs
    permissions = {
        node.get(ANDROID_NS + "name") for node in manifest.findall("uses-permission")
    }
    assert "android.permission.QUERY_ALL_PACKAGES" in permissions


def test_android_locales_have_matching_string_resource_coverage():
    resource_dirs = (
        ANDROID / "res" / name for name in ("values", "values-te", "values-hi")
    )
    resources = []
    for directory in resource_dirs:
        root = ET.parse(directory / "strings.xml").getroot()
        resources.append(
            {
                node.get("name"): (node.text or "").strip()
                for node in root.findall("string")
            }
        )
    assert resources[0].keys() == resources[1].keys() == resources[2].keys()
    required = {
        "permission_granted",
        "permission_denied_status",
        "sensitive_camera",
        "sensitive_microphone",
        "sensitive_location",
        "sensitive_contacts",
        "sensitive_calendar",
        "sensitive_call_history",
        "sensitive_phone",
        "sensitive_messages",
        "sensitive_body_sensors",
        "sensitive_activity",
        "sensitive_nearby_devices",
        "sensitive_notifications",
        "sensitive_photos_videos",
        "sensitive_music_audio",
        "sensitive_files_media",
        "sensitive_other",
        "permission_scope_body",
        "security_scan_title",
        "security_scan_scope",
        "security_scan_no_findings",
        "security_rules_unavailable",
        "security_type_advertising_sdk",
        "security_type_analytics_sdk",
        "security_type_attribution_sdk",
        "import_scan_report",
        "invalid_scan_report",
        "benchmark_conditions_differ",
        "benchmark_device_context_differs",
        "import_too_large",
    }
    for locale in resources:
        assert all(locale[key] for key in required)
    assert resources[0]["permission_granted"] != resources[1]["permission_granted"]
    assert resources[0]["permission_granted"] != resources[2]["permission_granted"]


def test_android_locales_have_matching_security_plural_resources():
    plural_resources = []
    for locale in ("values", "values-te", "values-hi"):
        root = ET.parse(ANDROID / "res" / locale / "plurals.xml").getroot()
        plural_resources.append(
            {
                plural.get("name"): {
                    item.get("quantity"): (item.text or "").strip()
                    for item in plural.findall("item")
                }
                for plural in root.findall("plurals")
            }
        )
    assert (
        plural_resources[0].keys()
        == plural_resources[1].keys()
        == plural_resources[2].keys()
    )
    required = {
        "permission_overview_summary",
        "visible_app_count",
        "security_scan_package_count",
        "security_scan_observation_count",
        "sdk_signature_scan_partial",
    }
    for locale in plural_resources:
        assert all(locale[name].get("one") for name in required)
        assert all(locale[name].get("other") for name in required)


def test_android_inventory_filter_and_live_metrics_contracts_are_present():
    source = (
        ANDROID / "java" / "org" / "aegisdroid" / "app" / "MainActivity.kt"
    ).read_text()
    apps_page = source.split("private fun appsPage()", 1)[1].split(
        "private fun appDrawerPage()", 1
    )[0]
    assert "addAppFilterControls(filters) { populate(it) }" in apps_page
    assert "PackageManager.ApplicationInfoFlags" in source
    assert "R.string.app_discovery_error" in apps_page
    assert "ActivityManager.MemoryInfo" in source
    assert "StatFs(" in source
    assert "Settings.ACTION_ACCESSIBILITY_SETTINGS" in source
    assert "Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS" in source
    assert "Settings.ACTION_USAGE_ACCESS_SETTINGS" in source


def test_permission_overview_reports_granted_and_denied_sensitive_permissions_without_runtime_permissions():
    source = (
        ANDROID / "java" / "org" / "aegisdroid" / "app" / "MainActivity.kt"
    ).read_text()
    manifest = ET.parse(ANDROID / "AndroidManifest.xml").getroot()
    permission_names = {
        node.get(ANDROID_NS + "name") for node in manifest.findall("uses-permission")
    }

    # Includes package visibility + VPN/ad-blocking and notification-listener support permissions.
    # No dangerous runtime permissions are required for permission overview functionality.
    assert permission_names == {
        "android.permission.QUERY_ALL_PACKAGES",
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
        "android.permission.WAKE_LOCK",
    }
    assert "PackageManager.GET_PERMISSIONS" in source
    assert "packageManager.getPermissionInfo(permission, 0)" in source
    assert "packageManager.checkPermission(permission, info.packageName)" in source
    assert "PermissionInfo.PROTECTION_DANGEROUS" in source
    assert "R.string.permission_granted" in source
    assert "R.string.permission_denied_status" in source
    assert 'permission == "android.permission.CAMERA"' in source
    assert 'permission == "android.permission.RECORD_AUDIO"' in source
    assert 'permission.contains("LOCATION")' in source
    assert 'permission.contains("CONTACT")' in source
    assert "openAppSettings(info.packageName)" in source


def test_phone_navigation_search_and_filters_are_responsive_and_accessible():
    source = (
        ANDROID / "java" / "org" / "aegisdroid" / "app" / "MainActivity.kt"
    ).read_text()
    manifest = ET.parse(ANDROID / "AndroidManifest.xml").getroot()
    activity = manifest.find("application/activity")

    assert activity is not None
    assert activity.get(ANDROID_NS + "windowSoftInputMode") == "adjustResize"
    assert "createBottomNavigation()" in source
    assert "R.drawable.ic_nav_home" in source
    assert "R.drawable.ic_nav_apps" in source
    assert "R.drawable.ic_nav_privacy" in source
    assert "R.drawable.ic_nav_more" in source
    assert "setOnEditorActionListener" in source
    assert "hideSoftInputFromWindow" in source
    assert "addAppFilterControls(filters)" in source
    assert "updateFilterStyles()" in source
    assert "isFocusable = true" in source


def test_android_can_import_read_only_desktop_scan_evidence():
    source = (
        ANDROID / "java" / "org" / "aegisdroid" / "app" / "MainActivity.kt"
    ).read_text()
    assert "pickScanCode" in source
    assert "parseScanReport(text)" in source
    assert "readSelectedJson(uri)" in source
    assert "output.size() + count > 10 * 1024 * 1024" in source
    assert 'report.optInt("schema_version", 0) != 1' in source
    assert 'pkg.optJSONArray("privacy_indicators")' in source
    assert 'finding.optString("source_url")' in source
    assert 'finding.optJSONObject("translations")' in source
    assert "text.length > 10 * 1024 * 1024" in source
    assert 'packageInfo.optString("package").isBlank()' in source
    assert "finding.optString(it).isBlank()" in source
    assert (
        'finding.optString("confidence") !in setOf("low", "medium", "high")' in source
    )
    assert "resources.configuration.locales[0].language" in source
    assert "security_scan_scope" in source
    assert "scanReport?.toString()" in source
