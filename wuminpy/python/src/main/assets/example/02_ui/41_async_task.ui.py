"""41 异步任务：launch + await sleep 更新 State。"""
from wumin.ui import App, Button, Card, Column, ProgressBar, State, Text, launch, sleep

app = App(title="41 异步任务")


@app
def page():
    running = State(False)
    progress = State(0)
    status = State("空闲")

    def start():
        if running.get():
            return
        running.set(True)
        progress.set(0)
        status.set("任务运行中…")

        async def task():
            for step in range(1, 11):
                await sleep(0.25)
                progress.set(step * 10)
                status.set("步骤 %d / 10" % step)
            running.set(False)
            status.set("任务完成")

        launch(task)

    return Column(
        Text("异步任务", text_size="@title", text_color="@on_surface"),
        Text(status, text_color="@on_surface_variant"),
        ProgressBar(progress=progress, horizontal=True, max=100, width="match_parent"),
        Button(lambda: "运行中…" if running.get() else "开始任务",
               enabled=lambda: not running.get(), on_click=start, width="match_parent"),
        Card(
            Text("异步代码在脚本线程运行，await 期间 UI 仍保持响应。",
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
