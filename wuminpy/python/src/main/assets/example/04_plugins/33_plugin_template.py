# @require: wumin_plugin
"""Minimal plugin template.

Copy this file as a plugin entry script and replace the exported functions.
"""

import time

from wumin_plugin import PluginBridge, export, on_activate, on_deactivate, on_event, on_tick, send_event, update_status, wait_forever


started_at = 0.0
ticks = 0


@on_activate
def activate(config):
    global started_at
    started_at = time.time()
    update_status(2, "running")
    send_event("plugin.ready", {"pluginId": PluginBridge.getPluginId(), "config": config or {}})


@on_deactivate
def deactivate():
    update_status(3, "stopped")


@on_event
def event(event_type, data):
    print("event:", event_type, data, flush=True)


@export
def ping(message="ping"):
    return {"pong": message, "pluginId": PluginBridge.getPluginId(), "uptime": round(time.time() - started_at, 1)}


@export
def add(a=0, b=0):
    return {"result": a + b}


@on_tick
def tick():
    global ticks
    ticks += 1
    if ticks % 30 == 0:
        update_status(2, "running %ss" % int(time.time() - started_at))


if __name__ == "__main__":
    print("Plugin template loaded. In plugin host, call wait_forever().", flush=True)
    # wait_forever()
