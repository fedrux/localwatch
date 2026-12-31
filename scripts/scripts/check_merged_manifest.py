#!/usr/bin/env python3
"""Privacy gate for the Android app: inspect the merged manifest.

Fails if the merged manifest (app + all dependencies) requests network,
advertising, location or storage permissions, or if automatic Android backups
are enabled.

Usage: python3 scripts/check_merged_manifest.py [path-to-merged-manifest]
"""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
EXPECTED_PACKAGE = "org.localwatch.app"
FORBIDDEN_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "com.google.android.gms.permission.AD_ID",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
}
DEFAULT_MANIFEST = (
    "app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"
)


def main() -> int:
    manifest_path = Path(sys.argv[1] if len(sys.argv) > 1 else DEFAULT_MANIFEST)
    if not manifest_path.is_file():
        print(f"error: merged manifest not found: {manifest_path}")
        return 1
    root = ET.parse(manifest_path).getroot()
    errors: list[str] = []

    package = root.get("package")
    if package != EXPECTED_PACKAGE:
        errors.append(f"unexpected package: {package!r}")

    permissions = [
        element.get(ANDROID + "name", "")
        for tag in ("uses-permission", "uses-permission-sdk-23")
        for element in root.findall(tag)
    ]
    print("merged manifest permissions:", ", ".join(permissions) or "(none)")
    for permission in permissions:
        if permission in FORBIDDEN_PERMISSIONS:
            errors.append(f"forbidden permission in merged manifest: {permission}")
        elif not permission.startswith(EXPECTED_PACKAGE + "."):
            errors.append(
                "unexpected third-party permission (update the allowlist in "
                f"scripts/check_merged_manifest.py if intentional): {permission}"
            )

    app = root.find("application")
    if app is None:
        errors.append("missing <application> element")
    else:
        if app.get(ANDROID + "allowBackup") != "false":
            errors.append("android:allowBackup must be false")
        for attribute in ("dataExtractionRules", "fullBackupContent"):
            if not app.get(ANDROID + attribute):
                errors.append(f"android:{attribute} is missing")

    if errors:
        print("PRIVACY GATE FAILED:")
        for error in errors:
            print(" -", error)
        return 1
    print("privacy gate OK: no network/ads/location/storage permissions, automatic backups disabled")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
