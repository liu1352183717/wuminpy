"""Regression checks for row identity, failed binds and component lifetime."""
import json
import traceback

from wumin.ui import (App, Button, Column, Component, For, LazyColumn, Page,
                      Router, Show, State, Text, ViewStub, batch)
from wumin.ui.lazy import LazyTextList, _LazyController
from wumin.ui.scheduler import sleep
from wumin.ui.view import _WIDGETS

checks, lifecycle, clicks = [], [], []


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


class Probe(Component):
    def __init__(self, name):
        super().__init__()
        self._name = name

    def build(self):
        return Text(self._name)

    def on_mount(self):
        lifecycle.append("+" + self._name)

    def on_unmount(self):
        lifecycle.append("-" + self._name)


class Item:
    def create(self):
        self.button = Button("")
        return self.button

    def bind(self, item):
        self.button.text = str(item)

        def select():
            clicks.append(item)

        self.button.on_click(select)


def fail_bind():
    source = State("test")
    before = len(_WIDGETS)

    class BadRow:
        def create(self):
            return Text(source)

        def bind(self, value):
            raise ValueError("deliberate failure")

    controller = _LazyController(None, template=BadRow)
    controller.submit([1])
    failures = 0
    try:
        for i in range(4):
            try:
                controller.bind_item(i, 0)
            except ValueError:
                failures += 1
    finally:
        controller.dispose_all()
    return failures, len(_WIDGETS) - before, len(source._subs)


def check_row_ownership():
    foreign = Text("owned")
    owner = Column(foreign)
    mounted = Text("mounted")
    mounted._mount_tree()
    original = mounted._view
    disposed = Text("disposed")
    disposed._dispose_subtree()
    for name, candidate in (("parented", foreign), ("mounted", mounted), ("disposed", disposed)):
        ctrl = _LazyController(lambda _: candidate)
        ctrl.submit([1])
        rejected = False
        try:
            ctrl.bind_item(1, 0)
        except ValueError:
            rejected = True
        finally:
            ctrl.dispose_all()
        check("reject_" + name + "_row", rejected and not ctrl._views)
    check("foreign_rows_untouched", foreign._parent is owner and not foreign._disposed
          and mounted._view is original and not mounted._disposed)
    owner._dispose_subtree()
    mounted._dispose_subtree()


def check_reentrant_disposal():
    for mode in ("builder", "template", "update"):
        rows = []

        def build(value):
            rows.append(Text(str(value)))
            if mode == "builder":
                ctrl.dispose_all()
            return rows[-1]

        class Template:
            def create(self):
                return build(0)

            def bind(self, value):
                ctrl.dispose_all()

        ctrl = _LazyController(build, template=Template if mode == "template" else None,
                               update=lambda *_: ctrl.dispose_all())
        ctrl.submit([1, 2])
        if mode == "update":
            ctrl.bind_item(1, 0)
        view = ctrl.bind_item(1, 1)
        check("dispose_during_" + mode, view is None and not ctrl._views
              and not ctrl._templates and all(row._disposed for row in rows))
        ctrl.dispose_all()


def check_template_versions():
    ctrl = _LazyController(None, template=Item)
    ctrl.submit([1, 2])
    ctrl.bind_item(1, 0)
    instance = ctrl._templates[1]
    old = instance.bind_version
    ctrl.recycle(1)
    check("spare_rejects_late_result", instance.bind_version != old)
    ctrl.bind_item(2, 1)
    current = instance.bind_version
    check("spare_rebound_with_new_version", ctrl._templates[2] is instance and current != old)
    ctrl.dispose_all()
    check("disposed_template_rejects_late_result", instance.bind_version != current)


def check_list_release(host):
    import gc
    import weakref
    from wumin.proxy import get_python_object

    source = State([])
    refs, controllers = [], []
    for _ in range(8):
        lazy = LazyColumn(source, Text)
        page.add(lazy)
        controllers.append(weakref.ref(lazy._controller))
        refs.append((lazy._bridge._py_ref, lazy._bridge.__proxy__.ref))
        native = lazy.view
        page.remove(lazy)
        del lazy
    host.sync()
    gc.collect()
    retained = sum(get_python_object(key) is not None or bool(ref.handle) for key, ref in refs)
    check("lazy_proxy_released", not retained and not source._subs, retained=retained)
    check("lazy_controllers_collected", all(ref() is None for ref in controllers))
    check("lazy_adapter_detached", host.run_sync(lambda: native.getAdapter() is None))
    text_list = LazyTextList(source, str)
    page.add(text_list)
    native = text_list.view
    page.remove(text_list)
    check("text_list_adapter_detached", text_list._adapter is None
          and text_list._controller._adapter is None and not source._subs
          and host.run_sync(lambda: native.getAdapter() is None))


def check_cleanup_reentry():
    items, model = State(["a"]), State("hello")
    built = []

    def row(name):
        label = Text(model, key="cleanup-row-" + name)
        built.append(name)
        label.on_cleanup(lambda: items.set(["b"]))
        return label

    rows = For(items, row)
    page.add(rows)
    page.remove(rows)
    check("cleanup_cannot_rebuild_for", built == ["a"] and not items._subs
          and not model._subs and "cleanup-row-b" not in _WIDGETS, built=built)

    box = Column()
    page.add(box)
    calls = []

    def cleanup():
        calls.append(1)
        box._dispose_subtree()
        box.set_prop("alpha", lambda: model.get())
        try:
            box.add(Text("late"))
        except ValueError:
            calls.append(2)

    box.on_cleanup(cleanup)
    page.remove(box)
    check("cleanup_cannot_reopen_container", calls == [1, 2] and not box._children
          and not model._subs)


def check_failed_add(host):
    state = State("first")

    class BrokenBind(Text):
        def _bind_reactive(self):
            super()._bind_reactive()
            raise ValueError("bind")

    class BrokenBuild(Text):
        def _after_build_main(self):
            raise ValueError("build")

    def fail():
        raise ValueError("prepare")

    for stage, last in (("prepare", Text(fail)), ("build", BrokenBuild("x")),
                        ("bind", BrokenBind(state))):
        first = Text(lambda: state.get(), key="failed-add")
        rejected = False
        try:
            page.add_all([first, last])
        except ValueError:
            rejected = True
        check("rollback_" + stage, rejected and not state._subs and not page._children
              and first._disposed and last._disposed and "failed-add" not in _WIDGETS
              and host.run_sync(lambda: page.view.getChildCount()) == 0)

    stub = ViewStub(lambda: Column(Text(lambda: state.get()), Text(fail)))
    page.add(stub)
    try:
        stub.inflate()
    except ValueError:
        pass
    check("stub_rollback", not stub.inflated and not stub._children and not state._subs)
    page.remove(stub)


def check_route_root():
    nav = Router({"/": lambda: Page(Text("home")), "/invalid": lambda: page})
    page.add(nav)
    nav.start()
    handle = nav.current[3]
    try:
        nav.push("/invalid")
    except ValueError:
        pass
    check("router_rejects_app_root", not page._disposed and not nav._disposed
          and nav.stack_depth == 1 and nav.current[3] is handle and not handle.is_done())
    page.remove(nav)


async def check_dynamic_bindings(host):
    model = State("before")
    label = Text(model)
    page.add(label)
    try:
        label.set_prop("text", lambda: 1 / 0)
    except ZeroDivisionError:
        pass
    model.set("after")
    await sleep(.08)
    check("failed_rebind_keeps_source", len(model._subs) == 1
          and host.run_sync(lambda: str(label.view.getText())) == "after")
    page.remove(label)

    flag = State(False)
    show = Show(flag, Text("A"), mode="mount")
    page.add(show)
    show.add_all([Text("B"), Text("C")])
    check("hidden_add_stays_detached", host.run_sync(lambda: show.view.getChildCount()) == 0)
    flag.set(True)
    host.sync()
    texts = host.run_sync(lambda: [str(show.view.getChildAt(i).getText())
                                   for i in range(show.view.getChildCount())])
    check("show_attaches_in_order", texts == ["A", "B", "C"], texts=texts)
    page.remove(show)

    items = State(["a"])
    limit = State(1)
    lazy = LazyColumn(lambda: (x for i, x in enumerate(items.get()) if i < limit.get()),
                      Text, height="80dp")
    titles = LazyTextList(lambda: items, str, height="80dp")
    page.add(lazy, titles)
    items.set(["b", "c"])
    check("lazy_factory_observable", lazy._controller._items == ["b"]
          and host.run_sync(lambda: titles._adapter.getItemCount()) == 2)
    limit.set(2)
    check("lazy_generator_dependencies", lazy._controller._items == ["b", "c"]
          and host.run_sync(lambda: lazy._adapter.getItemCount()) == 2)
    page.clear()
    check("lazy_detaches_computed", not items._subs and not limit._subs)


def check_mount_transactions(host):
    child = Text("owned")
    container = Column(child)
    rejected = 0
    for mount in (lambda: child.view, child.mount_progressive):
        try:
            mount()
        except ValueError:
            rejected += 1
    check("owned_child_cannot_mount", rejected == 2 and child._parent is container
          and not child._mounted and child._view is None)
    page.add(container)
    with container:
        direct = Text("direct")
        nested = Column(Text("nested"))
    check("mounted_with_commits", container._children == [child, direct, nested]
          and direct._parent is container and nested._parent is container
          and host.run_sync(lambda: container.view.getChildCount() == 3
                            and str(container.view.getChildAt(1).getText()) == "direct"
                            and nested.view.getChildCount() == 1))
    try:
        with container:
            discarded = Text("discard")
            raise ValueError("discard this block")
    except ValueError:
        pass
    check("mounted_with_abort", discarded._parent is None and not discarded._mounted
          and len(container._children) == host.run_sync(lambda: container.view.getChildCount()) == 3)
    discarded._dispose_subtree()
    page.remove(container)

    attempts = []

    def build():
        if not attempts:
            attempts.append("start")
            try:
                stub.inflate()
            except RuntimeError:
                attempts.append("rejected")
        return Text("content")

    stub = ViewStub(build)
    page.add(stub)
    original = stub.inflate()
    check("stub_reentry_rejected", attempts == ["start", "rejected"]
          and stub.inflate() is original and host.run_sync(lambda: stub.view.getChildCount()) == 1)
    for operation in ("clear", "remove"):
        if operation == "clear":
            stub.clear()
        else:
            stub.remove(original)
        reset = not stub.inflated and stub.get_inflated() is None
        fresh = stub.inflate()
        check("stub_reset_" + operation, reset and original._disposed and fresh is not original
              and not fresh._disposed and host.run_sync(lambda: stub.view.getChildCount()) == 1)
        original = fresh
    page.remove(stub)
    check("stub_disposal_forgets_content", not stub.inflated and original._disposed)

    class FailsOnce(State):
        attempts = 0

        def subscribe(self, callback):
            self.attempts += 1
            if self.attempts == 1:
                raise ValueError("injected subscription failure")
            return super().subscribe(callback)

    previous = State("original")
    replacement = FailsOnce("new")
    created = []

    def factory(item):
        if item == "component":
            row = Probe("transaction")
        else:
            row = Text(previous if item == "old" else replacement, key="transaction-label")
        created.append(row)
        return row

    data = State(["old"])
    rows = For(data, factory)
    page.add(rows)
    old = rows._children[0]
    before = list(lifecycle)
    try:
        rows._rebuild(["component", "bad"])
    except ValueError:
        pass
    previous.set("still live")
    check("for_bind_restores_old_tree", rows._item_values == ["old"]
          and rows._children == rows._item_widgets == [old] and not old._disposed
          and _WIDGETS.get("transaction-label") is old
          and host.run_sync(lambda: rows.view.getChildCount() == 1
                            and str(rows.view.getChildAt(0).getText()) == "still live"))
    check("for_bind_aborts_hooks", lifecycle == before and len(created) == 3
          and all(w._disposed and w._parent is None for w in created[1:]))
    data.set(["bad"])
    replacement.set("recovered")
    check("for_bind_retry", replacement.attempts == 2 and old._disposed
          and not previous._subs and len(replacement._subs) == 1
          and host.run_sync(lambda: str(rows.view.getChildAt(0).getText())) == "recovered")
    page.remove(rows)

    # The native text batch builds all 200 rows before subscription 151 fails.
    # Reuse widget keys across generations to exercise the registration stack.
    old_text, new_text, fail = State("old"), State("new"), FailsOnce("fault")
    values = State(list(range(200)))

    def label(i):
        source = old_text if i < 200 else fail if i == 350 else new_text
        return Text(source, key="rollback-%d" % (i % 200))

    bulk = For(values, label, key=lambda i: i)
    bulk._mount_tree()
    baseline = list(bulk._children)

    def texts():
        return host.run_sync(lambda: [str(bulk.view.getChildAt(i).getText())
                                      for i in range(bulk.view.getChildCount())])

    try:
        bulk._rebuild(list(range(200, 400)))
    except ValueError:
        pass
    old_text.set("restored")
    check("for_bulk_bind_rollback", bulk._children == baseline and texts() == ["restored"] * 200
          and len(old_text._subs) == 200 and not new_text._subs
          and all(_WIDGETS.get(w._key) is w for w in baseline))
    values.set(list(range(200, 400)))
    fail.set("retry")
    check("for_bulk_bind_retry", not old_text._subs and len(new_text._subs) == 199
          and texts() == ["new"] * 150 + ["retry"] + ["new"] * 49)
    bulk._dispose_subtree()
    check("for_bulk_bind_cleanup", not new_text._subs and not fail._subs
          and all(w._key not in _WIDGETS for w in baseline))


def check_dynamic_ownership(host):
    a, b, child = Column(), Column(), Text("shared")

    def moving_children():
        yield child
        b.add(child)

    try:
        a.add_all(moving_children())
    except ValueError:
        pass
    check("generator_cannot_reparent", not a._children and b._children == [child]
          and child._parent is b and not child._disposed)
    b.clear()
    a._dispose_subtree()
    b._dispose_subtree()

    reserved = Text("reserved")
    blocked = []

    def try_mount():
        for mount in (lambda: reserved.view, reserved.mount_progressive):
            try:
                mount()
            except ValueError:
                blocked.append(True)
        return "first"

    first = Text(try_mount)
    page.add(first, reserved)
    check("reserved_root_cannot_mount", len(blocked) == 2 and reserved._parent is page
          and host.run_sync(lambda: page.view.getChildCount()) == 2)
    page.clear()

    items = State([])

    def make(value):
        if value == "outer":
            items.set(["superseded"])
            items.set(["inner"])
        return Text(value)

    rows = For(items, make)
    page.add(rows)
    items.set(["outer"])

    def contents():
        return host.run_sync(lambda: [str(rows.view.getChildAt(i).getText())
                                      for i in range(rows.view.getChildCount())])

    check("for_reentrant_latest", contents() == items.get() == rows._item_values == ["inner"]
          and rows._children == rows._item_widgets)
    row = rows._children[0]
    other = Text("other")
    rejected = 0
    for edit in (rows.clear, lambda: rows.remove(row), lambda: rows.add(other)):
        try:
            edit()
        except TypeError:
            rejected += 1
    check("for_owns_structure", rejected == 3 and contents() == ["inner"]
          and not row._disposed and other._parent is None)
    other._dispose_subtree()
    items.set([])
    check("for_reentrant_clear", not contents() and not rows._children and row._disposed)
    page.remove(rows)

    for mode in ("visible", "mount"):
        flag = State(True)
        show = Show(flag, Text("item"), mode=mode)
        page.add(show)

        def visible():
            if mode == "mount":
                return show.view.getChildCount() == 1
            return show.view.getVisibility() == 0

        seen = []
        with batch():
            for value in (False, True, False):
                flag.set(value)
                host.post(lambda: seen.append(visible()))
            flag.set(True)
        seen.append(host.run_sync(visible))
        check("show_order_" + mode, seen == [False, True, False, True], seen=seen)
        page.remove(show)


first = Probe("initial")
page = Column(first)
app = App(page, progressive=True)


async def exercise():
    try:
        host = app.host
        await sleep(.35)
        second = Probe("added")
        page.add(second)
        await sleep(.2)
        check("mounted_once", lifecycle == ["+initial", "+added"], events=lifecycle[:])
        page.clear()
        check("unmounted_once", sorted(lifecycle) == sorted(
            ["+initial", "+added", "-initial", "-added"]), events=lifecycle[:])
        outcome = host.run_sync(fail_bind)
        check("failed_template_cleanup", outcome == (4, 0, 0), actual=outcome)
        host.run_sync(check_row_ownership)
        host.run_sync(check_reentrant_disposal)
        host.run_sync(check_template_versions)
        check_list_release(host)
        check_cleanup_reentry()
        check_failed_add(host)
        check_route_root()
        check_mount_transactions(host)
        check_dynamic_ownership(host)
        await check_dynamic_bindings(host)

        label = Text("old")
        page.add(label)

        def read_after_write():
            label.text = "new"
            return str(host.run_sync(lambda: label.view.getText()))

        check("sync_after_main_write", host.run_sync(read_after_write) == "new")
        values = State(list(range(80)))
        lazy = LazyColumn(values, template=Item, height="320dp", initial_batch=4)
        page.add(lazy)
        await sleep(.7)
        ctrl = lazy._controller

        def switch_row():
            holder, (button, old) = next(
                (h, v) for h, v in ctrl._views.items() if v[0].view.isAttachedToWindow())
            # Android queues the real event. Rebind before the script can consume it.
            sent = bool(button.view.performClick())
            ctrl.bind_item(holder, 79)
            return old, sent, button

        old, sent, button = host.run_sync(switch_row)
        await sleep(.2)
        check("drop_stale_click", old != 79 and sent and not clicks, clicks=clicks[:])
        host.run_sync(lambda: button.view.performClick())
        await sleep(.2)
        check("deliver_current_click", clicks == [79], clicks=clicks[:])
        values.set([])
        await sleep(.5)
        host.run_sync(lambda: lazy.view.getRecycledViewPool().clear())
        check("empty_list_releases_rows", not ctrl._templates and not ctrl._views and not ctrl._spares)
        page.clear()
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open("/sdcard/PYScripts/ui_suite_ownership.json", "w", encoding="utf-8") as f:
    json.dump(checks, f, ensure_ascii=False)
