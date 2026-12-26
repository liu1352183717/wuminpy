# @require: wumin.plugin
"""System information plugin example."""

from wumin.util import android, device
from wumin.plugin import PluginBridge, export, on_activate, update_status


@on_activate
def activate(config):
    update_status(2, "sysinfo example ready")


@export
def device_info():
    info = device.info()
    info["pluginId"] = PluginBridge.getPluginId()
    return info


@export
def app_info():
    return {
        "package": android.package_name(),
        "sdk": android.sdk_int(),
        "overlay": android.can_draw_overlays(),
    }


if __name__ == "__main__":
    print("device:", device_info(), flush=True)
    print("app:", app_info(), flush=True)
    print("TEST_SYSINFO_PLUGIN_OK", flush=True)
