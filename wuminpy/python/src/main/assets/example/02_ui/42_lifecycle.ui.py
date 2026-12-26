"""42 生命周期：on_resume / on_pause 与 Page 状态保存。"""
from wumin.ui import App, Button, Card, Column, State, Text, toast

app = App(title="42 生命周期")


@app
def page():
    events = State([])
    note = State("")

    def log(name):
        data = list(events.get())
        data.insert(0, name)
        events.set(data[:8])

    def resume():
        log("resume")

    def pause():
        log("pause")

    app.on_resume(resume)
    app.on_pause(pause)

    return Column(
        Text("生命周期事件", text_size="@title", text_color="@on_surface"),
        Text("切到后台再回来，观察事件顺序。", text_color="@on_surface_variant"),
        Button("添加一条事件", on_click=lambda: log("手动事件")),
        Card(
            Column(
                Text(lambda: "\n".join(events.get()) or "（暂无事件）",
                     text_color="@on_surface", text_size="14sp"),
                padding="4dp",
            ),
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
