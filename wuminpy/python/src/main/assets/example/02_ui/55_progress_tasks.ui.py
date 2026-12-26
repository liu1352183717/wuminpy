"""55 并发布进度：多个 State 任务 + ProgressBar。"""
from wumin.ui import App, Button, Card, Column, For, ProgressBar, State, Text, launch, sleep

app = App(title="55 并发布进度")
TASK_NAMES = ["下载", "解压", "校验"]


@app
def page():
    tasks = [State(0) for _ in TASK_NAMES]
    busy = State(False)

    def start_all():
        if busy.get():
            return
        busy.set(True)
        for task in tasks:
            task.set(0)

        async def run_one(index):
            for step in range(1, 11):
                await sleep(0.12)
                tasks[index].set(step * 10)
            if all(t.get() == 100 for t in tasks):
                busy.set(False)

        for i in range(len(TASK_NAMES)):
            launch(run_one, i)

    return Column(
        Text("并发布进度", text_size="@title", text_color="@on_surface"),
        Button("开始全部任务", on_click=start_all),
        For(
            list(range(len(TASK_NAMES))),
            lambda i: Card(
                Column(
                    Text(lambda j=i: "%s %d%%" % (TASK_NAMES[j], tasks[j].get()),
                         text_color="@on_surface"),
                    ProgressBar(progress=lambda j=i: tasks[j].get(), horizontal=True,
                                max=100, width="match_parent"),
                    spacing="6dp",
                ),
                padding="@card_padding", background="@surface_container", radius="@radius",
                width="match_parent",
            ),
            spacing="10dp", width="match_parent",
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
