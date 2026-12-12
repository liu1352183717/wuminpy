# @require: wumin_plugin
"""Network plugin example with timeout handling."""

import json
import urllib.error
import urllib.request

from wumin_plugin import export, on_activate, update_status


@on_activate
def activate(config):
    update_status(2, "network example ready")


@export
def fetch_text(url="https://example.com", timeout=8):
    request = urllib.request.Request(url, headers={"User-Agent": "WuminPy-plugin-example/1.0"})
    try:
        with urllib.request.urlopen(request, timeout=int(timeout)) as response:
            text = response.read(4096).decode("utf-8", errors="replace")
            return {"ok": True, "status": response.status, "text": text[:1000]}
    except urllib.error.URLError as exc:
        return {"ok": False, "error": repr(exc)}


@export
def fetch_json(url="https://httpbin.org/json", timeout=8):
    result = fetch_text(url, timeout)
    if not result.get("ok"):
        return result
    try:
        result["json"] = json.loads(result.pop("text"))
        return result
    except Exception as exc:
        return {"ok": False, "error": repr(exc)}


if __name__ == "__main__":
    print(fetch_text("https://example.com", 5), flush=True)
    print("TEST_NETWORK_PLUGIN_OK", flush=True)
