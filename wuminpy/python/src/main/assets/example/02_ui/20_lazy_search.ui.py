"""20 搜索过滤：SearchBar + State + LazyList。"""
from wumin.ui import App, Card, Column, Computed, LazyList, SearchBar, State, Text

app = App(title="20 搜索过滤")

ALL = [
    {"name": "Android", "desc": "移动操作系统"},
    {"name": "Python", "desc": "通用编程语言"},
    {"name": "Compose", "desc": "声明式 UI 工具包"},
    {"name": "Gradle", "desc": "构建系统"},
    {"name": "Kotlin", "desc": "JVM 语言"},
    {"name": "NumPy", "desc": "科学计算库"},
    {"name": "Requests", "desc": "HTTP 客户端"},
    {"name": "WuminPy", "desc": "脚本与 UI 框架"},
]


@app
def page():
    query = State("")

    def filtered():
        q = query.get().strip().lower()
        if not q:
            return ALL
        return [item for item in ALL if q in item["name"].lower() or q in item["desc"].lower()]

    results = Computed(filtered)

    return Column(
        Text("搜索过滤", text_size="@title", text_color="@on_surface"),
        SearchBar(lambda: query.get(), hint="输入关键字",
                  on_text_change=lambda t: query.set(t), width="match_parent"),
        Text(lambda: "共 %d 条结果" % len(results.get()), text_color="@on_surface_variant"),
        LazyList(
            results,
            lambda item: Card(
                Column(
                    Text(item["name"], text_size="@subtitle", text_color="@on_surface"),
                    Text(item["desc"], text_size="@label", text_color="@on_surface_variant"),
                    spacing="2dp",
                ),
                padding="12dp", radius="12dp", background="@surface_container",
                width="match_parent",
            ),
            height="0dp", weight=1, width="match_parent",
        ),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
