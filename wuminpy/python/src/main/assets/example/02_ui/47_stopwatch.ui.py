"""47 秒表：interval 定时刷新与停止。"""
import time
from wumin.ui import App, Button, Column, Row, State, Text, interval, toast

app = App(title="47 秒表")


@app
def page():
    elapsed = State(0.0)
    running = State(False)
    handle = [None]
    last = [0.0]

    def tick():
        now = time.monotonic()
        elapsed.set(elapsed.get() + (now - last[0]))
        last[0] = now

    def toggle():
        if running.get():
            running.set(False)
            stop = handle[0]
            handle[0] = None
            if stop is not None:
                stop()
            return
        last[0] = time.monotonic()
        running.set(True)
        handle[0] = interval(0.05, tick)

    def reset():
        stop = handle[0]
        handle[0] = None
        if stop is not None:
            stop()
        running.set(False)
        elapsed.set(0.0)
        toast("已清零")

    return Column(
        Text("秒表", text_size="@title", text_color="@on_surface"),
        Text(lambda: "%02d:%05.2f" % (int(elapsed.get()) // 60, elapsed.get() % 60),
             text_size="@headline", text_color="@primary"),
        Row(
            Button(lambda: "暂停" if running.get() else "开始", on_click=toggle),
            Button("清零", on_click=reset),
            spacing="8dp",
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
