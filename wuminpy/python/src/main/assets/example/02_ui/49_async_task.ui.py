"""49 异步任务：launch + await sleep + 加载状态。"""
from wumin.ui import App, Button, Card, Column, ProgressBar, Show, State, Text, launch, sleep

app = App(title="49 异步任务")


@app
def page():
    loading = State(False)
    result = State("点击按钮开始模拟异步任务。")
    progress = State(0)

    def start():
        if loading.get():
            return
        loading.set(True)
        result.set("任务执行中...")
        progress.set(0)

        async def work():
            for step in range(1, 6):
                await sleep(0.3)
                progress.set(step * 20)
            await sleep(0.3)
            loading.set(False)
            result.set("任务完成")

        launch(work)

    return Column(
        Text("异步任务", text_size="@title", text_color="@on_surface"),
        Button("开始任务", on_click=start),
        Show(loading, ProgressBar(indeterminate=True, width="match_parent"), mode="mount"),
        Card(
            Column(
                Text(result, text_color="@on_surface"),
                ProgressBar(progress=progress, horizontal=True, max=100, width="match_parent"),
                spacing="8dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
