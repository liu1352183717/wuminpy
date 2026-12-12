# @require: wumin_plugin
"""Plugin lifecycle, event bus, exported RPC and tick callbacks."""

import json
import time

from wumin_plugin import (
    PluginBridge,
    call_plugin,
    export,
    on_activate,
    on_call,
    on_deactivate,
    on_event,
    on_tick,
    send_event,
    update_status,
)


state = {"started_at": 0.0, "ticks": 0}


@on_activate
def activate(config):
    state["started_at"] = time.time()
    print("activate:", json.dumps(config or {}, ensure_ascii=False), flush=True)
    update_status(2, "example plugin activated")
    send_event("example.plugin.ready", {"pluginId": PluginBridge.getPluginId()})


@on_deactivate
def deactivate():
    uptime = time.time() - state["started_at"] if state["started_at"] else 0
    print("deactivate uptime=%.1fs" % uptime, flush=True)
    update_status(3, "example plugin stopped")


@on_event
def handle_event(event_type, data):
    print("event:", event_type, data, flush=True)
    if event_type == "example.plugin.ping":
        send_event("example.plugin.pong", {"from": PluginBridge.getPluginId()})


@on_call
def fallback_call(method, params):
    return {"handled_by": "fallback", "method": method, "params": params or {}}


@export
def ping(message="ping"):
    return {"pong": message, "pluginId": PluginBridge.getPluginId()}


@export(name="add_numbers")
def add(a=0, b=0):
    return {"a": a, "b": b, "result": a + b}


@on_tick
def heartbeat():
    state["ticks"] += 1
    if state["ticks"] <= 3:
        print("tick:", state["ticks"], flush=True)


print("Plugin decorators registered.", flush=True)
try:
    print("missing plugin call:", call_plugin("__missing__", "ping", {}, timeout_ms=300), flush=True)
except TypeError:
    print("missing plugin call:", call_plugin("__missing__", "ping", {}, timeout=300), flush=True)
except Exception as exc:
    print("expected call failure:", repr(exc), flush=True)

for _ in range(3):
    heartbeat()
    time.sleep(0.1)

print("PLUGIN_SDK_OK", flush=True)
