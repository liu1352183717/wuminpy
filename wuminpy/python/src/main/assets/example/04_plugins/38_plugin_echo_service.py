# @require: wumin_plugin
"""Minimal exported RPC echo service."""

from wumin_plugin import PluginBridge, export, on_activate, on_tick, update_status


state = {"calls": 0}


@on_activate
def activate(config):
    update_status(2, "echo service ready")


@export
def echo(message="hello", times=1):
    state["calls"] += 1
    return {
        "pluginId": PluginBridge.getPluginId(),
        "message": str(message),
        "repeated": [str(message) for _ in range(max(0, min(int(times), 5)))],
        "calls": state["calls"],
    }


@export
def stats():
    return {"calls": state["calls"]}


@on_tick
def tick():
    if state["calls"] == 0:
        print("echo service waiting", flush=True)


if __name__ == "__main__":
    print("echo:", echo("hello", 2), flush=True)
    print("stats:", stats(), flush=True)
    print("PLUGIN_ECHO_SERVICE_OK", flush=True)
