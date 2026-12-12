"""Find a clickable node and click it if present."""

import json

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def main():
    try:
        if not auto.is_service_ready():
            auto.openAccessibilitySettings()
            print("Enable accessibility service and rerun.", flush=True)
            return

        node = auto.clickable(True).enabled(True).findOne(timeout=1500)
        if node is None:
            print("No clickable node found on current screen.", flush=True)
            return

        print(
            "found:",
            json.dumps(
                {
                    "text": node.text(),
                    "desc": node.desc(),
                    "view_id": node.viewId(),
                    "bounds": node.bounds(),
                },
                ensure_ascii=False,
            ),
            flush=True,
        )
        print("clicked:", node.click(), flush=True)
        print("AUTO_FIND_AND_CLICK_OK", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
