"""43 Scope 清理：on_cleanup 与页面退出自动释放。"""
from wumin.ui import App, Button, Card, Column, State, Text, interval, on_cleanup, toast

app = App(title="43 Scope 计时器")


@app
def page():
    ticks = State(0)
    active = State(False)
    timer_handle = [None]

    def tick():
        ticks.set(ticks.get() + 1)

    def start():
        if active.get():
            return
        active.set(True)
        timer_handle[0] = interval(1.0, tick, immediate=False)
        toast("计时器已启动，离开页面自动清理")

    def stop():
        active.set(False)
        handle = timer_handle[0]
        timer_handle[0] = None
        if handle is not None:
            try:
                handle()
            except Exception:
                pass
        toast("计时器已停止")

    on_cleanup(lambda: toast("页面退出：清理计时器"))

    return Column(
        Text("Scope 自动清理", text_size="@title", text_color="@on_surface"),
        Text(lambda: "经过 %d 秒" % ticks.get(), text_size="@headline", text_color="@primary"),
        Button("启动 1s 计时器", on_click=start),
        Button("停止计时器", on_click=stop),
        Card(
            Text("interval 注册到当前页面 Scope；页面销毁时会自动取消。",
                 text_color="@on_surface_variant"),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
