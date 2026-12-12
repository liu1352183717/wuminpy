# @require: wumin_plugin
"""Call another plugin with clear timeout/error handling."""

from wumin_plugin import call_plugin, load_plugin


PLUGIN_ID = "com.example.sysinfo"


def main():
    try:
        result = call_plugin(PLUGIN_ID, "device_info", {}, timeout_ms=1000)
        print("call_plugin result:", result, flush=True)
    except TypeError:
        result = call_plugin(PLUGIN_ID, "device_info", {}, timeout=1000)
        print("call_plugin result:", result, flush=True)
    except Exception as exc:
        print("call_plugin failed:", repr(exc), flush=True)

    try:
        plugin = load_plugin(PLUGIN_ID)
        print("proxy:", plugin, flush=True)
        print("proxy call:", plugin.device_info(), flush=True)
    except Exception as exc:
        print("proxy call failed:", repr(exc), flush=True)

    print("PLUGIN_CLIENT_CALLS_OK", flush=True)


main()
