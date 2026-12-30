"""Rebuild UI suite: checks unified wumin.ui core, routing, XML, theme, cleanup."""
import json
import threading
import time

from wumin.ui import (
    App, Column, Text, Button, State, Computed, Show, For, LazyList, LazyGrid,
    Theme, Page, Router, Scaffold, Card, BottomNav, NavigationRail, Tabs,
    SwipeRefresh, ViewStub, SharedElementTransition, bottom_sheet,
)
from wumin.ui.host import get_host
from wumin.ui import xml as xml_mod
from wumin.ui import anim as anim_mod

RESULTS = []


def check(name, fn):
    try:
        ok = bool(fn())
        RESULTS.append({"name": name, "ok": ok})
    except Exception as exc:
        import traceback
        traceback.print_exc()
        RESULTS.append({"name": name, "ok": False, "error": repr(exc)})


def run_tests():
    host = get_host()

    # 1. State + Computed + binding + batch
    s = State(1)
    c = Computed(lambda: s.get() * 10)
    label = Text(s)
    clabel = Text(c)
    root = Column(label, clabel)
    root._prepare_tree()
    host.run_sync(lambda: root._build_tree_main(None))
    root._bind_reactive_tree()
    host.run_sync(lambda: None)
    check("state_initial", lambda: str(label.get_prop("text")) == "1" and str(clabel.get_prop("text")) == "10")
    import wumin.ui as u
    with u.batch():
        s.set(2)
        s.set(3)
    host.run_sync(lambda: None)
    check("state_batch", lambda: str(label.get_prop("text")) == "3" and str(clabel.get_prop("text")) == "30")

    # 2. Show / For
    cond = State(True)
    show = Show(cond, Text("A"), mode="mount")
    items = State([1, 2, 3])
    spread = For(items, lambda it: Text("item-%s" % it))
    root2 = Column(show, spread)
    root2._prepare_tree()
    host.run_sync(lambda: root2._build_tree_main(None))
    root2._bind_reactive_tree()
    host.run_sync(lambda: None)
    host.run_sync(lambda: None)
    check("show_initial", lambda: host.run_sync(lambda: int(show._view.getChildCount())) == 1)
    cond.set(False)
    host.run_sync(lambda: None)
    host.run_sync(lambda: None)
    check("show_toggle", lambda: host.run_sync(lambda: int(show._view.getChildCount())) == 0)
    items.set([4, 5])
    host.run_sync(lambda: None)
    check("for_update", lambda: len(spread._children) == 2)

    # 3. LazyList / LazyGrid
    data = State([{"t": "x%d" % i} for i in range(30)])
    lst = LazyList(data, lambda it: Card(Text(it["t"])))
    grid = LazyGrid(data, lambda it: Card(Text(it["t"])), span_count=3)
    root3 = Column(lst, grid)
    root3._prepare_tree()
    host.run_sync(lambda: root3._build_tree_main(None))
    root3._bind_reactive_tree()
    host.run_sync(lambda: None)
    def counts():
        return host.run_sync(lambda: [w._adapter.getItemCount() for w in (lst, grid)])
    check("lazy_initial_counts", lambda: counts() == [30, 30])
    data.set([{"t": "y%d" % i} for i in range(10000)])
    host.run_sync(lambda: None)
    check("lazylist_10000", lambda: counts() == [10000, 10000])
    host.run_sync(lambda: root3._dispose_subtree())

    rows = State([{"id": 1, "label": "one"}])
    builds = []
    def row(item):
        builds.append(item["label"])
        return Text(item["label"])

    listing = LazyList(rows, row, key=lambda item: item["id"])
    listing._mount_tree()
    def rebind():
        adapter = listing._adapter
        holder = adapter.onCreateViewHolder(listing.view, 0)
        for _ in range(10):
            adapter.onBindViewHolder(holder, 0)
        retained = len(listing._controller._views)
        rows.set([{"id": 1, "label": "two"}])
        adapter.onBindViewHolder(holder, 0)
        text = str(holder.itemView.getChildAt(0).getText())
        adapter.onViewRecycled(holder)
        return retained, text, len(listing._controller._views)
    check("lazy_rebind_and_recycle", lambda: host.run_sync(rebind) == (1, "two", 0)
          and builds == ["one", "two"])
    listing._dispose_subtree()

    # 4. XML inflate + events
    xml_source = """
    <Column padding="12dp" spacing="8dp">
      <Text id="title" text="XML Title" text_size="22sp" text_color="#1565C0"/>
      <Button id="btn" text="Tap" on_click="clicked"/>
    </Column>
    """
    events = []
    w = xml_mod.inflate(xml_source, handlers={"clicked": lambda: events.append(1)}, filename="suite.xml")
    w._prepare_tree()
    host.run_sync(lambda: w._build_tree_main(None))
    title = xml_mod.find_by_id(w, "title")
    check("xml_inflate", lambda: title is not None and title.get_prop("text") == "XML Title")
    from wumin.bridge import JavaClass
    native = xml_mod.inflate(int(JavaClass("android.R$layout").simple_list_item_1))
    original = native.view
    root.add(native)
    check("compiled_xml_native_root", lambda: native.view is original
          and host.run_sync(lambda: native.view.getId() == JavaClass("android.R$id").text1))

    # 4b. Script res/ + R.* + new controls + diagnostics
    try:
        from wumin.ui import R, diag_get, ui_snapshot, RatingBar, NumberPicker
        check(
            "resources_values",
            lambda: R.string.app_name == "Wumin Demo"
            and R.color.brand_alias == "#6750A4"
            and R.integer.answer == 42
            and R.style.Child.get("android:padding") == "4dp",
        )
        res_root = xml_mod.inflate(R.layout.card)
        res_root._prepare_tree()
        host.run_sync(lambda: res_root._build_tree_main(None))
        res_title = xml_mod.find_by_id(res_root, "title")
        res_rating = xml_mod.find_by_id(res_root, "rating")
        res_picker = xml_mod.find_by_id(res_root, "picker")
        check(
            "resource_layout",
            lambda: res_title is not None and res_title.get_prop("text") == "Wumin Demo",
        )
        check(
            "rating_control",
            lambda: isinstance(res_rating, RatingBar) and abs(res_rating.rating() - 3.5) < 0.01,
        )
        check(
            "numberpicker_control",
            lambda: isinstance(res_picker, NumberPicker) and res_picker.value() == 3,
        )
        host.run_sync(lambda: res_root._dispose_subtree())
    except Exception as exc:
        RESULTS.append({"name": "resources", "ok": False, "error": repr(exc)})
    try:
        diag = diag_get()
        check(
            "diag_get",
            lambda: "native" in diag
            and "widgets_tracked" in diag
            and diag.get("widgets_tracked", 0) > 0,
        )
        check("ui_snapshot", lambda: isinstance(ui_snapshot(), list) and len(ui_snapshot()) >= 1)
    except Exception as exc:
        RESULTS.append({"name": "diagnostics", "ok": False, "error": repr(exc)})

    # 5. Theme
    from wumin.ui import set_theme, Theme
    set_theme(Theme(mode="dark", primary="#00897B"))
    from wumin.ui.theme import get_theme
    check("theme_dark", lambda: host.run_sync(lambda: label.view.getCurrentTextColor()) & 0xffffffff
          == get_theme().resolve_color("@on_surface") & 0xffffffff)
    set_theme(Theme(mode="light", primary="#6750A4"))

    # 6. Animation API
    box = Text("anim")
    app._root.add(box)
    box.animate(duration=50, alpha=0.5)
    deadline = time.monotonic() + 1.0
    while time.monotonic() < deadline and host.run_sync(lambda: box.view.getAlpha()) != 0.5:
        time.sleep(0.02)
    check("animate_api", lambda: host.run_sync(lambda: box.view.getAlpha()) == 0.5)
    app._root.remove(box)

    # 7. Lifecycle hooks via Page + Router (run after mount)
    events = []
    def detail(params):
        key = params["id"]
        return Page(Text(str(key)),
                    on_create=lambda _: events.append(("create", key)),
                    on_show=lambda: events.append(("show", key)),
                    on_hide=lambda: events.append(("hide", key)),
                    on_destroy=lambda: events.append(("destroy", key)),
                    on_save_state=lambda: key,
                    on_restore_state=lambda v: events.append(("restore", key, v)))

    def broken(params):
        events.append(("broken",))
        raise TypeError("builder failed")

    routes = {"/detail": detail, "/broken": broken}
    nav_test = Router(routes)
    nav_test._mount_tree()
    nav_test.push("/detail", {"id": 1})
    second = nav_test.push("/detail", {"id": 2})
    check("route_lifecycle_order", lambda: events == [
        ("create", 1), ("show", 1), ("hide", 1), ("create", 2), ("show", 2)])
    check("route_visibility", lambda: host.run_sync(
        lambda: [child.view.getVisibility() for child in nav_test._children]) == [8, 0])
    original_entry = nav_test.current
    nav_test.add_guard(lambda path: path != "/denied")
    nav_test.replace("/denied")
    check("replace_denied", lambda: nav_test.current is original_entry and not second.is_done())
    try:
        nav_test.clear_and_push("/broken")
    except TypeError:
        pass
    check("failed_builder_keeps_page", lambda: nav_test.current is original_entry
          and events.count(("broken",)) == 1 and not second.is_done())
    snapshot = json.loads(json.dumps(nav_test.export_state()))
    recovered = Router(routes)
    recovered._mount_tree()
    events.clear()
    check("route_state_per_entry", lambda: recovered.restore_stack(snapshot)
          and events == [("create", 1), ("restore", 1, 1), ("create", 2),
                         ("restore", 2, 2), ("show", 2)])
    recovered._dispose_subtree()
    events.clear()
    before = len(nav_test.scope._cleanups)
    nav_test.replace("/detail", {"id": 3})
    check("replace_lifecycle", lambda: events == [
        ("hide", 2), ("destroy", 2), ("create", 3), ("show", 3)] and second.is_done())
    for k in range(10):
        nav_test.push("/detail", {"id": k})
        nav_test.back()
    check("page_scope_released", lambda: len(nav_test.scope._cleanups) == before)
    nav_test._dispose_subtree()

    # 9. Material controls / ViewStub / transitions
    nav = BottomNav(["Home", "Search", "Profile"], selected=1)
    tabs = Tabs(["One", "Two"], selected=0)
    rail = NavigationRail(["A", "B", "C"], selected=2)
    stub = ViewStub(builder=lambda: Text("stub-content"))
    mat_root = Column(nav, tabs, rail, stub)
    mat_root._prepare_tree()
    host.run_sync(lambda: mat_root._build_tree_main(None))
    mat_root._bind_reactive_tree()
    host.run_sync(lambda: None)
    check("bottomnav_material", lambda: host.run_sync(lambda: int(nav._view.getMenu().size())) == 3)
    check(
        "tabs_material",
        lambda: host.run_sync(lambda: str(tabs._view.getClass().getName()))
        == "com.google.android.material.tabs.TabLayout"
        and host.run_sync(lambda: int(tabs._view.getTabCount())) == 2,
    )
    check(
        "rail_material",
        lambda: host.run_sync(lambda: str(rail._view.getClass().getName()))
        == "com.google.android.material.navigationrail.NavigationRailView"
        and host.run_sync(lambda: int(rail._view.getMenu().size())) == 3,
    )
    check("viewstub_before", lambda: host.run_sync(lambda: int(stub._view.getChildCount())) == 0)
    stub.inflate()
    host.run_sync(lambda: None)
    check("viewstub_after", lambda: stub.inflated and stub.get_inflated() is not None)
    tr = SharedElementTransition(source="hero", target="detail")
    check("transition_resolve", lambda: anim_mod.resolve_transition("fade") is not None
          and anim_mod.resolve_transition(tr) is tr)
    multi = SharedElementTransition(pairs=[("a", "b"), ("c", "d")])
    rev = multi.reversed()
    check("transition_reversed_pairs", lambda: len(multi.pairs) == 2
          and rev.pairs == [("b", "a"), ("d", "c")])

    # 10. Cross-process state snapshot primitives
    from wumin.ui.state import export_persisted_state, restore_persisted_state
    persisted = State("init", persist="suite_key")
    persisted.set("saved")
    persisted_snapshot = export_persisted_state()
    persisted.set("changed")
    restore_persisted_state({"suite_key": "restored"})
    check("state_persist_restore", lambda: persisted.get() == "restored"
          and persisted_snapshot.get("suite_key") == "saved")
    restore_persisted_state({"suite_late": 42})
    late_state = State(0, persist="suite_late")
    check("state_persist_late", lambda: late_state.get() == 42)

    router_a = Router(routes={"/x": lambda p: Page(Text("x")),
                              "/y": lambda p: Page(Text("y"))}, initial="/x")
    router_b = Router(routes={"/x": lambda p: Page(Text("x")),
                              "/y": lambda p: Page(Text("y"))}, initial="/x")
    router_a._prepare_tree()
    host.run_sync(lambda: router_a._build_tree_main(None))
    router_a._bind_reactive_tree()
    router_a.start()
    router_a.push("/y")
    router_snapshot = router_a.export_state()
    router_b._prepare_tree()
    host.run_sync(lambda: router_b._build_tree_main(None))
    router_b._bind_reactive_tree()
    restored_ok = router_b.restore_stack(router_snapshot)
    check("router_restore_stack", lambda: restored_ok
          and router_b.stack_depth == 2
          and router_b.current[0] == "/y")
    host.run_sync(lambda: router_a._dispose_subtree())
    host.run_sync(lambda: router_b._dispose_subtree())
    try:
        host.set_saved_state('{"roundtrip":true}')
        check("activity_saved_state", lambda: host.take_saved_state() == '{"roundtrip":true}')
    except Exception:
        RESULTS.append({"name": "activity_saved_state", "ok": False})
    host.run_sync(lambda: mat_root._dispose_subtree())

    # 8. JNI refs sanity
    import javabridge
    if hasattr(javabridge, "diag_get"):
        check("jni_live_refs", lambda: int(javabridge.diag_get()["jni_live_refs"]) >= 0)
    else:
        RESULTS.append({"name": "jni_live_refs", "ok": None, "note": "requires diagnostic native build"})

    # dispose root
    host.run_sync(lambda: root._dispose_subtree())
    host.run_sync(lambda: root2._dispose_subtree())
    host.run_sync(lambda: w._dispose_subtree())


def _write_report():
    passed = sum(1 for r in RESULTS if r["ok"])
    failed = [r for r in RESULTS if r["ok"] is False]
    payload = {"passed": passed, "failed": len(failed),
               "skipped": len(RESULTS) - passed - len(failed), "results": RESULTS}
    print("REBUILD_SUITE " + json.dumps(payload, ensure_ascii=False))
    with open("/sdcard/PYScripts/ui_suite_rebuild.json", "w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False)


app = App()


@app
def page():
    return Column(Text("WuminPy UI rebuild suite"), padding="16dp", spacing="8dp")


def _exercise():
    try:
        run_tests()
    except Exception:
        import traceback
        RESULTS.append({"name": "rebuild_exception", "ok": False, "error": traceback.format_exc()})
    try:
        _write_report()
    finally:
        app.stop()


app.on_create(lambda: threading.Thread(target=_exercise, name="RebuildSuite").start())
app.run()
