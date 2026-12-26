# @require: wumin.plugin
"""Clipboard plugin service with read/write/clear exports."""

from wumin.util import clipboard
from wumin.plugin import PluginBridge, export, on_activate, update_status


@on_activate
def activate(config):
    update_status(2, "clipboard service ready")


@export
def read(default=""):
    return {"value": clipboard.paste(default)}


@export
def write(text):
    clipboard.copy(str(text), label="plugin")
    return {"written": str(text)}


@export
def clear():
    clipboard.copy("", label="plugin")
    return {"cleared": True}


if __name__ == "__main__":
    print("pluginId:", PluginBridge.getPluginId(), flush=True)
    print("write:", write("hello from plugin"), flush=True)
    print("read:", read(), flush=True)
    print("clear:", clear(), flush=True)
    print("PLUGIN_CLIPBOARD_SERVICE_OK", flush=True)
