# @require: wumin_auto
"""Editable-field workflow with conservative guards."""

import time

import wumin_auto as auto
from wumin_auto import AccessibilityUnavailable


def main():
    try:
        if not auto.is_service_ready():
            auto.openAccessibilitySettings()
            print("Enable accessibility service and rerun.", flush=True)
            return

        field = auto.editable(True).findOne(timeout=1500)
        if field is None:
            print("No editable field on current screen. Open a search box or note app and rerun.", flush=True)
            return

        print("field:", field, "bounds:", field.bounds(), flush=True)
        if field.click():
            time.sleep(0.2)
            ok = field.setText("WuminPy automation input")
            print("setText:", ok, flush=True)
        else:
            print("click failed", flush=True)
        print("AUTO_FORM_WORKFLOW_OK", flush=True)
    except AccessibilityUnavailable as exc:
        print("ACCESSIBILITY_UNAVAILABLE:", exc, flush=True)


main()
