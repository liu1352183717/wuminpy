"""Regression checks for widget event identity, scope callbacks, router
reentrancy and add_all ownership validation.

Run through ``run_ui_all.py`` like the other suites; the report is written to
``/sdcard/PYScripts/ui_suite_boundaries.json``.
"""
import json
import traceback

from wumin.ui import App, Button, Column, Computed, LazyColumn, Page, Row, State, Text
from wumin.ui.host import get_host
from wumin.ui.scheduler import sleep
from wumin.ui.scope import current_scope, delay, launch, on_cleanup, watch
from wumin.ui.view import get_widget_by_key

RESULT = "/sdcard/PYScripts/ui_suite_boundaries.json"

checks = []


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


app = App()
records = {"clicks": [], "cleanup": [], "timers": [], "watch": [], "events": []}
widgets = {}
state = State(0)
lifecycle_events = []
bg_state = State("init", persist="ui_boundary_bg")
flags = {"reentrant": False, "did_inner": False, "inner_handle": None}


def clicked(name):
    return lambda *_: records["clicks"].append(name)


def home_hide():
    if flags["reentrant"] and not flags["did_inner"]:
        flags["did_inner"] = True
        records["events"].append("home.hide")
        flags["inner_handle"] = app.router.push("/inner")


@app.route("/", initial=True)
def home():
    widgets["old"] = Button("Old", key="submit", on_click=clicked("old"))
    widgets["home"] = Button("Home", key="same", on_click=clicked("home"))
    widgets["box"] = Column(widgets["old"])
    widgets["own"] = Column()
    return Page(widgets["box"], widgets["home"], widgets["own"], on_hide=home_hide)


@app.route("/detail")
def detail():
    widgets["detail_btn"] = Button("Detail", key="same", on_click=clicked("detail"))
    return Page(widgets["detail_btn"])


@app.route("/backscope")
def backscope():
    records["builder_scope"] = current_scope().name
    on_cleanup(lambda: records["cleanup"].append("builder"))

    def back():
        records["back_scope"] = current_scope().name
        on_cleanup(lambda: records["cleanup"].append("back"))
        delay(0.06, lambda: records["timers"].append("back"))
        watch(state, lambda value: records["watch"].append(value), immediate=False)
        return False

    return Page(Text("Back scope"), on_back=back)


@app.route("/timer")
def timer_page():
    def first():
        records["nested_scope"] = current_scope().name
        on_cleanup(lambda: records["cleanup"].append("nested"))
        delay(0.06, lambda: records["timers"].append("nested"))
        app.router.back()
        records["after_nested_back"] = list(records["cleanup"])

    on_cleanup(lambda: records["cleanup"].append("timer_builder"))
    delay(0.12, lambda: records["timers"].append("builder"))
    delay(0.02, first)
    return Page(Text("Timer"))


@app.route("/inner")
def inner():
    return Page(Text("inner"))


@app.route("/target")
def target():
    return Page(Text("target"))


@app.route("/async")
def async_page():
    owner = current_scope()

    async def work():
        await sleep(0)
        records["async_owner"] = current_scope() is owner
        on_cleanup(lambda: records["cleanup"].append("async"))
        watch(state, lambda v: records["watch"].append(v), immediate=False)
        delay(0.08, lambda: records["timers"].append("async"))

    flags["task"] = launch(work)
    return Page(Text("async"))


@app.route("/queue")
def queued_page():
    def enqueue(_params):
        args = {"id": 1}
        flags["failed"] = app.router.push("/broken", on_result=records["failed_results"].append)
        flags["queued"] = app.router.push("/destination", args)
        args["id"] = 2

    return Page(Text("queue"), on_create=enqueue)


@app.route("/broken")
def broken_page():
    raise ValueError("intentional route builder failure")


@app.route("/destination")
def destination(params):
    records["destination"] = params["id"]
    return Page(Text("destination"))


async def exercise():
    host = get_host()

    def native_click(widget):
        return bool(host.run_sync(lambda: widget.view.performClick()))

    def snapshot_stack():
        router = app.router

        def read():
            rows = []
            for path, _params, widget, _handle in list(router._stack):
                rows.append({
                    "path": path,
                    "python_visible": bool(getattr(widget, "_route_visible", False)),
                    "native_visible": int(widget.view.getVisibility()),
                    "view_index": int(router.view.indexOfChild(widget.view)),
                })
            return rows

        return host.run_sync(read)

    try:
        await sleep(0.15)

        # 1. Queued event identity is independent of the user-visible key.
        old = widgets["old"]
        check("old_button_click_queued", native_click(old))
        widgets["box"].remove(old)
        new = Button("New", key="submit", on_click=clicked("new"))
        widgets["box"].add(new)
        await sleep(0.08)
        check("old_click_not_delivered_to_new", records["clicks"] == [],
              clicks=list(records["clicks"]))
        check("new_button_click_queued", native_click(new))
        await sleep(0.08)
        check("new_click_delivered", records["clicks"] == ["new"],
              clicks=list(records["clicks"]))

        # 2. Reusing a key across pages restores the older live widget.
        home_btn = widgets["home"]
        check("home_click_before_detail", native_click(home_btn))
        await sleep(0.08)
        app.router.push("/detail")
        await sleep(0.05)
        detail_btn = widgets["detail_btn"]
        check("detail_key_maps_detail", get_widget_by_key("same") is detail_btn)
        check("detail_click_queued", native_click(detail_btn))
        await sleep(0.08)
        app.router.back()
        await sleep(0.05)
        check("home_key_restored_after_pop", get_widget_by_key("same") is home_btn)
        check("home_click_after_pop", native_click(home_btn))
        await sleep(0.08)
        check("home_callback_alive_after_pop",
              records["clicks"].count("home") == 2,
              clicks=list(records["clicks"]))

        # 3. on_back and timers run inside the owning page scope.
        app.router.push("/backscope")
        await sleep(0.05)
        records["back_result"] = app.router.on_system_back()
        await sleep(0.12)
        state.set(1)
        await sleep(0.08)
        check("on_back_scope_is_page",
              records.get("builder_scope") == "page:/backscope"
              and records.get("back_scope") == "page:/backscope",
              builder_scope=records.get("builder_scope"),
              back_scope=records.get("back_scope"))
        check("on_back_cleanup_runs_with_page",
              "back" in records["cleanup"] and "builder" in records["cleanup"],
              cleanup=list(records["cleanup"]))
        check("on_back_timer_stopped", "back" not in records["timers"],
              timers=list(records["timers"]))
        check("on_back_watch_stopped", records["watch"] == [],
              watch=list(records["watch"]))

        # 4. A timer registered by a timer callback belongs to that timer's scope.
        app.router.push("/timer")
        await sleep(0.08)
        check("nested_timer_scope_is_page",
              records.get("nested_scope") == "page:/timer",
              nested_scope=records.get("nested_scope"))
        check("nested_timer_cleanup_runs_with_page",
              "nested" in records.get("after_nested_back", [])
              and "timer_builder" in records.get("after_nested_back", []),
              cleanup=list(records.get("after_nested_back", [])))
        await sleep(0.2)
        check("nested_timers_stopped", records["timers"] == [],
              timers=list(records["timers"]))

        # 5. Navigation requested from on_hide waits for the outer navigation.
        flags["inner_handle"] = None
        flags["did_inner"] = False
        flags["reentrant"] = True
        app.router.push("/target")
        await sleep(0.05)
        snap = snapshot_stack()
        visible = [row["path"] for row in snap if row["native_visible"] == 0]
        shown = [row["path"] for row in snap if row["python_visible"]]
        check("router_nested_push_only_top_visible",
              [row["path"] for row in snap] == ["/", "/target", "/inner"]
              and visible == shown == [snap[-1]["path"]],
              stack=snap, events=list(records["events"]))
        app.router.back()
        await sleep(0.05)
        snap2 = snapshot_stack()
        visible2 = [row["path"] for row in snap2 if row["native_visible"] == 0]
        shown2 = [row["path"] for row in snap2 if row["python_visible"]]
        check("router_nested_back_shows_target",
              [row["path"] for row in snap2] == ["/", "/target"]
              and visible2 == shown2 == ["/target"],
              stack=snap2)
        check("router_nested_handle_resolved",
              flags["inner_handle"] is not None and flags["inner_handle"].is_done())
        app.router.back()
        await sleep(0.05)
        flags["reentrant"] = False

        # 6. add_all validates the whole batch before mutating the container.
        box = widgets["own"]

        def native_count():
            return host.run_sync(lambda: int(box.view.getChildCount()))

        check("ownership_initial_empty",
              len(box._children) == 0 and native_count() == 0)
        dup = Text("dup")
        duplicate_rejected = False
        try:
            box.add(dup, dup)
        except ValueError as exc:
            duplicate_rejected = True
            records["duplicate_error"] = str(exc)
        check("duplicate_add_rejected_atomically",
              duplicate_rejected and len(box._children) == 0 and native_count() == 0,
              error=records.get("duplicate_error"))
        box.add(dup)
        await sleep(0.02)
        added = (len(box._children), native_count())
        box.remove(dup)
        box.remove(dup)
        await sleep(0.02)
        removed = (len(box._children), native_count())
        check("duplicate_attempt_no_native_leftovers",
              added == (1, 1) and removed == (0, 0), added=added, removed=removed)

        disposed_rejected = False
        try:
            box.add(dup)  # dup was disposed by remove()
        except ValueError:
            disposed_rejected = True
        check("disposed_child_rejected",
              disposed_rejected and len(box._children) == 0 and native_count() == 0)

        parented = Text("parented")
        box.add(parented)
        parent_rejected = False
        try:
            box.add(parented)
        except ValueError:
            parent_rejected = True
        check("already_parented_child_rejected",
              parent_rejected and len(box._children) == 1 and native_count() == 1)
        box.remove(parented)

        self_rejected = False
        try:
            box.add(box)
        except ValueError:
            self_rejected = True
        check("self_cycle_rejected",
              self_rejected and len(box._children) == 0 and native_count() == 0)

        outer = Column()
        inner_box = Column()
        outer.add(inner_box)
        ancestor_rejected = False
        try:
            inner_box.add(outer)
        except ValueError:
            ancestor_rejected = True
        check("ancestor_cycle_rejected",
              ancestor_rejected and len(inner_box._children) == 0
              and len(outer._children) == 1)
        outer._dispose_subtree()

        app.router.push("/async")
        await flags["task"]
        app.router.back()
        state.set(2)
        await sleep(0.13)
        check("async_page_owner_after_await", records.get("async_owner") is True)
        check("async_page_resources_disposed", "async" in records["cleanup"]
              and not records["watch"] and not records["timers"])

        records["failed_results"] = []
        app.router.push("/queue")
        failed, queued = flags["failed"], flags["queued"]
        check("failed_queued_route_settled", failed.is_done()
              and records["failed_results"] == [None])
        check("queued_params_snapshot", records.get("destination") == 1
              and queued.params == app.router.current[1] == {"id": 1})
        app.router.back("done")
        check("queue_continues_after_failure", queued.is_done()
              and queued.result == "done" and app.router.current[0] == "/queue")
        app.router.back()

        # 7. A failed Computed recomputation must retrack the dependencies it
        # read before raising and release inputs from the abandoned branch.
        mode = State("ok")
        old_dep = State(1)
        new_dep = State(-1)

        def derive():
            if mode() == "ok":
                return old_dep()
            value = new_dep()
            if value < 0:
                raise ValueError("negative")
            return value

        derived = Computed(derive)
        seen_derived = []
        derived.subscribe(seen_derived.append)
        mode.set("alt")
        check("computed_failure_retracks_new_dependency",
              derived._on_dep in mode._subs
              and derived._on_dep in new_dep._subs
              and derived._on_dep not in old_dep._subs)
        new_dep.set(5)
        check("computed_recovers_after_failure",
              derived() == 5 and seen_derived == [5], seen=list(seen_derived))
        derived.dispose()
        check("computed_releases_dependencies",
              not mode._subs and not new_dep._subs and not old_dep._subs)

        # 8. For rebuild failures must clean up rows created by this attempt.
        from wumin.ui.dynamic import For, Show

        for_items = State(["a", "b"])
        created_rows = []

        def make_row(value):
            if value == "boom":
                raise ValueError("factory boom")
            row = Text(value, key="for-" + value)
            created_rows.append(row)
            return row

        rows = For(for_items, make_row, key=lambda value: value)
        rows._mount_tree()
        baseline_rows = list(rows._children)
        try:
            rows._rebuild(["new", "boom"])
        except ValueError:
            pass
        partial_rows = [w for w in created_rows if w._key == "for-new"]
        check("for_factory_failure_rolls_back_partial_rows",
              len(partial_rows) == 1 and partial_rows[0]._disposed
              and rows._children == baseline_rows)
        rows._dispose_subtree()

        dup_holder = {}

        def duplicate_factory(value):
            if value in ("x", "y"):
                return dup_holder["shared"]
            return Text(value)

        duplicate_rows = For(State(["a"]), duplicate_factory, key=lambda value: value)
        duplicate_rows._mount_tree()
        baseline_duplicate = list(duplicate_rows._children)
        dup_holder["shared"] = Text("shared")
        try:
            duplicate_rows._rebuild(["x", "y"])
        except ValueError:
            pass
        check("for_validation_failure_disposes_new_rows",
              dup_holder["shared"]._disposed
              and duplicate_rows._children == baseline_duplicate)
        duplicate_rows._dispose_subtree()

        initial_created = []

        def initial_factory(value):
            if value == "boom":
                raise ValueError("initial boom")
            row = Text(value, key="for-init-" + value)
            initial_created.append(row)
            return row

        initial_rows = For(State(["ok", "boom"]), initial_factory, key=lambda value: value)
        try:
            initial_rows._mount_tree()
        except ValueError:
            pass
        check("for_initial_factory_failure_disposes_partial_rows",
              len(initial_created) == 1 and initial_created[0]._disposed)
        initial_rows._dispose_subtree()

        foreign_widget = Text("foreign")
        foreign_owner = Column(foreign_widget)
        foreign_rows = For(State(["a"]), lambda value: Text(value),
                           key=lambda value: value)
        foreign_rows._mount_tree()
        baseline_foreign = list(foreign_rows._children)

        def foreign_then_boom(value):
            if value == "foreign":
                return foreign_widget
            raise ValueError("after foreign")

        try:
            foreign_rows._rows(["foreign", "boom"])
        except ValueError:
            pass
        check("for_factory_failure_keeps_foreign_widget",
              not foreign_widget._disposed
              and foreign_owner._children == [foreign_widget]
              and foreign_rows._children == baseline_foreign)

        foreign_check_created = []

        def foreign_validation_factory(value):
            if value == "foreign":
                return foreign_widget
            row = Text(value, key="for-foreign-" + value)
            foreign_check_created.append(row)
            return row

        foreign_check_rows = For(State(["a"]), foreign_validation_factory,
                                 key=lambda value: value)
        foreign_check_rows._mount_tree()
        baseline_foreign_validation = list(foreign_check_rows._children)
        foreign_check_created.clear()
        validation_error = None
        try:
            foreign_check_rows._rebuild(["new", "foreign"])
        except ValueError as exc:
            validation_error = str(exc)
        check("for_validation_failure_keeps_foreign_widget",
              not foreign_widget._disposed
              and foreign_owner._children == [foreign_widget]
              and len(foreign_check_created) == 1
              and foreign_check_created[0]._disposed
              and foreign_check_rows._children == baseline_foreign_validation,
              foreign_disposed=foreign_widget._disposed,
              owner_kept=foreign_owner._children == [foreign_widget],
              created_count=len(foreign_check_created),
              created_disposed=[row._disposed for row in foreign_check_created],
              rows_intact=foreign_check_rows._children == baseline_foreign_validation,
              error=validation_error,
              children=len(foreign_check_rows._children),
              baseline=len(baseline_foreign_validation))
        foreign_check_rows._dispose_subtree()
        foreign_rows._dispose_subtree()
        foreign_owner._dispose_subtree()

        # Initial validation must not leave the first row parented or subscribed.
        for kind in ("duplicate", "foreign"):
            fresh_row = Text("fresh")
            external = Text("foreign")
            owner = Column(external)
            source = State([1, 2])
            initial = For(lambda: source(), lambda item:
                          fresh_row if kind == "duplicate" or item == 1 else external)
            rejected = False
            try:
                widgets["own"].add(initial)
            except ValueError:
                rejected = True
            check("for_initial_atomic_" + kind,
                  rejected and not initial._children and not source._subs
                  and fresh_row._disposed and fresh_row._parent is None
                  and external._parent is owner and not external._disposed)
            initial._dispose_subtree()
            owner._dispose_subtree()

        # A failed update on a hidden page must not promote its key over the
        # detail page. Removing the detail page still restores the original row.
        duplicate = Text("dup")
        lower = For(State([1]), lambda item: Text("old", key="same") if item == 1 else duplicate)
        widgets["own"].add(lower)
        app.router.push("/detail")
        try:
            lower._rebuild([2, 3])
        except ValueError:
            pass
        check("for_rollback_keeps_visible_key",
              duplicate._disposed and get_widget_by_key("same") is widgets["detail_btn"])
        app.router.back()
        check("for_rollback_restores_hidden_key",
              get_widget_by_key("same") is lower._children[0])
        widgets["own"].remove(lower)

        # A later sibling can change a source after the initial snapshot, before
        # subscriptions exist. No second write should be needed to catch up.
        visible = State(True)
        source = State(["a"])
        shown = Show(visible, Text("visible"))
        attached = Show(visible, Text("attached"), mode="mount")
        early = For(source, Text)

        class ChangeOnPrepare(Text):
            def _prepare_reactive(self):
                super()._prepare_reactive()
                visible.set(False)
                source.set(["a", "b"])

        group = Column(shown, attached, early, ChangeOnPrepare("last"))
        widgets["own"].add(group)
        await sleep(0.08)
        visibility, attached_count, row_count = host.run_sync(lambda: (
            int(shown.view.getVisibility()), int(attached.view.getChildCount()),
            int(early.view.getChildCount())))
        check("show_catches_up_at_bind", visibility == 8 and attached_count == 0,
              visibility=visibility, attached=attached_count)
        check("for_catches_up_at_bind", early._item_values == ["a", "b"] and row_count == 2,
              rows=row_count)
        visible.set(True)
        await sleep(0.08)
        check("show_stays_live_after_catchup", host.run_sync(lambda: (
            int(shown.view.getVisibility()), int(attached.view.getChildCount()))) == (0, 1))
        widgets["own"].remove(group)
        check("structural_catchup_unsubscribed", not visible._subs and not source._subs)

        # Progressive mounting binds before building any native children.
        pending = State([1])
        late = For(pending, lambda n: Text(str(n)))
        once = For(iter(["single"]), Text)

        class ChangeOnBind(Text):
            def _bind_reactive(self):
                super()._bind_reactive()
                pending.set([1, 2])
                pending.set([1, 3, 4])

        progressive = Column(late, once, ChangeOnBind("last"))
        completed = []
        try:
            job = progressive.mount_progressive(
                budget_ms=2, on_done=lambda _: completed.append(list(late._item_values)))
            for _ in range(100):
                if completed or job.error:
                    break
                await sleep(0.02)
            actual = host.run_sync(lambda: int(late.view.getChildCount()))
            check("for_progressive_prebuild_updates", completed == [[1, 3, 4]]
                  and actual == 3 and late.stats["rebuilds"] == 1,
                  completed=completed, rows=actual, stats=late.stats)
            check("for_iterator_consumed_once", once._item_values == ["single"]
                  and once.stats["rebuilds"] == 0)
            pending.set([5])
            check("for_progressive_stays_live", late._item_values == [5]
                  and host.run_sync(lambda: int(late.view.getChildCount())) == 1)
        finally:
            progressive._dispose_subtree()
        check("for_progressive_unsubscribed", not pending._subs)

        # 9. High-frequency template refresh keeps row values, click targets
        # and reusable holder counts consistent.
        lazy_items = State(list(range(80)))
        lazy_clicks = []

        class LazyRow:
            def create(self):
                self.label = Text("")
                self.button = Button("open")
                return Row(self.label, self.button)

            def bind(self, item):
                self.label.text = str(item)

                def on_open():
                    lazy_clicks.append(item)

                self.button.on_click(on_open)

        lazy = LazyColumn(lazy_items, template=LazyRow, key=lambda i: i,
                          initial_batch=4, height="240dp")
        widgets["own"].add(lazy)
        await sleep(0.7)
        for step in range(40):
            lazy_items.set([(step * 13 + i) % 120 for i in range(80)])
        await sleep(0.8)
        lazy_ctrl = lazy._controller
        rebound = all(child._children[0]._resolved.get("text") == str(item)
                      for child, item in lazy_ctrl._views.values())
        check("lazy_rapid_template_refresh_rebinds",
              rebound and bool(lazy_ctrl._views)
              and len(lazy_ctrl._templates) == len(lazy_ctrl._views),
              views=len(lazy_ctrl._views), templates=len(lazy_ctrl._templates))
        target = next(((child, item) for child, item in lazy_ctrl._views.values()
                       if child._view.isAttachedToWindow()), None)
        if target is None:
            check("lazy_rapid_template_click_uses_current_item", False,
                  error="no attached row")
        else:
            target_child, target_item = target
            lazy_clicks.clear()
            sent = bool(host.run_sync(
                lambda: target_child._children[1].view.performClick()))
            await sleep(0.15)
            check("lazy_rapid_template_click_uses_current_item",
                  sent and lazy_clicks == [target_item],
                  clicks=list(lazy_clicks), item=target_item)
        widgets["own"].clear()
        await sleep(0.2)
        check("lazy_rapid_template_released",
              not lazy_ctrl._views and not lazy_ctrl._templates
              and not lazy_items._subs)

        # 10. App lifecycle hooks and persistence snapshot wiring.
        lifecycle_events.clear()
        bg_state.set("saved")
        host.events.put(("lifecycle", "pause", ""))
        await sleep(0.12)
        raw_saved = host.take_saved_state()
        try:
            saved_payload = json.loads(raw_saved) if raw_saved else {}
        except Exception:
            saved_payload = {}
        host.events.put(("lifecycle", "resume", ""))
        await sleep(0.12)
        check("app_lifecycle_pause_saves_persisted_state",
              lifecycle_events[:2] == ["pause", "resume"]
              and saved_payload.get("states", {}).get("ui_boundary_bg") == "saved",
              events=list(lifecycle_events), saved=saved_payload)

        from wumin.ui.theme import subscribe_theme

        theme_events = []
        unsubscribe_theme = subscribe_theme(lambda: theme_events.append("theme"))
        try:
            host.events.put(("lifecycle", "configuration", ""))
            await sleep(0.12)
        finally:
            unsubscribe_theme()
        check("configuration_event_reapplies_theme", bool(theme_events))
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_start(lambda: lifecycle_events.append("start"))
app.on_resume(lambda: lifecycle_events.append("resume"))
app.on_pause(lambda: lifecycle_events.append("pause"))
app.on_stop(lambda: lifecycle_events.append("stop"))
app.on_create(lambda: app.launch(exercise()))
app.run()
with open(RESULT, "w", encoding="utf-8") as out:
    json.dump(checks, out, ensure_ascii=False)
