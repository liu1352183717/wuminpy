"""48 计算器：State 驱动显示与四则运算。"""
from wumin.ui import App, Button, Card, Column, Row, State, Text

app = App(title="48 计算器")

KEYS = [
    ["7", "8", "9", "/"],
    ["4", "5", "6", "*"],
    ["1", "2", "3", "-"],
    ["C", "0", ".", "+"],
]


@app
def page():
    display = State("0")
    stored = State(0.0)
    pending = State("")
    fresh = State(True)
    result = State("")

    def compute():
        a = float(stored.get())
        b = float(display.get() or 0)
        op = pending.get()
        if op == "+":
            value = a + b
        elif op == "-":
            value = a - b
        elif op == "*":
            value = a * b
        elif op == "/":
            value = 0.0 if b == 0 else a / b
        else:
            value = b
        display.set(("%.10g" % value))
        result.set("")

    def press(key):
        if key.isdigit() or key == ".":
            cur = display.get()
            if fresh.get():
                cur = "0"
                fresh.set(False)
            if key == "." and "." in cur:
                return
            if key == "." and cur == "0":
                cur = "0."
            elif cur == "0" and key != ".":
                cur = key
            else:
                cur += key
            display.set(cur)
        elif key in "+-*/":
            if pending.get() and not fresh.get():
                compute()
            stored.set(float(display.get() or 0))
            pending.set(key)
            fresh.set(True)
            result.set("")
        elif key == "=":
            if pending.get() and not fresh.get():
                compute()
                pending.set("")
                fresh.set(True)
        elif key == "C":
            display.set("0")
            stored.set(0.0)
            pending.set("")
            fresh.set(True)
            result.set("")

    def make_key(label):
        def press_key():
            press(label)

        return Button(label, on_click=press_key, width="0dp", weight=1)

    def make_row(row):
        return Row(*[make_key(label) for label in row], spacing="8dp", width="match_parent")

    return Column(
        Text("计算器", text_size="@title", text_color="@on_surface"),
        Card(
            Text(lambda: display.get(), text_size="@headline", text_color="@on_surface"),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        *[make_row(row) for row in KEYS],
        *[Button("=", on_click=lambda: press("="), width="match_parent")],
        Text(result, text_color="@on_surface_variant"),
        padding="@page_padding", spacing="10dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
