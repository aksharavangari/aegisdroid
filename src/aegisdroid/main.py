"""AegisDroid - Cross-device Android privacy and debloating toolkit."""

import json

import typer
from rich.console import Console
from rich.table import Table

from aegisdroid.auditor.privacy_auditor import PrivacyAuditor
from aegisdroid.backup.state_manager import StateManager
from aegisdroid.benchmark.performance_monitor import PerformanceMonitor
from aegisdroid.debloater.package_remover import PackageRemover
from aegisdroid.device.adb_manager import (
    AdbCommandError,
    AdbManager,
    AdbNotFoundError,
    DeviceInfo,
    check_adb,
)
from aegisdroid.scanner.package_scanner import PackageScanError, PackageScanner

app = typer.Typer()
# Disable markup to avoid Rich parsing issues with emoji/chars
console = Console(markup=False)


@app.command()
def check():
    """Check if ADB is available and connected devices are accessible."""
    console.print("Checking ADB and device availability...")

    result = check_adb()

    if result.success:
        console.print("ADB is available")
        # Try to detect devices
        try:
            adb = AdbManager()
            devices = adb.detect_devices()

            table = Table(title="Detected Devices")
            table.add_column("Serial", style="cyan")
            table.add_column("State", style="magenta")
            table.add_column("Manufacturer", style="green")
            table.add_column("Model", style="blue")
            table.add_column("Android Version", style="yellow")

            for device in devices:
                row = [
                    device.serial,
                    device.state,
                    device.manufacturer,
                    device.model,
                    device.android_version,
                ]
                table.add_row(*row)

            console.print(table)

            if not devices:
                console.print("No Android devices found.")

        except AdbNotFoundError as e:
            console.print(f"ADB error: {e}")
        except AdbCommandError as e:
            console.print(f"ADB command error: {e}")
    else:
        console.print(f"ADB not available: {result.error}")


@app.command()
def devices():
    """List connected Android devices with their states."""
    console.print("Listing Android devices...")

    try:
        adb = AdbManager()
        devices = adb.detect_devices()

        if not devices:
            console.print("No Android devices connected.")
            return

        table = Table(title="Connected Android Devices")
        table.add_column("Serial", style="cyan")
        table.add_column("State", style="magenta")
        table.add_column("Manufacturer", style="green")
        table.add_column("Model", style="blue")
        table.add_column("Android Version", style="yellow")
        table.add_column("SDK Int", style="yellow")

        for device in devices:
            row = [
                device.serial,
                device.state,
                device.manufacturer,
                device.model,
                device.android_version,
                str(device.sdk_int),
            ]
            table.add_row(*row)

        console.print(table)

    except AdbNotFoundError:
        console.print("ADB not found. Is Android SDK platform-tools installed?")
    except AdbCommandError as e:
        console.print(f"ADB command error: {e}")


@app.command()
def device_info():
    """Get detailed information about the current Android device."""
    console.print("Fetching device information...")

    try:
        adb = AdbManager()
        device = adb.get_current_device()

        if device is None:
            console.print("No authorized device connected.")
            console.print("Please connect a device and accept ADB authorization.")
            return

        table = Table(title="Device Information")
        table.add_column("Property", style="cyan")
        table.add_column("Value", style="magenta")

        rows = [
            ("Serial", device.serial),
            ("Manufacturer", device.manufacturer),
            ("Model", device.model),
            ("Product", device.product or "N/A"),
            ("Device Name", device.device_name or "N/A"),
            ("Android Version", device.android_version),
            ("SDK Version", str(device.sdk_version)),
            ("SDK Int", str(device.sdk_int)),
            ("State", device.state),
        ]

        for prop, val in rows:
            table.add_row(prop, val)

        console.print(table)

        # Add connection advice
        if device.is_unauthorized:
            console.print(
                "Device is unauthorized. Please run 'adb authorise' or use 'aegisdroid check'."
            )
        elif device.is_offline:
            console.print("Device is offline. Please check the USB connection.")

    except AdbNotFoundError:
        console.print("ADB not found.")
    except AdbCommandError as e:
        console.print(f"ADB command error: {e}")


@app.command()
def scan(
    device: str = typer.Option(
        None, "--device", help="ADB device serial when multiple devices are connected"
    ),
    json_out: str = typer.Option(
        None, "--json", help="Write the full scan to this JSON file"
    ),
    no_metadata: bool = typer.Option(
        False, "--no-metadata", help="Skip slower per-package metadata queries"
    ),
    analyze_sdk_signatures: bool = typer.Option(
        False,
        "--analyze-sdk-signatures",
        help="Optionally pull readable APKs and inspect DEX package signatures",
    ),
):
    """Scan installed packages and classify them conservatively."""
    try:
        adb = AdbManager()
        scanner = PackageScanner(adb)
        selected = None
        if device:
            found = next((d for d in adb.detect_devices() if d.serial == device), None)
            if found is None:
                raise PackageScanError(f"Device {device} is not listed by ADB.")
            selected = found
        result = scanner.scan(
            device=selected,
            include_metadata=not no_metadata,
            analyze_sdk_signatures=analyze_sdk_signatures,
        )
        table = Table(
            title=f"Installed packages — {result['device']['manufacturer']} {result['device']['model']}"
        )
        table.add_column("Package", style="cyan")
        table.add_column("Type", style="magenta")
        table.add_column("Category", style="yellow")
        table.add_column("Evidence-backed package observations", style="cyan")
        table.add_column("Version", style="green")
        for item in result["packages"]:
            table.add_row(
                item["package"],
                item["install_type"],
                item["category"],
                ", ".join(
                    f"{finding['label']} [{finding['confidence']}]"
                    for finding in item.get("privacy_indicators", [])
                )
                or "—",
                str(item.get("versionName", "—")),
            )
        console.print(table)
        console.print(
            f"Scanned {len(result['packages'])} packages. Package-ID and static DEX matches are not proof of active behavior or maliciousness; network traffic is not inspected. Unknown and OEM packages are not marked safe to remove."
        )
        if result["intelligence_status"] != "loaded":
            console.print(
                "Package intelligence rules were unavailable; no evidence-based observations were produced."
            )
        if json_out:
            scanner.export_json(result, json_out)
            console.print(f"JSON scan written to {json_out}")
    except (AdbNotFoundError, AdbCommandError, PackageScanError) as e:
        console.print(f"Scan failed: {e}")
    except (OSError, RuntimeError, ValueError) as e:
        console.print(f"Scan failed: {e}")


def _select_authorized_device(adb: AdbManager, serial: str | None) -> DeviceInfo:
    devices = adb.detect_devices()
    candidates = [
        item
        for item in devices
        if item.is_connected and (serial is None or item.serial == serial)
    ]
    if not candidates:
        raise AdbCommandError("No matching authorized device is connected.")
    if len(candidates) != 1:
        raise AdbCommandError(
            "Multiple authorized devices are connected; specify --device SERIAL."
        )
    return candidates[0]


@app.command("audit-permissions")
def audit_permissions(
    device: str = typer.Option(None, "--device", help="ADB device serial"),
    include_system: bool = typer.Option(
        False, "--include-system", help="Include system packages in the audit"
    ),
):
    """Read requested dangerous permission grant states through ADB."""
    try:
        adb = AdbManager()
        selected = _select_authorized_device(adb, device)
        auditor = PrivacyAuditor(adb)
        packages = auditor.audit_all_packages_privacy(
            include_system=include_system, device_serial=selected.serial
        )
        table = Table(title="Requested Dangerous Permissions (Android user 0)")
        table.add_column("Package", style="cyan")
        table.add_column("Granted", style="green")
        table.add_column("Denied", style="yellow")
        table.add_column("Unknown", style="magenta")
        table.add_column("Audit", style="red")
        for item in packages:
            table.add_row(
                item["package"],
                ", ".join(item["granted_permissions"]) or "—",
                ", ".join(item["denied_permissions"]) or "—",
                ", ".join(item["unknown_permissions"]) or "—",
                item["audit_status"],
            )
        console.print(table)
        console.print(
            "Only requested permissions Android classified as dangerous are included. "
            "Missing grant-state lines are reported as unknown; special app access and "
            "permission history are not inspected."
        )
    except (AdbNotFoundError, AdbCommandError, RuntimeError, ValueError) as error:
        console.print(f"Permission audit failed: {error}")


@app.command()
def disable(
    package: str, device: str = typer.Option(None, "--device", help="ADB device serial")
):
    """Disable an explicitly allowlisted user app after typed confirmation."""
    try:
        adb = AdbManager()
        selected = _select_authorized_device(adb, device)
        remover = PackageRemover(adb)
        status = remover.get_safety_status(package, selected)
        console.print(
            f"Package: {package} | Recommendation: {status['recommendation']} | {status['reason']}"
        )
        result = remover.remove_package(package, selected)
        console.print(
            result.error
            if not result.success
            else "Package disabled for the current Android user."
        )
    except (AdbNotFoundError, AdbCommandError, ValueError) as e:
        console.print(f"Disable cancelled: {e}")


@app.command()
def restore(
    package: str, device: str = typer.Option(None, "--device", help="ADB device serial")
):
    """Re-enable a package disabled by AegisDroid after typed confirmation."""
    try:
        adb = AdbManager()
        selected = _select_authorized_device(adb, device)
        state = StateManager()
        restored = state.undo_last_removal(package, selected.serial, adb_manager=adb)
        console.print(
            "Package re-enabled."
            if restored
            else "Restore cancelled or no recorded disable was found."
        )
    except (AdbNotFoundError, AdbCommandError) as e:
        console.print(f"Restore cancelled: {e}")


@app.command()
def measure(
    output: str = typer.Option(..., "--output", help="JSON snapshot path"),
    conditions: str = typer.Option(
        ..., "--conditions", help="Record test conditions for repeatability"
    ),
    launch_package: str = typer.Option(
        None,
        "--launch-package",
        help="Optionally measure an app start with am start -W",
    ),
    device: str = typer.Option(None, "--device", help="ADB device serial"),
):
    """Capture raw RAM/storage metrics and optional app start timing."""
    try:
        adb = AdbManager()
        selected = _select_authorized_device(adb, device)
        snapshot = PerformanceMonitor(adb).capture_snapshot(
            selected, conditions, launch_package
        )
        with open(output, "w", encoding="utf-8") as stream:
            json.dump(snapshot, stream, indent=2, ensure_ascii=False)
        console.print(f"Raw measurement snapshot written to {output}")
        console.print(json.dumps(snapshot, indent=2, ensure_ascii=False))
    except (AdbNotFoundError, AdbCommandError, RuntimeError, ValueError, OSError) as e:
        console.print(f"Measurement failed: {e}")


@app.command()
def compare_measurements(
    before: str,
    after: str,
    output: str = typer.Option(None, "--output", help="Optional JSON comparison path"),
):
    """Compare two snapshots from the same device and show raw deltas."""
    try:
        with open(before, encoding="utf-8") as stream:
            baseline = json.load(stream)
        with open(after, encoding="utf-8") as stream:
            post = json.load(stream)
        comparison = PerformanceMonitor.compare_snapshots(baseline, post)
        rendered = json.dumps(comparison, indent=2, ensure_ascii=False)
        if output:
            with open(output, "w", encoding="utf-8") as stream:
                stream.write(rendered)
        console.print(rendered)
    except (OSError, json.JSONDecodeError, KeyError, TypeError, ValueError) as e:
        console.print(f"Comparison failed: {e}")


@app.command()
def export_history(
    output: str = typer.Option(..., "--output", help="Destination JSON file"),
):
    """Export recorded package actions for read-only viewing in the Android app."""
    try:
        state = StateManager()
        with open(output, "w", encoding="utf-8") as stream:
            json.dump(state.state, stream, indent=2, ensure_ascii=False)
            stream.write("\n")
        console.print(f"Package action history exported to {output}")
    except OSError as error:
        console.print(f"Could not export history: {error}")


if __name__ == "__main__":
    app()
