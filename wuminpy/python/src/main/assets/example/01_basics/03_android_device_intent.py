"""Android convenience APIs: device info, clipboard, settings and intents."""

import json

from wumin.util import android, clipboard, device, intent


def main():
    print("package:", android.package_name(), flush=True)
    print("sdk:", android.sdk_int(), flush=True)
    print("screen:", device.screen_size(), "density:", device.density(), flush=True)
    print("battery:", device.battery_level(), "charging:", device.is_charging(), flush=True)
    print("device_info:", json.dumps(device.info(), ensure_ascii=False), flush=True)

    clipboard.copy("Hello from WuminPy", label="example")
    print("clipboard:", clipboard.paste("<empty>"), flush=True)

    print("overlay_allowed:", android.can_draw_overlays(), flush=True)
    print("missing notification permission:", android.missing_permissions(android.POST_NOTIFICATIONS), flush=True)

    # Intent builders are safe to create. Uncomment start calls when you want UI navigation.
    print("app settings intent:", intent.app_settings(android.package_name()), flush=True)
    # intent.open_uri("https://example.com")
    # android.open_accessibility_settings()

    android.toast("Device API example finished")
    print("ANDROID_DEVICE_INTENT_OK", flush=True)


main()
