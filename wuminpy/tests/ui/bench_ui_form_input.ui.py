"""Real taps, text input, recycling and keyed form state. Driven by run_form_input.py."""
import json
import time
import traceback

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.ui import App, Button, Column, Input, LazyColumn, Row, State, Text, sleep

clock = JavaClass("android.os.SystemClock")
Rect = JavaClass("android.graphics.Rect")
result = {"clicks": [], "checks": {}, "rows_built": 0}
rows = State(list(range(100)))
external = State("before")
changes = []
pending = {}


def emit(**fields):
    with open(REPORT, "a", encoding="utf-8") as out:
        out.write(json.dumps(fields) + "\n")


def check(name, value):
    result["checks"][name] = bool(value)


def build(i):
    result["rows_built"] += 1
    edit = Input(external if i == 1 else "", hint="value", width="180dp", field_key="value")
    if i == 0:
        edit.on_text_change(changes.append)
    return Row(Text("Field %d" % i, width="80dp"), edit, padding="4dp")


def clicked(*_):
    pending["callback"] = int(clock.uptimeMillis())
    label = "Tap %d" % (len(result["clicks"]) + 1)
    pending["label"] = label
    button.set_prop("text", label)


button = Button("Tap", on_click=clicked, width="180dp")
form = LazyColumn(rows, build, key=lambda i: i, retain_inputs=True, initial_batch=3, height=0, weight=1)
app = App(Column(button, form))


class Touch(JavaClass("android.view.View$OnTouchListener"), metaclass=JavaProxyMeta):
    def onTouch(self, view, event):
        if int(event.getActionMasked()) == 1:
            pending["up"] = int(event.getEventTime())
        return False


class Draw(JavaClass("android.view.ViewTreeObserver$OnDrawListener"), metaclass=JavaProxyMeta):
    def onDraw(self):
        label = pending.get("label")
        if label and str(button.view.getText()) == label and "up" in pending:
            now = int(clock.uptimeMillis())
            result["clicks"].append([pending["callback"] - pending["up"], now - pending["up"]])
            pending.clear()


touch, draw = Touch(), Draw()


def editor(i):
    for child, item in form._controller._views.values():
        if item == i:
            return child._children[1]._view
    return None


def center(view):
    r = Rect()
    assert view.getGlobalVisibleRect(r)
    return [int(r.centerX()), int(r.centerY())]


def prepare():
    result["initial_rows"] = result["rows_built"]
    check("bounded_first_screen", 1 < result["initial_rows"] < 40)
    check("all_positions_available", int(form._adapter.getItemCount()) == 100)
    button.view.setOnTouchListener(touch)
    button.view.getViewTreeObserver().addOnDrawListener(draw)
    return center(button.view), center(editor(0))


def select():
    view = editor(0)
    check("received_input", str(view.getText()) == "alice" and view.hasFocus())
    view.setSelection(1, 4)
    view.setError("check value")
    editor(1).setText("stale")


def verify():
    v = editor(0)
    result["restored"] = [str(v.getText()), int(v.getSelectionStart()), int(v.getSelectionEnd()),
                          bool(v.hasFocus()), str(v.getError())]
    check("text_selection_focus_error", result["restored"] == ["alice", 1, 4, True, "check value"])
    check("reactive_wins", str(editor(1).getText()) == "after")


async def wait_for(predicate, timeout=10):
    end = time.monotonic() + timeout
    while not predicate():
        if time.monotonic() >= end:
            raise TimeoutError("input test timed out")
        await sleep(.04)


async def exercise():
    main = app.host.run_sync
    try:
        await wait_for(lambda: main(lambda: int(form._adapter.getItemCount()) == 100))
        await sleep(.25)
        tap, field = main(prepare)
        emit(tap=tap, field=field)
        await wait_for(lambda: len(result["clicks"]) == TAPS, 25)
        emit(typed_next=True)
        await wait_for(lambda: changes and changes[-1] == "alice")
        await sleep(.35)
        main(select)
        before = list(changes)
        form.scroll_to(95)
        await sleep(.65)
        check("recycled", main(lambda: editor(0) is None and editor(95) is not None))
        check("bounded_after_jump", main(lambda: len(form._controller._views) < 40))
        external.set("after")
        form.scroll_to(0)
        await sleep(.6)
        main(verify)
        check("no_synthetic_change", before == changes)
        form.scroll_to(95)
        await sleep(.55)
        main(lambda: editor(95).requestFocus())
        await sleep(.2)
        check("other_editor_focused", main(lambda: editor(95).hasFocus()))
        form.scroll_to(0)
        await sleep(.6)
        check("no_focus_theft", main(lambda: not editor(0).hasFocus()
                                     and str(editor(0).getText()) == "alice"))
        rows.set([1, 0] + list(range(2, 100)))
        await sleep(.45)
        check("keyed_reorder", main(lambda: str(editor(0).getText()) == "alice"
                                   and str(editor(1).getText()) == "after"))
        rows.set(list(range(1, 100)))
        await sleep(.3)
        rows.set(list(range(100)))
        await sleep(.45)
        check("removed_draft_dropped", main(lambda: str(editor(0).getText()) == ""))
        main(lambda: button.view.getViewTreeObserver().removeOnDrawListener(draw))
        app.root.remove(form)
        check("disposed", not form._controller._views and not form._controller._drafts)
    except BaseException:
        result["error"] = traceback.format_exc()
    finally:
        emit(result=result)
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
