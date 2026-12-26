"""Roadmap item 4: build statistics + text batch padding/margin parity."""
import json
import time
import traceback

from wumin.ui import App, Card, Column, Row, Text, Button, Input, State, reset_stats, stats, dimension
from wumin.ui.host import get_host

results = []
status = State("boot")
app = App(Column(Text(status)))


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


def read_view(host, w):
    v = w._view

    def snap():
        lp = v.getLayoutParams()
        return {
            "text": str(v.getText()),
            "width": int(v.getWidth()),
            "height": int(v.getHeight()),
            "lp": (int(lp.width), int(lp.height), float(lp.weight), int(lp.gravity)),
            "pad": (int(v.getPaddingLeft()), int(v.getPaddingTop()),
                    int(v.getPaddingRight()), int(v.getPaddingBottom())),
            "margin": (int(lp.leftMargin), int(lp.topMargin),
                       int(lp.rightMargin), int(lp.bottomMargin)),
            "size": round(float(v.getTextSize()), 2),
            "color": int(v.getCurrentTextColor()),
        }

    return host.run_sync(snap)


def same_layout(host, a, b):
    sa, sb = read_view(host, a), read_view(host, b)
    keys = ("width", "height", "lp", "pad", "margin", "size", "color", "text")
    diffs = {k: (sa[k], sb[k]) for k in keys if sa[k] != sb[k]}
    return not diffs, diffs


def check_factories(host):
    # Subclasses take the ordinary setter path even with identical props.
    class ReferenceInput(Input):
        pass

    class ReferenceButton(Button):
        pass

    class ReferenceLabel(Text):
        pass

    class ReferenceCard(Card):
        pass

    def controls(label, edit, button, card):
        return card(label("label", margin="2dp", layout_gravity="center", weight=1.5),
                    edit("abc", hint="hint", width="90dp"), edit(""),
                    button("go", width="100dp", text_color="#203040", background="#dddddd"),
                    padding="3dp", radius="6dp", width="150dp")

    fast = controls(Text, Input, Button, Card)
    reference = controls(ReferenceLabel, ReferenceInput, ReferenceButton, ReferenceCard)
    plain = Column(*[Text(str(i)) for i in range(9)], spacing="2dp", width="120dp")
    slow = Column(*[ReferenceLabel(str(i)) for i in range(9)], spacing="2dp", width="120dp")
    app.root.add(Row(fast, reference), Row(plain, slow))
    host.sync()
    time.sleep(0.2)
    diffs = [same_layout(host, a, b)[1] for a, b in zip(fast._children, reference._children)]
    check("factory_parity", not any(diffs) and host.run_sync(
        lambda: str(fast._children[1]._view.getHint()) == "hint"
        and fast._children[2]._view.getHint() is None
        and fast._view.getBackground().getCornerRadius() == reference._view.getBackground().getCornerRadius()
    ), diffs=diffs)
    label = fast._children[0]
    check("layout_field_values", host.run_sync(
        lambda: int(label._view.getLayoutParams().gravity) == 0x11
        and float(label._view.getLayoutParams().weight) == 1.5
        and int(label._make_root_lp_main().gravity) == 0x11
    ))
    check("plain_batch_parity", all(same_layout(host, a, b)[0]
                                    for a, b in zip(plain._children, slow._children)))
    fast.set_prop("radius", "10dp")
    fast._children[1].set_prop("hint", "updated")
    fast._children[1].set_prop("text", "new")
    host.sync()
    check("factory_dynamic_updates", host.run_sync(
        lambda: str(fast._children[1]._view.getHint()) == "updated"
        and str(fast._children[1]._view.getText()) == "new"
        and int(fast._view.getBackground().getCornerRadius()) == dimension("10dp")
    ))


def exercise():
    host = get_host()
    started = time.perf_counter()
    try:
        reset_stats()
        pad_opts = ["4dp", "6dp 8dp", "2dp 3dp 4dp 5dp", 0]
        margin_opts = ["2dp", "2dp,4dp", "1dp 2dp 3dp 4dp", "0dp"]
        specs = [
            dict(text="item-%d" % i, text_size=(12 + i),
                 text_color="#223344", padding=pad_opts[i % 4],
                 margin=margin_opts[i % 4], width="160dp")
            for i in range(8)
        ]
        a_col = Column(*[Text(**dict(s)) for s in specs], width="200dp", key="a-col")
        b_col = Column(
            *[Text(**dict(s), on_click=lambda: None) for s in specs],
            width="200dp", key="b-col")
        row = Row(a_col, b_col, key="cmp-row")
        app.root.add(row)
        host.sync()
        time.sleep(0.4)
        host.sync()

        snap = stats()
        tb = snap["text_batch"]
        check(
            "stats_tracks_batch_and_fallback",
            tb["calls"] >= 1 and tb["batched_children"] == 8
            and tb["fallbacks"].get("events", 0) == 8
            and snap["widgets_by_type"].get("TextView", 0) >= 16
            and snap["widgets_by_type"].get("Button", 0) >= 0,
            batch=tb,
            types=snap["widgets_by_type"],
        )

        pair_ok = True
        diff_all = []
        for idx in range(8):
            ok, diffs = same_layout(host, a_col._children[idx], b_col._children[idx])
            if not ok:
                pair_ok = False
                diff_all.append({"index": idx, "diff": diffs})
        check("batch_padding_margin_parity", pair_ok, diffs=diff_all)

        # Dynamic property change on a batched child still updates its native view.
        target = a_col._children[0]
        target.set_prop("text", "changed")
        target.set_prop("padding", "10dp")
        host.sync()
        after = read_view(host, target)
        want_pad = int(dimension("10dp"))
        check("batch_child_dynamic_update",
              after["text"] == "changed" and after["pad"] == (want_pad,) * 4, value=after)
        check_factories(host)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        check("elapsed_ms", True, total_ms=round(1000 * (time.perf_counter() - started), 1))
        app.stop()
        try:
            with open("/sdcard/PYScripts/ui_suite_stats.json", "w", encoding="utf-8") as out:
                json.dump(results, out, ensure_ascii=False)
        except Exception:
            pass


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
