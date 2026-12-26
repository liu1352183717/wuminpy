"""Wumin UI: unified declarative / imperative native Android UI for Python scripts.

Typical usage::

    from wumin.ui import App, Column, Text, Button, State

    count = State(0)

    @app
    def home():
        return Column(
            Text(count, text_size="24sp"),
            Button("+1", on_click=lambda: count.set(count.get() + 1)),
        )

    App(home).run()

The Android host Activity is ``com.wumin.ui.PythonUIActivity`` (process ``:ui_script``).
All UI work is executed on the Android main thread by a per-Activity host while the
script body runs on its own Python thread.
"""

from importlib import import_module

from .app import App, LifecycleEvent, run_ui
from .host import (
    UiBatch,
    UiHost,
    batch,
    dp,
    get_host,
    on_main_thread,
    post_to_main,
    reset_host,
    set_host,
    sp,
    sync_main,
)
from .props import (
    FILL_PARENT,
    GONE,
    INVISIBLE,
    MATCH,
    MATCH_PARENT,
    VISIBLE,
    WRAP,
    WRAP_CONTENT,
    PropDef,
    color_jint,
    dimension,
    lookup_prop,
    parse_color,
    register_widget_props,
    size_value,
    sp_value,
)
from .state import Computed, State, bind_value, derived, is_reactive, resolve_value
from .scope import (
    Scope,
    create_scope,
    current_scope,
    delay,
    interval,
    launch,
    on_cleanup,
    watch,
)
from .scheduler import Scheduler, get_scheduler, run_in_thread, sleep
from .theme import Theme, default_theme, get_theme, reapply_theme, set_theme, subscribe_theme
from .view import Widget, get_widget_by_key, register_widget_key
from .mount import MountJob, start_progressive_mount, DEFAULT_BUDGET_MS
from .component import Component

from .layouts import (
    Box,
    Card,
    Column,
    Divider,
    Frame,
    FrameLayout,
    HorizontalScroll,
    LinearLayoutBase,
    RelativeLayout,
    Row,
    Scroll,
    Spacer,
    Stack,
    VStack,
    HStack,
)
_LAZY_GROUPS = {
    ".dynamic": ("For", "Show", "for_list", "show"),
    ".anim": (
        "Animation",
        "AnimationSequence",
        "FadeTransition",
        "ScaleTransition",
        "SharedElementTransition",
        "SlideTransition",
        "Transition",
        "animation",
        "resolve_transition",
        "sequence",
    ),
    ".dialogs": (
        "alert",
        "bottom_sheet",
        "confirm",
        "date_picker",
        "popup_menu",
        "prompt",
        "show_alert",
        "snackbar",
        "time_picker",
        "toast",
    ),
    ".lazy": ("Grid", "GridList", "LazyColumn", "LazyGrid", "LazyList", "LazyTextList", "TextList"),
    ".native": ("NativeView",),
    ".controls": ("BottomNav", "NavigationRail", "SwipeRefresh", "Tabs", "ViewStub"),
    ".router": ("Page", "RouteHandle", "Router", "Scaffold", "bottom_bar", "fab", "page", "top_bar"),
    ".resources": ("R", "ScriptResources", "default_resources", "invalidate_resources"),
    ".xml": (
        "ResourceResolver",
        "XmlError",
        "find_by_id",
        "inflate",
        "load_resources_from_xml",
        "parse_xml",
        "register_type",
    ),
    ".widgets": (
        "Button",
        "CheckBox",
        "Checkbox",
        "Chip",
        "CircularProgress",
        "Dropdown",
        "EditText",
        "FloatingActionButton",
        "Image",
        "ImageButton",
        "ImageView",
        "Input",
        "PasswordInput",
        "Progress",
        "ProgressBar",
        "RatingBar",
        "RadioButton",
        "RadioGroup",
        "RichText",
        "SearchBar",
        "SeekBar",
        "Slider",
        "Spinner",
        "Switch",
        "Text",
        "TextView",
        "WebView",
        "NumberPicker",
    ),
}

_LAZY_EXPORTS = {
    name: (module, name) for module, names in _LAZY_GROUPS.items() for name in names
}
_LAZY_EXPORTS["register_widget"] = (".native", "register")


def __getattr__(name):
    spec = _LAZY_EXPORTS.get(name)
    if spec is None:
        raise AttributeError("module %r has no attribute %r" % (__name__, name))
    module_name, attr = spec
    module = import_module(module_name, __name__)
    value = getattr(module, attr)
    globals()[name] = value
    return value


def __dir__():
    return sorted(set(globals()) | set(__all__))


def diag_get():
    """Return a runtime diagnostics snapshot.

    Includes the native bridge diagnostics when built with
    ``WUMIN_BRIDGE_DIAG`` plus Python-side counts (tracked widgets, resource
    caches, host/scheduler state) that are always available.
    """
    result = {
        "native": {"available": False},
        "widgets_tracked": 0,
        "resources_cached": 0,
        "host_attached": False,
        "scheduler": {},
    }
    try:
        from . import build_stats as _stats
        result["ui"] = _stats.snapshot()
    except Exception:
        pass
    try:
        import javabridge

        request = getattr(javabridge, "diag_get", None)
        if request is not None:
            result["native"] = request()
        else:
            result["native"] = {
                "available": False,
                "reason": "built without WUMIN_BRIDGE_DIAG",
            }
    except Exception as exc:  # noqa: BLE001 - diagnostics must never crash UI
        result["native"] = {"available": False, "error": str(exc)}
    try:
        from . import view as _view

        result["widgets_tracked"] = len(_view._WIDGETS)
    except Exception as exc:  # noqa: BLE001
        result["widgets_error"] = str(exc)
    try:
        from . import resources as _resources

        result["resources_cached"] = len(_resources._CACHE)
    except Exception:
        pass
    try:
        from .host import get_host

        host = get_host()
        if host is not None:
            result["host_attached"] = True
            activity = getattr(host, "activity", None)
            result["host"] = {
                "activity": type(activity).__name__ if activity is not None else None,
                "is_main_thread": bool(host.is_main_thread()),
            }
    except Exception:
        pass
    try:
        from .scheduler import get_scheduler

        sched = get_scheduler()
        if sched is not None:
            result["scheduler"] = {
                "closed": bool(getattr(sched, "_closed", False)),
                "tasks": len(getattr(sched, "_tasks", ())),
            }
    except Exception:
        pass
    return result


def ui_snapshot(root=None):
    """Return a JSON-friendly snapshot of a Widget subtree (or top widgets)."""
    from .view import _WIDGETS

    if root is not None:
        return root.describe() if hasattr(root, "describe") else root
    roots = []
    for widget in list(_WIDGETS.values()):
        parent = getattr(widget, "_parent", None)
        if parent is None and getattr(widget, "_mounted", False):
            roots.append(widget.describe())
    return roots


def stats():
    """Return UI build statistics (widget types, text batch coverage/fallbacks)."""
    from . import build_stats as _stats
    return _stats.snapshot()


def reset_stats():
    """Reset UI build statistics."""
    from . import build_stats as _stats
    _stats.reset()

# Common aliases kept for old scripts (frozen legacy names).
LinearLayout = LinearLayoutBase
ScrollView = Scroll
ViewElement = Widget
UIApplication = App

__all__ = [
    "App",
    "LifecycleEvent",
    "UiHost",
    "UiBatch",
    "batch",
    "run_ui",
    "Widget",
    "MountJob",
    "start_progressive_mount",
    "DEFAULT_BUDGET_MS",
    "ViewElement",
    "UIApplication",
    "State",
    "Computed",
    "Scope",
    "create_scope",
    "current_scope",
    "on_cleanup",
    "Theme",
    "default_theme",
    "get_theme",
    "set_theme",
    "reapply_theme",
    "subscribe_theme",
    "Component",
    "derived",
    "bind_value",
    "is_reactive",
    "resolve_value",
    "PropDef",
    "register_widget_props",
    "lookup_prop",
    "MATCH_PARENT",
    "MATCH",
    "FILL_PARENT",
    "WRAP_CONTENT",
    "WRAP",
    "VISIBLE",
    "INVISIBLE",
    "GONE",
    "Column",
    "Row",
    "VStack",
    "HStack",
    "For",
    "Show",
    "show",
    "for_list",
    "Animation",
    "animation",
    "Transition",
    "FadeTransition",
    "SlideTransition",
    "ScaleTransition",
    "SharedElementTransition",
    "resolve_transition",
    "AnimationSequence",
    "sequence",
    "alert",
    "confirm",
    "show_alert",
    "toast",
    "bottom_sheet",
    "prompt",
    "popup_menu",
    "snackbar",
    "date_picker",
    "time_picker",
    "LazyList",
    "LazyColumn",
    "LazyGrid",
    "Grid",
    "GridList",
    "TextList",
    "LazyTextList",
    "NativeView",
    "register_widget",
    "Tabs",
    "BottomNav",
    "NavigationRail",
    "SwipeRefresh",
    "ViewStub",
    "inflate",
    "parse_xml",
    "find_by_id",
    "XmlError",
    "ResourceResolver",
    "load_resources_from_xml",
    "register_type",
    "R",
    "ScriptResources",
    "default_resources",
    "invalidate_resources",
    "diag_get",
    "ui_snapshot",
    "stats",
    "reset_stats",
    "Router",
    "Page",
    "RouteHandle",
    "Scaffold",
    "page",
    "top_bar",
    "bottom_bar",
    "fab",
    "Stack",
    "Box",
    "Frame",
    "FrameLayout",
    "LinearLayout",
    "RelativeLayout",
    "Scroll",
    "ScrollView",
    "HorizontalScroll",
    "Card",
    "Spacer",
    "Divider",
    "Text",
    "TextView",
    "Button",
    "FloatingActionButton",
    "Input",
    "EditText",
    "PasswordInput",
    "Image",
    "ImageView",
    "ImageButton",
    "CheckBox",
    "Checkbox",
    "Chip",
    "Dropdown",
    "Spinner",
    "Switch",
    "SeekBar",
    "Slider",
    "Progress",
    "ProgressBar",
    "CircularProgress",
    "RadioButton",
    "RadioGroup",
    "RatingBar",
    "NumberPicker",
    "RichText",
    "SearchBar",
    "WebView",
    "get_widget_by_key",
    "register_widget_key",
    "get_host",
    "set_host",
    "reset_host",
    "post_to_main",
    "on_main_thread",
    "sync_main",
    "dp",
    "sp",
    "parse_color",
    "color_jint",
    "dimension",
    "size_value",
    "sp_value",
    "interval",
    "delay",
    "launch",
    "watch",
    "sleep",
    "run_in_thread",
    "Scheduler",
    "get_scheduler",
]
