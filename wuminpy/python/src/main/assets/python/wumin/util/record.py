"""操作录制：开始/停止/状态（停止时生成脚本）。"""

from __future__ import annotations

import json

from wumin.bridge import JavaClass
from wumin.util.context import get_application_context

Recorder = JavaClass("com.wumin.automation.Recorder")


def _loads(value):
    text = str(value.toString()) if hasattr(value, "toString") else str(value)
    return json.loads(text) if text else {}


def start(name: str = "") -> str:
    """开始录制，返回录制文件路径。"""
    return str(Recorder.start(get_application_context(), str(name)))


def stop() -> dict:
    """停止录制并生成 Python 脚本。"""
    return _loads(Recorder.stop(get_application_context()))


def status() -> dict:
    return _loads(Recorder.status())


def is_recording() -> bool:
    return bool(Recorder.isRecording())
