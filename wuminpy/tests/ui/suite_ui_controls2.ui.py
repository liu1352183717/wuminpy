"""Controls & XML include/merge suite (Tabs, NavigationRail, SwipeRefresh)."""
import json
import threading

from wumin.ui import (
    App, Column, Row, Text, Button, State, Card, Tabs, NavigationRail, BottomNav, SwipeRefresh,
    xml as x,
)
from wumin.ui.host import get_host

RESULTS = []
changes = []
refresh_events = []

tab_state = State(0)
rail_state = State(1)
refreshing = State(False)


def check(name, fn):
    try:
        ok = bool(fn())
        RESULTS.append({"name": name, "ok": ok})
    except Exception as exc:
        import traceback
        traceback.print_exc()
        RESULTS.append({"name": name, "ok": False, "error": repr(exc)})


def build_page():
    return Column(
        Text("Controls 2", text_size="22sp"),
        Tabs(["Tab A", "Tab B", "Tab C"], selected=tab_state, on_change=changes.append),
        Row(
            NavigationRail(["R1", "R2", "R3"], selected=rail_state,
                           on_change=lambda i: changes.append(("rail", i))),
            Column(
                Text("selected: "),
                Text(tab_state),
                Text(rail_state),
                Button("Refresh", on_click=lambda: refreshing.set(True)),
            ),
            spacing="12dp",
            width="match_parent",
        ),
        SwipeRefresh(
            Column(Card(Text("Pull to refresh content")), padding="12dp"),
            on_refresh=lambda: refresh_events.append("refresh"),
            refreshing=refreshing,
        ),
        padding="16dp",
        spacing="12dp",
    )


def run_tests():
    host = get_host()
    # XML include
    res = x.ResourceResolver({"@string/title": "Included Title"})
    res.add_layout(
        "row_item",
        '<TextView android:id="@+id/inner" android:text="@string/title" android:text_size="16sp"/>',
    )
    root = x.inflate(
        '<Column><include layout="@layout/row_item" android:id="@+id/inc"/></Column>',
        resources=res,
    )
    check("include_child", lambda: len(root._children) == 1)
    check("include_id", lambda: "inc" in root._xml_ids and "inner" in root._xml_ids)
    check("include_text", lambda: root._children[0]._plain.get("text") == "Included Title")
    # XML merge
    res.add_layout(
        "merge_two",
        '<merge><TextView android:text="MA"/><TextView android:text="MB"/></merge>',
    )
    root2 = x.inflate(
        '<Column><include layout="@layout/merge_two"/></Column>',
        resources=res,
    )
    check("merge_children", lambda: [c._plain.get("text") for c in root2._children] == ["MA", "MB"])
    # include cycle
    res.add_layout("loop", '<Column><include layout="@layout/loop"/></Column>')
    def _cycle():
        try:
            x.inflate('<Column><include layout="@layout/loop"/></Column>', resources=res)
            return False
        except x.XmlError as exc:
            return "circular" in str(exc)
    check("include_cycle", _cycle)
    # Tabs
    tabs = Tabs(["A", "B", "C"], selected=tab_state, on_change=changes.append)
    tabs._prepare_tree()
    host.run_sync(lambda: tabs._build_tree_main(None))
    tabs._bind_reactive_tree()
    host.run_sync(lambda: None)
    tabs.select(2)
    host.run_sync(lambda: None)
    check("tabs_select", lambda: tabs.selected_index() == 2 and tab_state.get() == 2)
    check("tabs_callback", lambda: 2 in changes)
    tab_state.set(1)
    host.run_sync(lambda: None)
    check("tabs_state_tracks", lambda: tabs.selected_index() == 1
          and host.run_sync(lambda: tabs.view.getSelectedTabPosition()) == 1)
    host.run_sync(lambda: tabs._dispose_subtree())
    # NavigationRail
    rail = NavigationRail(["X", "Y", "Z"], selected=rail_state, on_change=lambda i: changes.append(("rail", i)))
    rail._prepare_tree()
    host.run_sync(lambda: rail._build_tree_main(None))
    rail._bind_reactive_tree()
    rail.select(0)
    host.run_sync(lambda: None)
    check("rail_select", lambda: rail.selected_index() == 0 and ("rail", 0) in changes)
    bottom = BottomNav(["One", "Two", "Three"], selected=rail_state)
    bottom._mount_tree()
    rail_state.set(2)
    check("navigation_state_tracks", lambda: host.run_sync(lambda: all(
        w.selected_index() == 2 and w.view.getSelectedItemId() == w._ITEM_ID_BASE + 2
        for w in (bottom, rail))))
    bottom._dispose_subtree()
    host.run_sync(lambda: rail._dispose_subtree())
    # SwipeRefresh mounted in live App (classpath dependency check)
    check("swipe_visible", lambda: host.run_sync(
        lambda: app._root._children[-1].view.isAttachedToWindow()))
    check("refreshing_state", lambda: bool(refreshing.get()) is False)
    host.run_sync(lambda: None)


app = App(build_page)


def _exercise():
    try:
        run_tests()
    except Exception:
        import traceback
        RESULTS.append({"name": "controls_exception", "ok": False, "error": traceback.format_exc()})
    try:
        print("CONTROLS2_SUITE " + json.dumps(RESULTS, ensure_ascii=False))
        with open("/sdcard/PYScripts/ui_suite_controls2.json", "w", encoding="utf-8") as fh:
            json.dump(RESULTS, fh, ensure_ascii=False)
    finally:
        app.stop()


app.on_create(lambda: threading.Thread(target=_exercise, name="ControlsSuite").start())
app.run()
