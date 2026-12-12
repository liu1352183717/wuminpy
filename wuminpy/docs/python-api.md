# Python API Boundary

This document describes the Python packages scripts should use and how those
packages behave when building standalone APKs.

## Packages

| Package | Scope | Purpose |
| --- | --- | --- |
| `wumin` | common | Java bridge, context helpers, Android utilities, proxies, files, intents, clipboard. |
| `wumin.context` | common | Unified Android `Context` / `Activity` / UI-thread access. |
| `wumin_ui` | common UI | UI script widgets, layouts, lifecycle, dialogs, and floating windows. |
| `wumin_auto` | template-safe optional Python package | Accessibility operation API: status, selectors, node query, click, gesture, input, scroll, wait. |
| `wumin_plugin` | template-safe optional Python package | Plugin bridge API. |
| `wumin_ai` | host-only | AI agent package. It must not be packaged into standalone APKs. |
| `wumin_auto_inspector` | host-only | Floating accessibility node inspector/debug UI. It must not be packaged into standalone APKs. |
| `wumin_auto.inspector` | host-only legacy import | Rejected during standalone packaging. Use `wumin_auto_inspector` only in the main app. |

`wumin_ui` is a top-level package. Do not use the old `wumin.pyui` path.

## Context API

Recommended imports:

```python
from wumin.context import (
    get_application_context,
    get_current_activity,
    require_current_activity,
    is_ui_script,
    get_current_context,
    run_on_ui_thread,
    show_toast,
)
```

Normal scripts do not have an Activity. Use the application context:

```python
from wumin.context import get_application_context, show_toast

ctx = get_application_context()
show_toast("script started")
```

UI scripts can require the current Activity:

```python
from wumin.context import require_current_activity

activity = require_current_activity()
```

or:

```python
from wumin_ui.activity import get_current_activity

activity = get_current_activity()
```

## UI Thread

Android View operations must run on the main thread:

```python
from wumin.context import run_on_ui_thread

def update_ui():
    pass

run_on_ui_thread(update_ui)
```

`run_on_ui_thread` prefers the current Activity when available and falls back to
a main-looper `Handler` for normal scripts.

## UI App

The recommended UI script entry uses the top-level `wumin_ui` API:

```python
from wumin.context import show_toast
from wumin_ui import App, Button, Text, VStack

app = App()

@app
def page():
    return VStack(
        Text("Hello WuminPy").text_size(22),
        Button("Click me", on_click=lambda _view: show_toast("Clicked")),
    ).padding(24).fill()

app.run()
```

Prefer building one `State` per value and passing it directly to controls:

```python
from wumin_ui import App, Input, Slider, State, Text, VStack

app = App()


@app
def page():
    query = State("")
    volume = State(30)

    return VStack(
        Input(query, hint="Search").fill_width(),
        Text(query, fmt=lambda value: "Query: %s" % value),
        Slider(max=100, progress=volume).fill_width(),
        Text(volume, fmt=lambda value: "Volume: %s" % value),
    ).padding(24).fill()


app.run()
```

### Editor completion and type hints

`wumin_ui` ships `.pyi` stubs and a `py.typed` marker. Python language
servers can therefore complete fluent calls such as `Text(...).text_size()`,
layout methods, `State` bindings, and event callback parameters without
importing Android classes on a desktop machine.

Dimensions passed to `size()`, `padding()`, `margin()`, card radius, layout
heights, and floating-window coordinates use density-independent pixels (dp).
`text_size()` uses scaled pixels (sp), so layouts remain consistent across
different Android screen densities.

The mobile editor also provides ready-to-insert current API snippets for an
app skeleton, layouts, state binding, cards, lists, dialogs, and lifecycle
callbacks. The VS Code extension exposes the corresponding `wumin-ui-*`
snippets.

For changing lists, pass a stable key so unchanged item views can be reused:

```python
For(
    products,
    product_card,
    key=lambda product: product["id"],
)
```

Use `DrawerLayout(content, sidebar)` for native drawer animation and scrim,
and `FloatingActionButton` for a circular in-app action button. For long
title/subtitle lists, prefer the Java-bound `LazyTextList` fast path:

```python
LazyTextList(
    items,
    title=lambda item: item["title"],
    subtitle=lambda item: item["summary"],
).fill().weight(1)
```

`LazyTextList` precomputes the displayed strings when data changes. Scrolling
does not call Python for each visible row. Use `LazyColumn` only when each row
needs a custom or interactive view tree; provide a stable `key` and `update`
callback there so RecyclerView can reuse existing views.

UI observers registered through `State`, `Computed`, `For`, and binding methods
are coalesced into the next UI frame. `State.value` updates immediately, but
visual changes are applied once after the current event callback returns.

### UI examples by complexity

The runnable examples under `python/src/main/assets/example/02_ui` are ordered
so users can copy one small idea at a time:

| Example | Focus |
| --- | --- |
| `38_ui_hello_card.ui.py` | Minimal polished card and click action |
| `39_ui_profile_card.ui.py` | Reusable profile layout with actions |
| `40_ui_color_theme.ui.py` | Centralized colors and visual tokens |
| `41_ui_reactive_dashboard.ui.py` | `State`, `Computed`, and live metrics |
| `42_ui_searchable_list.ui.py` | Two-way input binding and filtered `For` |
| `43_ui_settings_panel.ui.py` | Switch, slider, progress, and summaries |
| `44_ui_multi_step_form.ui.py` | Stateful form validation and rerendering |
| `45_ui_component_gallery.ui.py` | Copyable gallery of common controls |
| `46_ui_task_workspace.ui.py` | Full multi-page workspace with navigation, CRUD, filters, derived metrics, and settings |
| `47_ui_main_app_home.ui.py` | Main-app shell with drawer sidebar, floating action button, home, explore, inbox, profile, bottom navigation, search, and cards |
| `48_ui_lazy_list.ui.py` | RecyclerView-backed lazy list with visible-item creation, recycling, and incremental loading |

Every file is a complete `.ui.py` script. Start with `38_ui_hello_card.ui.py`,
then move to the first example that matches the interaction you need. Use
`46_ui_task_workspace.ui.py` for a multi-page tool workspace, or
`47_ui_main_app_home.ui.py` for a consumer-app style home shell. The device
runner can execute the gallery set with:

```text
python tools/wuminpy_test_runner.py ui-gallery
```

`wumin_ui.app.UIApplication` remains available only for compatibility with the
older builder style. New UI scripts should use `App`:

```python
from wumin_ui.app import UIApplication
from wumin_ui.widgets import Button

app = UIApplication()

def build(activity, app):
    button = Button(activity)
    button.text("Click")
    return button

app.build(build)
```

## Java Bridge

Call Java classes directly:

```python
from wumin.bridge import JavaClass

Build = JavaClass("android.os.Build")
print(Build.MODEL)
```

Implement Java interfaces:

```python
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

OnClickListener = JavaClass("android.view.View$OnClickListener")

class Listener(OnClickListener, metaclass=JavaProxyMeta):
    def onClick(self, view):
        print("clicked", view)
```

## Packaging Dependencies

Use `# @require:` when a script uses modules the analyzer cannot discover from
static imports:

```python
# @require: requests, wumin_auto
```

Host-only packages are rejected during standalone packaging even when declared
with `# @require:`:

```python
# @require: wumin_ai
```

Literal dynamic imports are detected:

```python
import importlib

importlib.import_module("requests")
```

Non-literal dynamic imports may require manual package selection or full Python
runtime packaging:

```python
name = "requests"
__import__(name)
```
