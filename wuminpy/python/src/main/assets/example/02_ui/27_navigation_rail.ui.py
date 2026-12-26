"""27 NavigationRail：侧边导航（需要固定高度容器）。"""
from wumin.ui import App, Card, Column, NavigationRail, Row, State, Text

app = App(title="27 NavigationRail")


@app
def page():
    selected = State(0)
    names = ["首页", "搜索", "收藏", "设置"]

    return Column(
        Text("NavigationRail", text_size="@title", text_color="@on_surface"),
        Row(
            NavigationRail(
                names,
                selected=selected,
                on_change=lambda i: selected.set(int(i)),
                height="280dp",
            ),
            Card(
                Column(
                    Text(lambda: "当前：%s" % names[selected.get()], text_size="@subtitle",
                         text_color="@on_surface"),
                    Text("NavigationRail 需要固定高度的父容器。", text_color="@on_surface_variant"),
                    spacing="6dp",
                ),
                padding="@card_padding", background="@surface_container", radius="@radius",
                width="0dp", weight=1,
            ),
            spacing="12dp",
            width="match_parent",
            height="280dp",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
