"""51 标签页内容：Tabs + Show 条件挂载子页面。"""
from wumin.ui import App, Card, Column, Computed, Show, State, Tabs, Text

app = App(title="51 标签页")


@app
def page():
    tab = State(0)
    tabs = ["账户", "通知", "外观"]

    return Column(
        Text("标签页内容", text_size="@title", text_color="@on_surface"),
        Tabs(tabs, selected=tab, on_change=lambda i: tab.set(int(i))),
        Show(
            Computed(lambda: tab.get() == 0),
            Card(Column(Text("账户页", text_size="@subtitle", text_color="@on_surface"),
                        Text("管理个人资料。", text_color="@on_surface_variant"), spacing="4dp"),
                 padding="@card_padding", background="@surface_container", radius="@radius",
                 width="match_parent"),
        ),
        Show(
            Computed(lambda: tab.get() == 1),
            Card(Column(Text("通知页", text_size="@subtitle", text_color="@on_surface"),
                        Text("配置推送与提醒。", text_color="@on_surface_variant"), spacing="4dp"),
                 padding="@card_padding", background="@surface_container", radius="@radius",
                 width="match_parent"),
        ),
        Show(
            Computed(lambda: tab.get() == 2),
            Card(Column(Text("外观页", text_size="@subtitle", text_color="@on_surface"),
                        Text("调整主题与字号。", text_color="@on_surface_variant"), spacing="4dp"),
                 padding="@card_padding", background="@surface_container", radius="@radius",
                 width="match_parent"),
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
