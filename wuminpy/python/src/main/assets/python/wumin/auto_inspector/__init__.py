"""
Host-only accessibility node inspector.

This package depends on the main app including the auto-inspector Java module.
It is intentionally not available in standalone template APKs.
"""

from wumin.auto.client import client


def start():
    res = client.send_cmd({"action": "start_inspector"})
    return res.get("status") == "ok"


def stop():
    res = client.send_cmd({"action": "stop_inspector"})
    return res.get("status") == "ok"


def is_active():
    try:
        res = client.send_cmd({"action": "is_inspector_active"})
        return res.get("status") == "ok" and bool(res.get("active"))
    except Exception:
        return False


__all__ = ["start", "stop", "is_active"]
