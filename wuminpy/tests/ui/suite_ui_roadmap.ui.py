"""Roadmap regressions: coalesced list batches and ordered reads.

Run through MCP ``python_run`` like the other suites; results are written to
/sdcard/PYScripts/ui_suite_roadmap.json.
"""
import json
import time
import traceback

from wumin.jtypes import jint
from wumin.ui import App, Column, For, Input, Row, Scroll, State, Text, batch
from wumin.ui.host import get_host

results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


status = State("boot")
app = App(Column(Text(status)))


def test_for_batch(host):
    items = State([["row-%d" % i, "v0"] for i in range(100)])

    def factory(item):
        if item[0] == "row-10":
            return Input(item[1], key="r-" + item[0])
        return Text(item[1], key="r-" + item[0])

    rows = For(items, factory, key=lambda item: item[0])
    scroll = Scroll(rows)
    holder = Column()
    app.root.add(holder)
    holder.add(scroll)
    host.sync()

    before = list(rows._children)
    views_before = [widget._view for widget in before]
    edit = rows._children[10]
    edit_view = edit._view
    host.run_sync(lambda: edit_view.requestFocus())
    host.run_sync(lambda: edit_view.setSelection(jint(2)))
    host.run_sync(lambda: scroll.view.scrollTo(jint(0), jint(50)))
    host.sync()
    focused_before = host.run_sync(lambda: bool(edit_view.hasFocus()))
    selection_before = host.run_sync(lambda: int(edit_view.getSelectionStart()))
    scroll_before = host.run_sync(lambda: int(scroll.view.getScrollY()))

    base = rows.stats
    with batch():
        for step in range(10):
            updated = list(items.get())
            updated[51] = ["row-51", "step-%d" % step]
            items.set(updated)
    host.sync()
    stats = rows.stats
    final_text = host.run_sync(lambda: str(rows._children[51].view.getText()))
    others_same = all(
        rows._children[i] is before[i] and rows._children[i]._view is views_before[i]
        for i in range(100)
        if i != 51
    )
    check(
        "for_batch_coalesced",
        # State delivers only the final list once, so For sees one deferred change.
        stats["deferred"] - base["deferred"] == 1
        and stats["rebuilds"] - base["rebuilds"] == 1
        and final_text == "step-9"
        and others_same
        and rows.stats["rows_created"] - base["rows_created"] == 1,
        deferred=stats["deferred"] - base["deferred"],
        rebuilds=stats["rebuilds"] - base["rebuilds"],
        created=stats["rows_created"] - base["rows_created"],
        final=final_text,
        last_rebuild_ms=stats["last_rebuild_ms"],
    )
    check(
        "for_batch_keeps_other_rows",
        host.run_sync(lambda: rows._children[10]._view is edit_view)
        and host.run_sync(lambda: bool(edit_view.hasFocus())) == focused_before
        and host.run_sync(lambda: int(edit_view.getSelectionStart())) == selection_before
        and host.run_sync(lambda: int(scroll.view.getScrollY())) == scroll_before,
        focused=focused_before,
        selection=selection_before,
        scroll_y=scroll_before,
    )

    # A synchronous read in the middle of a batch commits only what came before
    # it; the remaining writes coalesce into one more rebuild after the read.
    base2 = rows.stats
    with batch():
        updated = list(items.get())
        updated[52] = ["row-52", "mid"]
        items.set(updated)
        mid_read = host.run_sync(lambda: str(rows._children[52].view.getText()))
        for step in range(3):
            updated = list(items.get())
            updated[52] = ["row-52", "end-%d" % step]
            items.set(updated)
    host.sync()
    after = rows.stats
    end_text = host.run_sync(lambda: str(rows._children[52].view.getText()))
    check(
        "for_batch_mid_read",
        mid_read == "mid"
        and end_text == "end-2"
        and after["rebuilds"] - base2["rebuilds"] == 2
        and after["deferred"] - base2["deferred"] == 2,
        mid=mid_read,
        end=end_text,
        rebuilds=after["rebuilds"] - base2["rebuilds"],
        deferred=after["deferred"] - base2["deferred"],
    )

    # A plain callback ends the coalescing segment: the list update before it
    # has already been committed when the callback runs.
    seen = []
    with batch():
        updated = list(items.get())
        updated[53] = ["row-53", "cb"]
        items.set(updated)
        host.post(lambda: seen.append(str(rows._children[53]._view.getText())))
        updated = list(items.get())
        updated[53] = ["row-53", "after-cb"]
        items.set(updated)
    host.sync()
    check(
        "for_batch_callback_barrier",
        seen == ["cb"]
        and host.run_sync(lambda: str(rows._children[53].view.getText())) == "after-cb",
        seen=seen,
    )

    # Outside an explicit batch each list update still applies immediately.
    base3 = rows.stats
    updated = list(items.get())
    updated[54] = ["row-54", "direct"]
    items.set(updated)
    check(
        "for_outside_batch_sync",
        rows.stats["rebuilds"] - base3["rebuilds"] == 1
        and host.run_sync(lambda: str(rows._children[54].view.getText())) == "direct",
        rebuilds=rows.stats["rebuilds"] - base3["rebuilds"],
    )

    host.run_sync(lambda: app.root.remove(holder))
    check("for_holder_removed", holder._disposed and rows._disposed)


def test_progressive_mount(host):
    # Ordinary containers build in frame slices; the first slice returns early
    # with the root shell attached and text batches split across later frames.
    root = Column(*[Text("row-%d" % i) for i in range(300)])
    started = time.perf_counter()
    job = root.mount_progressive(budget_ms=2.0)
    first = job.stats
    first_elapsed_ms = round(1000 * (time.perf_counter() - started), 2)
    check(
        "progressive_first_slice_returns_early",
        root._mounted and root._view is not None and not job.done,
        done=job.done,
        widgets_built=first["widgets_built"],
        first_ms=first_elapsed_ms,
    )
    if not job.wait(12):
        job.cancel()
        raise TimeoutError("progressive mount did not finish")
    stats = job.stats
    child_count = host.run_sync(lambda: int(root._view.getChildCount()))
    views_ready = all(child._view is not None and child._mounted for child in root._children)
    check(
        "progressive_mount_completes_all_children",
        child_count == 300
        and len(root._children) == 300
        and views_ready
        and stats["text_batched"] == 300
        and stats["text_batch_calls"] == 38
        and stats["root_build_ms"] > 0
        and host.run_sync(lambda: all(
            str(root._view.getChildAt(i).getText()) == "row-%d" % i for i in range(292, 300)
        ))
        and stats["slices"] >= 2
        and stats["frames"] >= 1
        and not stats["cancelled"],
        child_count=child_count,
        text_batched=stats["text_batched"],
        text_batch_calls=stats["text_batch_calls"],
        slices=stats["slices"],
        frames=stats["frames"],
        max_slice_ms=round(stats["max_slice_ms"], 2),
    )
    root._dispose_subtree()

    # Adaptive sizes must never absorb a custom subtree or reorder the tail.
    class CustomColumn(Column):
        pass

    nested = CustomColumn(Text("inside"))
    mixed = Column(*[Text("a%d" % i) for i in range(11)], nested,
                   *[Text("b%d" % i) for i in range(10)])
    adaptive = mixed.mount_progressive(budget_ms=2.0, adaptive=True)
    if not adaptive.wait(5):
        adaptive.cancel()
        raise TimeoutError("adaptive mount did not finish")
    report = adaptive.stats
    check(
        "adaptive_batch_boundaries",
        not adaptive.error and report["adaptive"] and report["text_batched"] == 21
        and 4 <= report["text_batch_calls"] <= 21 and report["atomic_subtrees"] == 1
        and host.run_sync(lambda: int(mixed._view.getChildCount()) == 22
                          and str(mixed._view.getChildAt(10).getText()) == "a10"
                          and str(mixed._view.getChildAt(11).getChildAt(0).getText()) == "inside"
                          and str(mixed._view.getChildAt(21).getText()) == "b9"),
        calls=report["text_batch_calls"], atomic=report["atomic_subtrees"],
    )
    mixed._dispose_subtree()

    # Small leaf-only containers are built as one atomic unit instead of one
    # frame per widget (Rows on a form screen are the common hot path).
    small_row = Row(Text("field"), Input("", hint="value", width="120dp"))
    small_root = Column(Text("form"), small_row)
    small_job = small_root.mount_progressive(budget_ms=8.0)
    if not small_job.wait(3.0):
        small_job.cancel()
        raise TimeoutError("small container mount did not finish")
    small_stats = small_job.stats
    check(
        "small_container_built_atomically",
        small_job.done and not small_job.error
        and small_stats["atomic_subtrees"] >= 2
        and small_stats["tree_batch_calls"] >= 1 and small_stats["tree_batched"] >= 1
        and host.run_sync(lambda: int(small_root._view.getChildCount()) == 2
                          and str(small_root._view.getChildAt(1).getChildAt(0).getText()) == "field"),
        atomic=small_stats["atomic_subtrees"],
        containers=small_stats["containers"],
        slices=small_stats["slices"],
    )
    small_root._dispose_subtree()

    rows = Column(*[Row(Text("row-%d" % i), Input("", hint="value")) for i in range(24)])
    # Simulate a tight remainder. A cheap Row estimate must not override
    # the measured cost of the next tree batch, even for one candidate.
    from wumin.ui.mount import MountJob, _Frame
    probe = MountJob(host, rows, 8.0)
    frame = _Frame(rows)
    probe._frames.append(frame)
    probe._cost_ms.update({"tree_batch": 2.4, Row: 0.2})
    check("tight_budget_keeps_tree_estimate",
          probe._tree_batch_size(rows, frame, 2.2) == 1
          and probe._tree_batch_size(rows, frame, 5.1) == 2)
    rows_job = rows.mount_progressive(budget_ms=8.0)
    if not rows_job.wait(6.0):
        rows_job.cancel()
        raise TimeoutError("tree-batched rows did not finish")
    rows_stats = rows_job.stats
    check(
        "progressive_tree_batch_rows",
        rows_job.done and not rows_job.error
        and rows_stats["tree_batched"] == 24
        and 1 <= rows_stats["tree_batch_calls"] < 24
        and host.run_sync(lambda: int(rows._view.getChildCount()) == 24
            and str(rows._view.getChildAt(23).getChildAt(0).getText()) == "row-23"
            and str(rows._view.getChildAt(23).getChildAt(1).getHint()) == "value"),
        tree_batched=rows_stats["tree_batched"],
        calls=rows_stats["tree_batch_calls"],
        slices=rows_stats["slices"],
        predicted_yields=rows_stats.get("predicted_yields"),
    )
    rows._dispose_subtree()

    # Cancelling mid-mount stops further slices and never fires on_done.
    big = Column(*[Text("cancel-%d" % i) for i in range(400)])
    completed = []
    cancel_job = big.mount_progressive(
        budget_ms=0.5, on_done=lambda *args: completed.append("done")
    )
    was_running = not cancel_job.done
    cancel_job.cancel()
    cancel_job.wait(2.0)
    for _ in range(5):
        host.sync()
        time.sleep(0.01)
    host.sync()
    check(
        "progressive_cancel_stops_and_skips_done",
        cancel_job.done and (cancel_job.cancelled if was_running else True)
        and not completed,
        was_running=was_running,
        cancelled=cancel_job.cancelled,
        done_calls=completed,
        slices=cancel_job.stats["slices"],
    )
    big._dispose_subtree()

    # A unit that exceeds the slice budget is recorded separately from slices.
    tiny_root = Column(*[Text("tiny-%d" % i) for i in range(40)])
    tiny_job = tiny_root.mount_progressive(budget_ms=0.001, adaptive=True)
    tiny_job.wait(2.0)
    tiny_stats = tiny_job.stats
    check(
        "progressive_slow_unit_recorded",
        tiny_job.done
        and tiny_stats["max_unit_ms"] > 0
        and tiny_stats["over_budget_units"] >= 1
        and len(tiny_stats["slow_units"]) >= 1
        and "over_budget_slices" in tiny_stats
        and "dropped_frames" in tiny_stats,
        max_unit_ms=round(tiny_stats["max_unit_ms"], 2),
        over_budget_units=tiny_stats["over_budget_units"],
        slow_units=tiny_stats["slow_units"][:2],
        slices=tiny_stats["slices"],
        dropped_frames=tiny_stats["dropped_frames"],
    )
    tiny_root._dispose_subtree()

    # A synchronous direct call still completes the whole tree immediately.
    sync_root = Column(*[Text("sync-%d" % i) for i in range(120)])
    sync_root._prepare_tree()
    host.run_sync(lambda: sync_root._build_tree_main(None))
    sync_root._bind_reactive_tree()
    sync_count = host.run_sync(lambda: int(sync_root._view.getChildCount()))
    check("sync_build_unchanged", sync_count == 120 and not sync_root._mount_job)
    sync_root._dispose_subtree()


def exercise():
    host = get_host()
    started = time.perf_counter()
    try:
        test_for_batch(host)
        test_progressive_mount(host)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        check("elapsed_ms", True, total_ms=round(1000 * (time.perf_counter() - started), 1))
        app.stop()


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_roadmap.json", "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
