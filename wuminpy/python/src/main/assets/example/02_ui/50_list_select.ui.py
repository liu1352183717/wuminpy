"""50 列表选择：LazyList + State 高亮当前项。"""
from wumin.ui import App, Card, Column, LazyList, State, Text

app = App(title="50 列表选择")

ITEMS = [
    {"id": i, "name": "条目 %02d" % i, "desc": "第 %d 条示例数据" % i}
    for i in range(1, 31)
]


@app
def page():
    selected = State(0)

    def current_name():
        for item in ITEMS:
            if item["id"] == selected.get():
                return item["name"]
        return "无"

    def make_item(item):
        item_id = item["id"]

        def choose():
            selected.set(item_id)

        return Card(
            Column(
                Text(lambda it=item: ("● " if selected.get() == it["id"] else "○ ") + it["name"],
                     text_size="@subtitle", text_color="@on_surface"),
                Text(item["desc"], text_size="@label", text_color="@on_surface_variant"),
                spacing="2dp",
            ),
            padding="12dp", radius="12dp", background="@surface_container",
            width="match_parent", on_click=choose,
        )

    return Column(
        Text("列表选择", text_size="@title", text_color="@on_surface"),
        Text(lambda: "当前选中：%s" % current_name(), text_color="@on_surface_variant"),
        LazyList(
            ITEMS,
            make_item,
            key=lambda item: item["id"],
            height="0dp", weight=1, width="match_parent",
        ),
        padding="@page_padding", spacing="10dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
