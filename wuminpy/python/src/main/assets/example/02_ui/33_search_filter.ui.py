"""33 搜索过滤：Input + For 实时过滤。"""
from wumin.ui import App, Button, Card, Column, For, Input, Row, State, Text

app = App(title="33 搜索过滤")

ITEMS = [
    ("Android", "移动操作系统"), ("Python", "通用编程语言"), ("Gradle", "构建系统"),
    ("Kotlin", "JVM 语言"), ("NumPy", "科学计算"), ("WuminPy", "脚本与 UI 框架"),
    ("Compose", "声明式 UI"), ("Termux", "终端环境"),
]


@app
def page():
    query = State("")

    def filtered():
        q = query.get().strip().lower()
        return [item for item in ITEMS if not q or q in item[0].lower() or q in item[1].lower()]

    return Column(
        Text("搜索过滤", text_size="@title", text_color="@on_surface"),
        Row(
            Input(lambda: query.get(), hint="输入关键字过滤",
                  on_text_change=lambda t: query.set(t), width="0dp", weight=1),
            Button("清空", on_click=lambda: query.set("")),
            spacing="8dp", width="match_parent",
        ),
        For(
            lambda: filtered(),
            lambda item: Card(
                Column(
                    Text(item[0], text_size="@subtitle", text_color="@on_surface"),
                    Text(item[1], text_size="@label", text_color="@on_surface_variant"),
                    spacing="2dp",
                ),
                padding="12dp", radius="12dp", background="@surface_container",
                width="match_parent",
            ),
            empty=Text("没有匹配项", text_color="@on_surface_variant"),
            spacing="8dp", width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
