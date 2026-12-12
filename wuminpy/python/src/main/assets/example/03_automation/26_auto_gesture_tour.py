"""Accessibility gesture tour: current app, swipe, home and back."""

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def main():
    try:
        if not auto.is_service_ready():
            auto.openAccessibilitySettings()
            print("Enable accessibility service and rerun.", flush=True)
            return

        print("package:", auto.currentPackage(), flush=True)
        print("activity:", auto.currentActivity(), flush=True)
        print("size:", auto.getDeviceSize(), flush=True)

        auto.swipe(0.5, 0.7, 0.5, 0.3, duration=500)
        auto.home()
        auto.back()
        print("AUTO_GESTURE_TOUR_OK", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
