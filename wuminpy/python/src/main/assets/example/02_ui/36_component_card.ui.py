"""36 可复用组件：继承 Component 封装状态卡片。"""
from wumin.ui import App, Button, Card, Column, Component, State, Text


class CounterCard(Component):
    def __init__(self, title, count, on_add, **props):
        self._title = title
        self._count = count
        self._on_add = on_add
        super().__init__(**props)

    def build(self):
        return Card(
            Column(
                Text(self._title, text_size="@subtitle", text_color="@on_surface"),
                Text(lambda: "计数：%d" % self._count.get(), text_size="@headline",
                     text_color="@primary"),
                Button("+1", on_click=self._on_add),
                spacing="6dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        )


class DividerLabel(Component):
    def __init__(self, text, **props):
        self._text = text
        super().__init__(**props)

    def build(self):
        return Text(self._text, text_color="@on_surface_variant", text_size="@label")


app = App(title="36 可复用组件")


@app
def page():
    count = State(0)
    return Column(
        Text("Component 复用", text_size="@title", text_color="@on_surface"),
        DividerLabel("下面的卡片由 Component 子类构建"),
        CounterCard("主计数器", count, lambda: count.set(count.get() + 1)),
        CounterCard("另一个实例（独立 State）", count, lambda: count.set(count.get() + 2)),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
