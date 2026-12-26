"""定时/事件触发器管理（存 /sdcard/PYScripts/triggers.json）。"""

from __future__ import annotations

import json

from wumin.bridge import JavaClass
from wumin.util.context import get_application_context

Facade = JavaClass("com.wumin.automation.scheduler.TriggerFacade")


def _ctx():
    return get_application_context()


def _loads(value):
    text = str(value.toString()) if hasattr(value, "toString") else str(value)
    return json.loads(text) if text else {}


def list_triggers() -> list:
    return _loads(Facade.listJson(_ctx())).get("triggers", [])


def add(script: str, type: str = "interval", value="3600", id: str | None = None,
        enabled: bool = True, event_filter: str = "") -> dict:
    """新增/更新触发器：type=interval(秒)/daily("08:00,18:30")/event("charging")。"""
    return _loads(Facade.add(_ctx(), str(script), str(type), str(value),
                             id or "", bool(enabled), event_filter or ""))


def remove(id: str) -> dict:
    return _loads(Facade.remove(_ctx(), str(id)))


def clear() -> dict:
    return _loads(Facade.clear(_ctx()))


def run(id: str) -> dict:
    return _loads(Facade.run(_ctx(), str(id)))
