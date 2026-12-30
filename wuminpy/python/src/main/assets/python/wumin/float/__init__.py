"""User-defined system overlays for ordinary scripts and UI pages.

    from wumin import floaty
    from wumin.ui import Text
    win = floaty.Window(Text("Hello"), x=80, y=300)
    win.show()

show() returns immediately. A standalone script pumps UI events after its
body returns, until its last window closes. An existing App owns its windows.
"""
from .window import (
    FloatApp, FloatWindow, Window, active, check_permission, close_all, hide_all,
    request_permission, run, show, show_all, windows,
)

App = FloatApp

__all__ = [
    "App", "FloatApp", "FloatWindow", "Window", "active", "check_permission",
    "close_all", "hide_all", "request_permission", "run", "show", "show_all", "windows",
]
