# @require: wumin_auto
"""Check WuminPy accessibility automation status."""

import json

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def main():
    print("service_ready:", auto.is_service_ready(), flush=True)
    try:
        status = auto.checkAccessibility()
        print("status:", json.dumps(status, ensure_ascii=False), flush=True)
        if not status.get("service_running"):
            print("Accessibility service is not running. Opening settings.", flush=True)
            auto.openAccessibilitySettings()
            return
        print("package:", auto.currentPackage(), flush=True)
        print("activity:", auto.currentActivity(), flush=True)
        print("device_size:", auto.getDeviceSize(), flush=True)
        auto.toast("wumin_auto ready")
        print("AUTO_STATUS_OK", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
