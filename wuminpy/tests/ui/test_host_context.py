"""Host activity lookup and signed method binding run without member scans."""
import subprocess
import sys
import unittest
from pathlib import Path


_WUMIN = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin"


_PRELUDE = r'''
import sys
import types

UI = "com.wumin.ui.PythonUIActivity"
FLOATING = "com.wumin.virtualui.FloatingPythonUiActivity"
VIRTUAL = "com.wumin.virtualui.VirtualUiWindow"

state = {
    "bind": [], "invoke": [], "attr": [], "is_java_class": [], "static": [],
    "lookup": [], "script_id": None, "owns": {}, "choreo": {}, "bind_error": {},
    "invoke_error": {}, "returns": {}, "fallback": None, "only": None,
    "virtual": None, "has_ui_class": True, "has_virtual_class": False,
    "method_returns": {}, "field_values": {}, "fields": [],
    "host_fallback_choreographer": object(),
}


def reset(keep_activity=False):
    for key in ("bind", "invoke", "attr", "is_java_class", "static", "lookup"):
        state[key].clear()
    state.update({
        "script_id": None, "owns": {}, "choreo": {}, "bind_error": {},
        "invoke_error": {}, "returns": {}, "fallback": None, "only": None,
        "virtual": None, "has_ui_class": True, "has_virtual_class": False,
        "method_returns": {}, "field_values": {}, "fields": [],
    })
    if not keep_activity:
        wumin.android_context = None


class FakeRef:
    def __init__(self, class_name):
        self.class_name = class_name

    def __repr__(self):
        return "FakeRef(%s)" % self.class_name


class JavaObject:
    __slots__ = ("ref",)

    def __init__(self, ref):
        self.ref = ref

    def __getattr__(self, name):
        state["attr"].append(name)
        raise AssertionError("JavaObject member lookup triggered: " + name)


class LooperInstance:
    def toString(self):
        return "main-looper"


LOOPER = LooperInstance()


class StubJavaClass:
    def __init__(self, *args, **kwargs):
        pass

    @staticmethod
    def get():
        return "application-context"

    @staticmethod
    def getActivityForScript(script_id):
        state["lookup"].append(("getActivityForScript", script_id))
        return state["fallback"]

    @staticmethod
    def getOnlyActivity():
        state["lookup"].append(("getOnlyActivity", None))
        return state["only"]

    @staticmethod
    def getForScript(script_id):
        state["lookup"].append(("getForScript", script_id))
        return state["virtual"]

    @staticmethod
    def getCurrent():
        state["lookup"].append(("getCurrent", None))
        return state["virtual"]

    @staticmethod
    def getMainLooper():
        return LOOPER

    @staticmethod
    def myLooper():
        return LOOPER

    @staticmethod
    def getInstance():
        return state["host_fallback_choreographer"]


def JavaClass(name):
    state["static"].append(name)
    if name.endswith("$HostCallback"):
        return type("HostCallback", (), {})
    return StubJavaClass


wumin = types.ModuleType("wumin")
wumin.__path__ = [sys.argv[1]]
wumin.android_context = None
sys.modules["wumin"] = wumin

bridge = types.ModuleType("wumin.bridge")
bridge.JavaClass = JavaClass
bridge.JavaObject = JavaObject
sys.modules["wumin.bridge"] = bridge

proxy = types.ModuleType("wumin.proxy")
proxy.JavaProxyMeta = type
proxy._get_current_script_id = lambda: state["script_id"]
proxy._get_script_id = lambda: state["script_id"] or "global"
sys.modules["wumin.proxy"] = proxy

jtypes = types.ModuleType("wumin.jtypes")
jtypes.jint = int
sys.modules["wumin.jtypes"] = jtypes

javabridge = types.ModuleType("javabridge")


def bind_instance(ref, name, signature=None):
    key = id(ref)
    state["bind"].append((key, name, signature))
    error = state["bind_error"].get(key) or state["bind_error"].get(name)
    if error is not None:
        raise error
    if ((key, name) not in state["method_returns"]
            and ref.class_name not in (UI, FLOATING)):
        raise AttributeError("显式签名绑定失败: " + name)

    def bound(*args):
        state["invoke"].append((key, name, signature, args))
        error = state["invoke_error"].get(key) or state["invoke_error"].get(name)
        if error is not None:
            raise error
        if name == "ownsScriptWindow":
            value = state["owns"].get(key, False)
            return value(*args) if callable(value) else value
        if name == "getScriptChoreographer":
            return state["choreo"].get(key)
        pair = (key, name)
        if pair in state["method_returns"]:
            value = state["method_returns"][pair]
            return value(*args) if callable(value) else value
        return state["returns"].get(name)

    return bound


def is_java_class(name):
    state["is_java_class"].append(name)
    if name == UI:
        return state["has_ui_class"]
    if name == VIRTUAL:
        return state["has_virtual_class"]
    return True


javabridge.bind_instance = bind_instance
javabridge.is_java_class = is_java_class
javabridge.release_object = lambda ref: None


def get_field(ref, cls, name):
    state["fields"].append((id(ref), name))
    pair = (id(ref), name)
    if pair not in state["field_values"]:
        raise AttributeError(name)
    return state["field_values"][pair]


javabridge.get_field = get_field
sys.modules["javabridge"] = javabridge
'''


_CONTEXT_TEST = _PRELUDE + r'''
import importlib

C = importlib.import_module("wumin.util.context")


def fresh():
    reset()
    C._python_ui_activity = None
    C._virtual_ui_window = None
    C._virtual_ui_window_checked = False


def make_activity(class_name=UI):
    activity = JavaObject(FakeRef(class_name))
    state["owns"][id(activity.ref)] = True
    return activity


# 1. A valid injected Activity resolves through signed instance binding only.
fresh()
injected = make_activity()
wumin.android_context = injected
state["script_id"] = "task-A"
assert C.get_current_activity(required=True) is injected
assert state["attr"] == [], state["attr"]
assert state["static"] == [], state["static"]
assert state["is_java_class"] == [], state["is_java_class"]
assert state["bind"] == [
    (id(injected.ref), "ownsScriptWindow", "(Ljava/lang/String;)Z")], state["bind"]
assert state["invoke"][0][3] == ("task-A",), state["invoke"]
print("OK injected_binding")

# 2. A rejected injected Activity falls back to the registry, which must also
#    prove ownership before returning a window that is still being destroyed.
fresh()
injected = make_activity()
injected_destroying = make_activity()
state["owns"][id(injected.ref)] = False
state["owns"][id(injected_destroying.ref)] = False
wumin.android_context = injected
state["script_id"] = "task-B"
state["fallback"] = injected_destroying
assert C.get_current_activity() is None
assert state["lookup"] == [("getActivityForScript", "task-B")], state["lookup"]
assert [call[1] for call in state["invoke"]] == [
    "ownsScriptWindow", "ownsScriptWindow"], state["invoke"]
assert state["attr"] == [], state["attr"]
try:
    C.get_current_activity(required=True)
except RuntimeError:
    pass
else:
    raise AssertionError("destroying window was returned as required Activity")
print("OK fallback_rejects_destroying")

# 3. A replacement window for the same task is accepted after validation.
fresh()
injected = make_activity()
replacement = make_activity()
state["owns"][id(injected.ref)] = False
state["owns"][id(replacement.ref)] = True
wumin.android_context = injected
state["script_id"] = "task-C"
state["fallback"] = replacement
assert C.get_current_activity(required=True) is replacement
assert [call[1] for call in state["invoke"]] == [
    "ownsScriptWindow", "ownsScriptWindow"], state["invoke"]
assert [call[3] for call in state["invoke"]] == [("task-C",), ("task-C",)]
print("OK fallback_accepts_replacement")

# 4. Failure modes in the injected path fall back silently instead of failing
#    the UI start, and never enumerate the wrapper's members.
for label, configure in (
    ("bind_runtime_error", lambda: state["bind_error"].setdefault("ownsScriptWindow", RuntimeError("bridge"))),
    ("invoke_lookup_error", lambda: state["invoke_error"].setdefault("ownsScriptWindow", LookupError("released"))),
    ("invoke_runtime_error", lambda: state["invoke_error"].setdefault("ownsScriptWindow", RuntimeError("jni"))),
):
    fresh()
    injected = make_activity()
    wumin.android_context = injected
    state["script_id"] = "task-D"
    configure()
    assert C._injected_activity("task-D") is None, label
    assert state["attr"] == [], (label, state["attr"])

fresh()
wumin.android_context = JavaObject(FakeRef("com.wumin.python.FloatUiWindow"))
state["script_id"] = "task-D"
assert C._injected_activity("task-D") is None
assert state["invoke"] == [], state["invoke"]
assert state["attr"] == [], state["attr"]
wumin.android_context = "not-a-java-object"
assert C._injected_activity("task-D") is None
wumin.android_context = None
assert C._injected_activity("task-D") is None
print("OK injected_failures")

# 5. The cached Choreographer is fetched through a signed instance binding.
fresh()
activity = make_activity()
clock = object()
state["choreo"][id(activity.ref)] = clock
assert C.get_script_choreographer(activity) is clock
assert state["bind"] == [
    (id(activity.ref), "getScriptChoreographer",
     "()Landroid/view/Choreographer;")], state["bind"]
assert state["attr"] == [], state["attr"]

other = JavaObject(FakeRef("com.wumin.python.FloatUiWindow"))
assert C.get_script_choreographer(other) is None
assert state["bind"][0] == (id(activity.ref), "getScriptChoreographer",
                            "()Landroid/view/Choreographer;"), state["bind"]
assert state["bind"][-1] == (id(other.ref), "getScriptChoreographer",
                             "()Landroid/view/Choreographer;"), state["bind"]

fresh()
activity = make_activity()
state["bind_error"][id(activity.ref)] = AttributeError("stale")
assert C.get_script_choreographer(activity) is None
state["bind_error"].clear()
state["invoke_error"][id(activity.ref)] = RuntimeError("jni")
assert C.get_script_choreographer(activity) is None
assert state["attr"] == [], state["attr"]
print("OK choreographer_binding")

# 6. Generic signed binding helper returns None for other hosts and failures.
fresh()
activity = make_activity()
state["returns"]["setUiEventSink"] = "bound"
bound = C.bind_script_window(activity, "setUiEventSink", "(Ljava/lang/Object;)V")
assert callable(bound)
sentinel = object()
assert bound(sentinel) == "bound"
assert state["invoke"][-1][3] == (sentinel,)
assert state["bind"] == [(id(activity.ref), "setUiEventSink", "(Ljava/lang/Object;)V")]
assert C.bind_script_window(other, "setUiEventSink", "(Ljava/lang/Object;)V") is None
assert len(state["bind"]) == 2, state["bind"]
state["bind_error"][id(activity.ref)] = RuntimeError("bridge")
assert C.bind_script_window(activity, "setUiEventSink", "(Ljava/lang/Object;)V") is None
assert state["attr"] == [], state["attr"]
print("OK generic_binding")

# 7. Without a task id, the legacy getOnlyActivity lookup is unchanged.
fresh()
only = make_activity()
state["only"] = only
wumin.android_context = JavaObject(FakeRef("com.wumin.python.FloatUiWindow"))
assert C.get_current_activity(required=True) is only
assert state["lookup"] == [("getOnlyActivity", None)], state["lookup"]
assert state["bind"] == [], state["bind"]
print("OK legacy_lookup")

# 7b. PythonUIActivity subclasses (floating Activity host) keep working.
fresh()
floating = JavaObject(FakeRef(FLOATING))
state["owns"][id(floating.ref)] = True
state["choreo"][id(floating.ref)] = object()
wumin.android_context = floating
state["script_id"] = "flt-1"
assert C._injected_activity("flt-1") is floating
assert C.get_current_activity(required=True) is floating
assert C.get_script_choreographer(floating) is state["choreo"][id(floating.ref)]
assert C.get_script_config(floating) is None
assert state["attr"] == [], state["attr"]
print("OK activity_subclass")

# 8. Configuration, metrics and refresh helpers stay on signed bindings and
#    direct field reads; non-PythonUIActivity hosts get None for fallback.
fresh()
activity = make_activity()
resources = JavaObject(FakeRef("android.content.res.Resources"))
config = JavaObject(FakeRef("android.content.res.Configuration"))
metrics = JavaObject(FakeRef("android.util.DisplayMetrics"))
manager = JavaObject(FakeRef("android.view.WindowManager"))
display = JavaObject(FakeRef("android.view.Display"))
state["method_returns"][(id(activity.ref), "getResources")] = resources
state["method_returns"][(id(resources.ref), "getConfiguration")] = config
state["method_returns"][(id(resources.ref), "getDisplayMetrics")] = metrics
state["method_returns"][(id(activity.ref), "getWindowManager")] = manager
state["method_returns"][(id(manager.ref), "getDefaultDisplay")] = display
state["method_returns"][(id(display.ref), "getRefreshRate")] = 90.0
state["field_values"][(id(config.ref), "uiMode")] = 0x21
state["field_values"][(id(config.ref), "orientation")] = 2
state["field_values"][(id(metrics.ref), "density")] = 2.5
state["field_values"][(id(metrics.ref), "scaledDensity")] = 2.0
assert C.get_script_config(activity) == (0x21, 2)
assert C.get_script_display_metrics(activity) == (2.5, 2.0)
assert C.get_script_refresh_hz(activity) == 90.0
assert C.get_script_config(other) is None
assert C.get_script_display_metrics(other) is None
assert C.get_script_refresh_hz(other) is None
assert state["attr"] == [], state["attr"]
state["method_returns"][(id(activity.ref), "setTitle")] = "ok"
handled, value = C.call_script_window(
    activity, "setTitle", "(Ljava/lang/CharSequence;)V", "title")
assert handled is True and value == "ok"
handled, value = C.call_script_window(
    other, "setTitle", "(Ljava/lang/CharSequence;)V", "title")
assert handled is False and value is None
state["bind_error"][id(resources.ref)] = RuntimeError("bridge")
assert C.get_script_config(activity) is None
assert C.get_script_display_metrics(activity) is None
state["bind_error"].clear()
state["invoke_error"][id(display.ref)] = RuntimeError("jni")
assert C.get_script_refresh_hz(activity) is None
assert state["attr"] == [], state["attr"]
print("OK config_metrics_refresh")

print("CONTEXT_TESTS_OK")
'''


_HOST_PRELUDE = _PRELUDE + r'''
import importlib

state["host_fallback_choreographer"] = object()

ui_package = types.ModuleType("wumin.ui")
ui_package.__path__ = [sys.argv[1] + "/ui"]
sys.modules["wumin.ui"] = ui_package
host = importlib.import_module("wumin.ui.host")
'''

_HOST_TEST = _HOST_PRELUDE + r'''
# 1. PythonUIActivity stays opaque: init, back handler and close all address it
#    through signed bindings instead of JavaObject attribute lookup.
reset()
activity = JavaObject(FakeRef(UI))
state["owns"][id(activity.ref)] = True
clock = object()
state["choreo"][id(activity.ref)] = clock
resources = JavaObject(FakeRef("android.content.res.Resources"))
config = JavaObject(FakeRef("android.content.res.Configuration"))
metrics = JavaObject(FakeRef("android.util.DisplayMetrics"))
manager = JavaObject(FakeRef("android.view.WindowManager"))
display = JavaObject(FakeRef("android.view.Display"))
state["method_returns"][(id(activity.ref), "getResources")] = resources
state["method_returns"][(id(resources.ref), "getConfiguration")] = config
state["method_returns"][(id(resources.ref), "getDisplayMetrics")] = metrics
state["method_returns"][(id(activity.ref), "getWindowManager")] = manager
state["method_returns"][(id(manager.ref), "getDefaultDisplay")] = display
state["method_returns"][(id(display.ref), "getRefreshRate")] = 90.0
state["field_values"][(id(config.ref), "uiMode")] = 0x21
state["field_values"][(id(config.ref), "orientation")] = 1
state["field_values"][(id(metrics.ref), "density")] = 2.5
state["field_values"][(id(metrics.ref), "scaledDensity")] = 2.0
wumin.android_context = activity
state["script_id"] = "task-H"
ui = host.UiHost()
assert ui.activity is activity
assert ui._choreographer is clock
assert state["attr"] == [], state["attr"]
names = [call[1] for call in state["bind"]]
assert names[:3] == [
    "ownsScriptWindow", "getScriptChoreographer", "setUiEventSink"], names
assert state["bind"][2][2] == "(Ljava/lang/Object;)V", state["bind"][2]
assert state["invoke"][2][3] == (ui._sink,), state["invoke"][2]
for key in ("context", "handler", "proxy_class",
            "proxy_instances", "choreographer", "set_sink", "total"):
    assert key in ui.init_timings, (key, ui.init_timings)
assert ui.density == 2.5 and ui.scaled_density == 2.0
ui._on_frame(424242)
assert ui.frame_scheduler.refresh_hz == 90.0
assert ui.frame_time_ns == 424242
state["method_returns"][(id(activity.ref), "takeUiSavedState")] = "snap"
assert ui.take_saved_state() == "snap"
state["method_returns"][(id(activity.ref), "finish")] = None
ui.finish_activity()
ui._sink.onEvent("resume", "payload")
assert ui.events.get(0) == ("lifecycle", "resume", "payload")
ui._back.run()
assert ui.events.get(0) == ("lifecycle", "back", "")
ui.enable_back_handler()
assert state["invoke"][-1][1:4] == (
    "setBackHandler", "(ZLjava/lang/Object;)V", (True, ui._back)), state["invoke"][-1]
ui.close()
assert state["invoke"][-2][1:4] == ("clearUiEventSink", "()V", ()), state["invoke"][-2]
assert state["invoke"][-1][1:4] == (
    "setBackHandler", "(ZLjava/lang/Object;)V", (False, None)), state["invoke"][-1]
assert state["attr"] == [], state["attr"]
print("OK host_python_ui_activity")

# 2. Other hosts (FloatUiWindow/VirtualUiWindow style) keep the attribute
#    fallback for every activity call.
reset()


class GenericWindow:
    def __init__(self):
        self.calls = []

    def setUiEventSink(self, sink):
        self.calls.append(("setUiEventSink", sink))

    def setBackHandler(self, enabled, handler):
        self.calls.append(("setBackHandler", enabled, handler))

    def clearUiEventSink(self):
        self.calls.append(("clearUiEventSink",))


window = GenericWindow()
ui = host.UiHost(activity=window)
assert ui.activity is window
assert ui._choreographer is state["host_fallback_choreographer"]
assert state["bind"] == [], state["bind"]
ui.enable_back_handler()
ui.close()
assert window.calls[0] == ("setUiEventSink", ui._sink), window.calls
assert window.calls[1] == ("setBackHandler", True, ui._back), window.calls
assert window.calls[2] == ("clearUiEventSink",), window.calls
assert window.calls[3] == ("setBackHandler", False, None), window.calls
print("OK host_generic_window")

print("HOST_TESTS_OK")
'''


_QUEUE_PRELUDE = _HOST_PRELUDE + r'''
import threading


class Window:
    def setUiEventSink(self, sink): pass
    def clearUiEventSink(self): pass
    def setBackHandler(self, enabled, handler): pass


class Handler:
    accepted = False

    def post(self, runner):
        return self.accepted


ui = host.UiHost(activity=Window())
ui.handler = Handler()
main = threading.get_ident()
ui.is_main_thread = lambda: threading.get_ident() == main
'''


_QUEUE_TEST = _QUEUE_PRELUDE + r'''
ran = []
try:
    ui.post(lambda: ran.append("rejected"))
except RuntimeError:
    pass
else:
    raise AssertionError("Handler rejection must propagate")
ui.handler.accepted = True
ui.post(lambda: ran.append("ok"))
ui._drain_main()
assert ran == ["ok"], ran


def wait_for_main(timeout):
    try:
        ui.run_sync(lambda: ran.append("stale"), timeout=timeout)
    except TimeoutError:
        ran.append("timeout")
    except RuntimeError:
        ran.append("closed")


worker = threading.Thread(target=wait_for_main, args=(0,))
worker.start()
worker.join(2)
ui._drain_main()
assert ran == ["ok", "timeout"], ran

# Close while a detached snapshot still contains the worker's sync call.
ui.post(ui.close)
ui.post(lambda: ran.append("after-close"))
queued = threading.Event()
enqueue = ui._enqueue


def notify(*args, **kwargs):
    enqueue(*args, **kwargs)
    queued.set()


ui._enqueue = notify
worker = threading.Thread(target=wait_for_main, args=(5,))
worker.start()
assert queued.wait(2)
ui._drain_main()
worker.join(2)
assert not worker.is_alive() and not ui._waiting
assert ran == ["ok", "timeout", "closed"], ran
print("QUEUE_TESTS_OK")
'''


_ORDER_TEST = _QUEUE_PRELUDE + r'''
ui.handler.accepted = True
owner = types.SimpleNamespace(_disposed=False, _view=object())
events = []
with host.batch(ui):
    ui.update_structure(owner, events.append, "coalesced")
    ui.update_structure(owner, events.append, "before")
    ui.post(lambda: events.append("boundary"))
    ui.update_structure(owner, events.append, "after")
assert ui.run_sync(lambda: list(events)) == ["before"]
ui._drain_main()
assert events == ["before", "boundary", "after"]
assert not ui._queued_structures

with host.batch(ui):
    ui.update_structure(owner, events.append, "batch")
ui.update_structure(owner, events.append, "direct", immediate=True)
ui._drain_main()
assert events[-2:] == ["batch", "direct"] and not ui._queued_structures

# Inspect publication, not thread timing. A separate enqueue for the reader
# would leave a race window even when both commands share one Handler post.
published = []
ready = threading.Event()
enqueue = ui._enqueue
def track(*args, **kwargs):
    enqueue(*args, **kwargs)
    published.append(len(ui._actions))
    ready.set()
ui._enqueue = track
def worker():
    with host.batch(ui):
        ui.update_structure(owner, events.append, "write")
        ui.run_sync(lambda: events.append("read"), timeout=2)
thread = threading.Thread(target=worker)
thread.start()
assert ready.wait(1)
ui._drain_main()
thread.join(3)
assert published == [2] and events[-2:] == ["write", "read"], (published, events)
assert not ui._waiting and not ui._queued_structures
ui.update_structure(owner, events.append, "closed")
ui.close()
ui._drain_main()
assert not ui._queued_structures and events[-1] == "read"
print("ORDER_TESTS_OK")
'''


_MOUNT_TEST = _QUEUE_PRELUDE + r'''
jtypes.jfloat, jtypes.jlong = float, int
jtypes.jfloat_array = jtypes.jint_array = jtypes.jobject_array = list
dyn = importlib.import_module("wumin.ui.dynamic")
host._host = ui
ui.handler.accepted = True
ui._request_frame_callback = lambda: True


class Label(dyn.Widget):
    def _create_view_main(self):
        return object()

    def _apply_prop_main(self, name, value, initial=False):
        self.value = value


class Container(dyn.Widget):
    _allow_children = True

    def _create_view_main(self):
        return []

    def _attach_child_view_main(self, view, child):
        self._view.append(view)


child = Label()
parent = Container(child)
try:
    child.view
except ValueError:
    pass
else:
    raise AssertionError("a child cannot independently mount as a root")
assert child._parent is parent and child._view is None
parent._mount_tree()
with parent:
    nested = Container(Label())
assert parent.view == [child.view, nested.view] and len(nested.view) == 1


def callback():
    ui.post_prop(child, "value", "initial")
    assert ui.run_sync(lambda: child.value) == "initial"

    def worker():
        ui.post_prop(child, "value", "obsolete")
        ui.post_prop(nested, "value", "unrelated")

    thread = threading.Thread(target=worker)
    thread.start()
    thread.join(2)
    with host.batch(ui):
        ui.post_prop(child, "value", "local")
    observed.append(ui.run_sync(lambda: child.value))
    observed.append(nested._resolved.get("published"))


observed = []
nested._apply_prop_main = lambda name, value, initial=False: nested._resolved.update(published=value)
ui.post(callback)
ui._drain_main()
assert observed == ["local", None], observed
ui._drain_main()
assert child.value == "local" and nested._resolved["published"] == "unrelated"
parent._dispose_subtree()
ui.close()
print("MOUNT_TESTS_OK")
'''


def _run(code, label):
    assets = str(_WUMIN)
    result = subprocess.run(
        [sys.executable, "-I", "-B", "-c", code, assets],
        capture_output=True, text=True, timeout=30,
    )
    return result


class HostContextTests(unittest.TestCase):
    def _run_snippet(self, code, marker):
        result = _run(code, marker)
        self.assertEqual(result.returncode, 0,
                         "stdout:\n%s\nstderr:\n%s" % (result.stdout, result.stderr))
        self.assertIn(marker, result.stdout)

    def test_activity_lookup_and_diagnostics(self):
        self._run_snippet(_CONTEXT_TEST, "CONTEXT_TESTS_OK")

    def test_ui_host_signed_binding_and_fallbacks(self):
        self._run_snippet(_HOST_TEST, "HOST_TESTS_OK")

    def test_ui_host_rejection_timeout_and_close(self):
        self._run_snippet(_QUEUE_TEST, "QUEUE_TESTS_OK")

    def test_mount_ownership_and_nested_writes(self):
        self._run_snippet(_MOUNT_TEST, "MOUNT_TESTS_OK")

    def test_structural_order_and_atomic_read(self):
        self._run_snippet(_ORDER_TEST, "ORDER_TESTS_OK")


if __name__ == "__main__":
    unittest.main()
