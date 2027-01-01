#!/usr/bin/env python3
"""Privacy gate for the Gadgetbridge + LocalWatch downstream app.

Inspects the *merged* Android manifest (upstream Gadgetbridge + LocalWatch +
all dependencies) and fails if:

* android.permission.INTERNET (real network sockets) or the advertising ID
  permission (AD_ID) appears;
* any sensitive permission stripped by the LocalWatch trim (SMS, call log,
  phone state, calls, contacts, calendar, location, camera, overlay, media
  content control) comes back;
* a notification listener or accessibility service component is declared
  again (these make Play Protect hard-block internet-sideloaded APKs);
* any permission appears that is not in the upstream Gadgetbridge mainline
  allowlist below (so neither LocalWatch nor a new dependency can silently add
  permissions);
* automatic backups are enabled (android:allowBackup must be "false");
* the LocalWatch launcher activity is missing.

`ACCESS_NETWORK_STATE` and `nodomain.freeyourgadget.internethelper.INTERNET` are
upstream Gadgetbridge permissions (connectivity checks and binding to the
optional, separate Internet Helper app); they do not grant network sockets.

Usage: python3 scripts/check_merged_manifest.py [path-to-merged-manifest]
"""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
EXPECTED_PACKAGE = "org.localwatch.app"
LOCALWATCH_ACTIVITY = "org.localwatch.app.MainActivity"
DEFAULT_MANIFEST = (
    "app/build/intermediates/merged_manifest/mainlineDebug/processMainlineDebugMainManifest/AndroidManifest.xml"
)

FORBIDDEN_PERMISSIONS = {
    "android.permission.INTERNET",
    "com.google.android.gms.permission.AD_ID",
    # Sensitive permissions stripped by the LocalWatch manifest trim
    "android.permission.RECEIVE_SMS",
    "android.permission.SEND_SMS",
    "android.permission.READ_CALL_LOG",
    "android.permission.PROCESS_OUTGOING_CALLS",
    "android.permission.CALL_PHONE",
    "android.permission.ANSWER_PHONE_CALLS",
    "android.permission.READ_PHONE_STATE",
    "android.permission.READ_CONTACTS",
    "android.permission.READ_CALENDAR",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.CAMERA",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.MEDIA_CONTENT_CONTROL",
}

# Upstream Gadgetbridge mainline permissions that remain after the LocalWatch trim.
# Sensitive permissions not needed for watch sync/health analysis (SMS, call log, phone
# state, calls, contacts, calendar, location, camera, overlays, media content control) are
# removed from the merged manifest with tools:node="remove" and are NOT allowed here.
ALLOWED_PERMISSIONS = {
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_NOTIFICATION_POLICY",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.REQUEST_COMPANION_RUN_IN_BACKGROUND",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
    "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
    "android.permission.SCHEDULE_EXACT_ALARM",
    "android.permission.USE_FULL_SCREEN_INTENT",
    "android.permission.VIBRATE",
    "android.permission.WAKE_LOCK",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "app.comaps.fdroid.permission.READ_NAVIGATION_DATA",
    "app.comaps.google.permission.READ_NAVIGATION_DATA",
    "app.comaps.permission.READ_NAVIGATION_DATA",
    "com.termux.permission.RUN_COMMAND",
    "cyanogenmod.permission.ACCESS_WEATHER_MANAGER",
    "cyanogenmod.permission.READ_WEATHER",
    "lineageos.permission.ACCESS_WEATHER_MANAGER",
    "lineageos.permission.READ_WEATHER",
    "me.hackerchick.catima.debug.READ_CARDS",
    "me.hackerchick.catima.READ_CARDS",
    "org.localwatch.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "nodomain.freeyourgadget.internethelper.INTERNET",
    "nz.eloque.foss_wallet.dev.READ_CARDS",
    "nz.eloque.foss_wallet.READ_CARDS",
    "org.omnirom.omnijaws.READ_WEATHER",
}
ALLOWED_HEALTH_PREFIX = "android.permission.health.WRITE_"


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
    print(f"merged manifest: {len(permissions)} permission entries")
    for permission in sorted(set(permissions)):
        if permission in FORBIDDEN_PERMISSIONS:
            errors.append(f"forbidden permission in merged manifest: {permission}")
        elif permission.startswith(ALLOWED_HEALTH_PREFIX):
            continue  # Health Connect write permissions declared by upstream Gadgetbridge
        elif permission not in ALLOWED_PERMISSIONS:
            errors.append(
                "permission outside the upstream Gadgetbridge allowlist: "
                f"{permission} (update scripts/check_merged_manifest.py only if intentional)"
            )

    app = root.find("application")
    if app is None:
        errors.append("missing <application> element")
    else:
        if app.get(ANDROID + "allowBackup") != "false":
            errors.append("android:allowBackup must be false")
        activities = [
            element.get(ANDROID + "name", "")
            for element in app.findall("activity")
        ]
        if LOCALWATCH_ACTIVITY not in activities:
            errors.append(f"LocalWatch activity missing from manifest: {LOCALWATCH_ACTIVITY}")
        # Play Protect hard-blocks internet-sideloaded apps declaring NOTIFICATION_LISTENER
        # or ACCESSIBILITY services: make sure no service/activity requires them.
        for tag in ("service", "activity"):
            for component in app.findall(tag):
                component_permission = component.get(ANDROID + "permission", "")
                if component_permission in (
                    "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
                    "android.permission.BIND_ACCESSIBILITY_SERVICE",
                ):
                    errors.append(
                        f"forbidden sensitive component permission on {tag} "
                        f"{component.get(ANDROID + 'name')}: {component_permission}"
                    )
        launchers = []
        for activity in app.findall("activity"):
            for intent_filter in activity.findall("intent-filter"):
                actions = {element.get(ANDROID + "name") for element in intent_filter.findall("action")}
                categories = {element.get(ANDROID + "name") for element in intent_filter.findall("category")}
                if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
                    launchers.append(activity.get(ANDROID + "name", ""))
        if launchers != [LOCALWATCH_ACTIVITY]:
            errors.append(f"expected exactly one launcher activity ({LOCALWATCH_ACTIVITY}), found: {launchers}")

    if errors:
        print("PRIVACY GATE FAILED:")
        for error in errors:
            print(" -", error)
        return 1
    print(
        "privacy gate OK: no INTERNET socket permission, no AD_ID, no permission outside the "
        "upstream Gadgetbridge allowlist, automatic backups disabled, LocalWatch activity present"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
