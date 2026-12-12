# @require: wumin_auto
"""Selectors, node details and safe gesture patterns."""

import json
import time

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def describe(node):
    return {
        "text": node.text(),
        "desc": node.desc(),
        "class": node.className(),
        "id": node.viewId(),
        "bounds": node.bounds(),
        "clickable": node.isClickable(),
        "scrollable": node.isScrollable(),
        "editable": node.isEditable(),
        "children": node.childCount(),
    }


def main():
    try:
        if not auto.is_service_ready():
            print("service not ready; opening settings", flush=True)
            auto.openAccessibilitySettings()
            return

        print("current:", auto.currentPackage(), auto.currentActivity(), flush=True)
        nodes = auto.clickable(True).find()[:8]
        print("clickable_count_sample:", len(nodes), flush=True)
        for index, node in enumerate(nodes):
            print("node[%s]:" % index, json.dumps(describe(node), ensure_ascii=False), flush=True)

        # Safe gestures: tiny scroll in the center area, then back to current screen.
        width, height = auto.getDeviceSize()
        auto.swipe(width // 2, int(height * 0.72), width // 2, int(height * 0.38), 250)
        time.sleep(0.3)
        print("after swipe package:", auto.currentPackage(), flush=True)

        target = auto.textContains("设置").findOne(timeout=800)
        if target:
            print("found text node:", json.dumps(describe(target), ensure_ascii=False), flush=True)
        else:
            print("no Chinese settings text node found; this is fine on other screens", flush=True)

        print("AUTO_QUERY_ACTIONS_OK", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
