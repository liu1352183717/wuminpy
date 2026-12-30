> 新版统一 UI 入口：`from wumin.ui import App, Page, ...`（声明式 / with 上下文 / XML / 路由 / 原生 View 包装），
> 详见后续章节；旧的 `wumin_ui2` 已删除。

# Python API Boundary

This document describes the Python packages scripts should use and how those
packages behave when building standalone APKs.

## Packages

| Package | Scope | Purpose |
| --- | --- | --- |
| `wumin` | common | Java bridge, context helpers, Android utilities, proxies, files, intents, clipboard. |
| `wumin.util.context` | common | Unified Android `Context` / `Activity` / UI-thread access. |
| `wumin.ui` | common UI | UI script widgets, layouts, lifecycle, dialogs, and floating windows. |
| `wumin.auto` | template-safe optional Python package | Accessibility operation API: status, selectors, node query, click, gesture, input, scroll, wait. |
| `wumin.plugin` | template-safe optional Python package | Plugin bridge API. |
| `wumin.ai` | host-only | AI agent package. It must not be packaged into standalone APKs. |
| `wumin.auto_inspector` | host-only | Floating accessibility node inspector/debug UI. It must not be packaged into standalone APKs. |
| `wumin.auto.inspector` | host-only legacy import | Rejected during standalone packaging. Use `wumin.auto_inspector` only in the main app. |

`wumin.ui` is a top-level package. Do not use the old `wumin.pyui` path.

## Context API

Recommended imports:

```python
from wumin.util.context import (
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
from wumin.util.context import get_application_context, show_toast

ctx = get_application_context()
show_toast("script started")
```

UI scripts can require the current Activity:

```python
from wumin.util.context import require_current_activity

activity = require_current_activity()
```

or:

```python
from wumin.ui.activity import get_current_activity

activity = get_current_activity()
```

## UI Thread

Android View operations must run on the main thread:

```python
from wumin.util.context import run_on_ui_thread

def update_ui():
    pass

run_on_ui_thread(update_ui)
```

`run_on_ui_thread` prefers the current Activity when available and falls back to
a main-looper `Handler` for normal scripts.

## UI App

The recommended UI script entry uses the top-level `wumin.ui` API:

```python
from wumin.util.context import show_toast
from wumin.ui import App, Button, Text, VStack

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
from wumin.ui import App, Input, Slider, State, Text, VStack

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

`wumin.ui` ships its Python sources directly and no longer carries `.pyi` type
stubs. The bridge modules (`wumin.bridge`, `wumin.proxy`, `wumin.jtypes`,
`wumin.javaerror`) are compiled into `libwuminpy.so`, so their bridge stubs
(`__init__.pyi`, `bridge.pyi`, `proxy.pyi`, `jtypes.pyi`, `javaerror.pyi`) are
kept in the package for editor and static-analysis support. Editor completion
for UI comes from the bundled sources and the built-in current-API snippets.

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
so users can copy one small idea at a time (01–56). The list starts with single
widgets and layouts, moves through reactive state, lists, navigation and
dialogs, and ends with complete mini apps:

| Range | Focus |
| --- | --- |
| `01`–`04` | Basic layouts, RelativeLayout rules, cards and theme tokens |
| `05`–`10` | Scrolling, text styles, rich text, buttons, images |
| `11`–`14` | Inputs, sliders/progress, toggles, pickers |
| `15`–`21` | `Show`, `For`, lazy lists/grids, templates, search, retained inputs |
| `22`–`29` | Router navigation, guards, Scaffold/Drawer, bottom nav, tabs, rail, SwipeRefresh, ViewStub |
| `30`–`32` | Dialogs, date/time pickers, bottom sheet and popup menu |
| `33`–`37` | Search filter, persisted todo list, theme toggle, `Component`, animation |
| `38`–`44` | Route transitions, XML layout, native view, async tasks, lifecycle, Scope timers, WebView |
| `45`–`52` | Form validation, multi-page settings, stopwatch, calculator, async jobs, list selection, tabbed pages, file manager |
| `53`–`56` | Animation sequence, undo Snackbar, concurrent progress, mini shop with router + cart |

Every file is a complete `.ui.py` script. Start with `01_hello_world.ui.py`,
then move to the first example that matches the interaction you need. For a
multi-page app see `22_router_navigation.ui.py`, `46_settings_pages.ui.py` or
`56_shop_app.ui.py`.

`wumin.ui.app.UIApplication` remains available only for compatibility with the
older builder style. New UI scripts should use `App`:

```python
from wumin.ui.app import UIApplication
from wumin.ui.widgets import Button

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

Java classes also support normal import syntax. `from java.lang import X` returns the
real `JavaClass` (constructors, static members and `isinstance` work), and nested
classes accept dotted names or `$`:

```python
from java.lang import StringBuilder
from android.os import Build
from android.os.Build import VERSION

sb = StringBuilder("ab")
assert isinstance(sb, StringBuilder)
print(VERSION.SDK_INT)
print(JavaClass("android.os.Build.VERSION") is Build.VERSION)  # True
```

`import java.lang.StringBuilder as SB` yields a module proxy that is still callable and
accepted by `isinstance`; use `from ... import` to get the class itself. Imports cover
`android`, `java`, `javax`, `dalvik` and `com` roots by default.

Implement Java interfaces:

```python
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

OnClickListener = JavaClass("android.view.View$OnClickListener")

class Listener(OnClickListener, metaclass=JavaProxyMeta):
    def onClick(self, view):
        print("clicked", view)
```

A proxy stays registered until its script ends or you release it. If you are
finished with a listener before the script ends, detach it from the Java
component and call `javabridge.release_object(listener.__proxy__.ref)`.
The proxy and its Java superclass share one native handle. Pass that handle
directly. Its printed representation is for diagnostics only: the current
`_JniObject` holder looks like `<_JniObject ... live>`, or `released` after
release. The bridge no longer produces legacy `OBJREF:...` or `PYREF:...`
reference strings; even `"OBJREF:NULL"` is an ordinary literal string, not a
reference, and passing it to `release_object` releases nothing. Use `None` for
Java null. Callback IDs are process-local integers and expire when the proxy is released.
Releasing it also unregisters the Python callback. A later Java notification
returns the Java default value without calling the released listener.

Proxy notes:

- Python classes may extend another proxy class (for example `BaseView(View)`,
  `CustomButton(BaseView)`); the bridge resolves the real Java superclass/interfaces
  along the Python MRO and merges overridden methods from every Python layer.
- Assigning to a Java field on a proxy (`p.x = 9`) writes the Java field; Python-only
  attributes stay on the Python instance. Internal attributes such as `__proxy__`,
  `_java_super` and `_py_ref` are written directly.
- Callback dispatch checks instance-level method overrides first, then cached class
  methods validated against a class method version; replacing a class method takes
  effect for later Java callbacks.
- `JavaObject.ref` is read-only after construction (assignment, re-calling `__init__` and
  `del obj.ref` all raise `AttributeError`); `javaObj == "text"` is `False`
  (use `str(javaObj) == "text"` explicitly).
- `isinstance` checks the Python proxy hierarchy first (so `Child(Base)` instances match
  `Base`), then falls back to Java type checks for real `JavaClass` handles/interfaces.
- Java field descriptors on proxy classes take precedence over same-named Python class
  attributes; plain Python mixin methods are called through dynamic forwarders so replacing
  a mixin method immediately affects Python and Java callbacks. Adding/removing override
  methods updates `_defined_methods` for `JavaClass`-derived proxy classes and applies to
  instances created afterwards; already-created Java proxy objects keep their original hook set.

### Explicit primitive types (jtypes)

`wumin.jtypes` provides Chaquopy-style wrappers that say exactly which Java primitive type
an argument should have: `jboolean`, `jbyte`, `jshort`, `jint`, `jlong`, `jfloat`, `jdouble`,
`jchar` (and `jvoid`, a placeholder return type that cannot be instantiated). They are used
to pick between overloads; without a wrapper the bridge chooses automatically.

```python
from wumin.jtypes import jint, jlong, jchar
from wumin.bridge import JavaClass

String = JavaClass("java.lang.String")
String.valueOf(65)                # "65" — automatic (int)
String.valueOf(jchar(65))         # "A"  — forces the char overload

Math.max(jint(3), jint(5))        # forces the (int, int) overload
Math.abs(jlong(-5))               # forces the long overload
StringBuilder(jint(16))           # the same works for constructors
```

- Out-of-range values raise `OverflowError`; pass `truncate=True` to discard the high bits
  like a Java cast (`jbyte(128, truncate=True)` → `-128`).
- `jchar` accepts a one-character `str` or an int in 0..0xFFFF.
- The wrappers select the overload on the dynamic path. For a fixed JNI signature use
  `javabridge.bind_static(cls, name, "(II)I")`.

### Shared buffer (zero-copy)

`wumin.util.shared_buffer.create(size)` returns a buffer whose Python `view` (a `memoryview`,
so it follows the Buffer Protocol) and Java `buffer` (`MappedByteBuffer`) map the same
memory. Large data crosses the bridge without a copy:

```python
from wumin.util import shared_buffer

with shared_buffer.create(1080 * 2340 * 4) as sb:
    sb.view[:] = pixels                        # Python writes pixels
    bitmap.copyPixelsFromBuffer(sb.buffer)     # Java bulk-reads them directly
```

`close()` (or leaving the `with`) releases the view, closes the mapping and deletes the
temporary file under the app cache dir. Do not use `view` or `buffer` after close.
The Java side is a plain `ByteBuffer`, so any Java API that accepts one can consume it.
Multiple threads writing the same region is the caller's responsibility to synchronize.

## wumin.util 通用 API

`wumin.util` 提供不依赖无障碍服务的通用 Android 工具，普通脚本和 UI 脚本都可以直接使用：

| 模块 | 能力 |
| --- | --- |
| `wumin.util.context` | `get_current_activity`、`get_application_context`、`run_on_ui_thread`、`show_toast` |
| `wumin.util.android` | 权限检查/请求、系统设置/应用设置跳转、Intent/分享/剪贴板、广播接收、`version_name`/`version_code`/`is_installed` |
| `wumin.util.device` | 设备信息、屏幕/方向、网络状态、内存、运行时间、音量、亮度、振动、电池 |
| `wumin.util.files` | 文本/JSON/二进制读写、追加、文件大小/修改时间、复制/移动/删除、带过滤与递归的目录列举 |
| `wumin.util.clipboard` | 剪贴板读写（`copy` / `paste`） |
| `wumin.util.intent` | 打开网页、拨号、短信、邮件、应用设置、启动应用、分享 |
| `wumin.util.resources` | `on_exit`、`manage`，脚本退出时自动释放线程、流、代理等资源 |
| `wumin.util.shared_buffer` | 零拷贝共享缓冲区 |
| `wumin.util.events` / `schedule` / `shizuku` / `record` | 事件中心、定时触发器、Shizuku shell、屏幕录制 |

已移除 `wumin.util.env`（与 `context` 重复，请直接用 `wumin.util.context`）与
`wumin.util.notify`（通知栏统一走应用内服务通知中心，脚本请用 `android.toast` 或自行显示页面提示）。

```python
from wumin.util import android, device, files

info = device.info()
snapshot = {
    "model": device.model(),
    "screen_on": device.screen_on(),
    "orientation": device.orientation(),
    "network": device.network_type(),
    "online": device.is_online(),
    "volume": device.volume("music"),
    "memory": device.memory_info(),
    "app_version": android.version_name(),
    "uptime_ms": device.uptime_ms(),
}

log_path = files.path("logs", "device.json")
files.write_json(log_path, snapshot)
print(files.read_json(log_path))
```

`device.brightness()` 返回系统原始亮度值，量程随设备不同（普通 Android 通常 0..255，部分厂商如小米为 15..4095），可用 `device.brightness_range()` 查询；`device.set_brightness()` 会把值限制到该量程并需要 `WRITE_SETTINGS`（可用 `device.can_write_settings()` 检查，
不可写时返回 `False`）；`device.set_volume()` 会自动把索引限制在 `0..max_volume(stream)`；
`device.vibrate(ms)` 的时长范围为 1..5000ms。

## Packaging Dependencies

Use `# @require:` when a script uses modules the analyzer cannot discover from
static imports:

```python
# @require: requests, wumin.auto
```

Host-only packages are rejected during standalone packaging even when declared
with `# @require:`:

```python
# @require: wumin.ai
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
