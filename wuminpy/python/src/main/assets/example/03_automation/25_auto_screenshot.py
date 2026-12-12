# @require: wumin_auto
"""Take an accessibility-backed screenshot and verify the returned path."""

import os

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def main():
    try:
        if not auto.is_service_ready():
            auto.openAccessibilitySettings()
            print("Enable accessibility service and rerun.", flush=True)
            return

        save_path = auto.takeScreenshot()
        print("screenshot:", save_path, flush=True)
        if save_path and os.path.exists(save_path):
            print("size:", os.path.getsize(save_path), flush=True)
            print("AUTO_SCREENSHOT_OK", flush=True)
        else:
            print("AUTO_SCREENSHOT_FAILED", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
