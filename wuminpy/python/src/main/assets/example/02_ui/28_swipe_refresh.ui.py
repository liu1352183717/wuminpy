"""28 SwipeRefresh：下拉刷新示例。"""
from wumin.ui import App, Card, Column, For, State, SwipeRefresh, Text, launch, sleep, toast

app = App(title="28 下拉刷新")


@app
def page():
    refreshing = State(False)
    items = State(list("初始列表项 %d" % i for i in range(1, 6)))
    round_no = [0]

    def refresh():
        if refreshing.get():
            return
        refreshing.set(True)

        async def work():
            await sleep(1.2)
            round_no[0] += 1
            items.set(["刷新 %d · 条目 %d" % (round_no[0], i) for i in range(1, 6)])
            refreshing.set(False)
            toast("刷新完成")

        launch(work)

    return Column(
        Text("下拉刷新", text_size="@title", text_color="@on_surface"),
        SwipeRefresh(
            For(
                items,
                lambda item: Card(
                    Text(item, text_color="@on_surface"),
                    padding="12dp", radius="12dp", background="@surface_container",
                    width="match_parent",
                ),
                spacing="8dp", padding="12dp", width="match_parent",
            ),
            on_refresh=refresh,
            refreshing=refreshing,
            height="300dp", width="match_parent",
        ),
        SwipeRefresh(
            Column(
                Card(Text("朝下拉动触发 on_refresh", text_color="@on_surface_variant"),
                     padding="20dp", radius="@radius", background="@surface_container",
                     width="match_parent"),
                spacing="8dp", padding="12dp", width="match_parent",
            ),
            on_refresh=refresh,
            refreshing=refreshing,
            height="220dp", width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
