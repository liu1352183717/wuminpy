"""wumin.float —— 系统悬浮窗（TYPE_APPLICATION_OVERLAY）宿主。

只做一件事：把你写的 wumin.ui Widget 显示成系统悬浮窗。窗口的外观和交互（标题栏、关闭
按钮、拖动区……）全部由用户的 Widget 实现，框架不额外塞 chrome。

::

    import wumin.float as floaty
    from wumin.ui import Column, Text, Button

    if not floaty.check_permission():
        floaty.request_permission()

    win = floaty.show(lambda: Column(Text("悬浮内容")), x=80, y=300)
    win.close()

公开 API: ``check_permission`` / ``request_permission`` / ``show`` / ``FloatWindow`` /
``close_all`` / ``active``。
"""

from .window import (
    FloatApp,
    FloatWindow,
    active,
    check_permission,
    close_all,
    request_permission,
    run,
    show,
)

App = FloatApp

__all__ = [
    "App",
    "FloatApp",
    "FloatWindow",
    "active",
    "check_permission",
    "close_all",
    "request_permission",
    "run",
    "show",
]
