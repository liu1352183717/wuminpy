"""Clipboard helpers."""

from __future__ import annotations

from wumin.util.android import get_clip, set_clip


def copy(text: str, label: str = "text") -> None:
    set_clip(text, label)


def paste(default: str = "") -> str:
    return get_clip(default)
