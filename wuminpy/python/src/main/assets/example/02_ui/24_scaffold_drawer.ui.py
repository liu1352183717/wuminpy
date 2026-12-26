"""24 Scaffold + 抽屉菜单。"""
from wumin.ui import App, Button, Column, Page, Scaffold, State, Text, toast

app = App(title="24 Scaffold 抽屉")

current = State("首页")


@app.route("/")
def home_page(params):
    scaffold = None

    def go(name):
        current.set(name)
        if scaffold is not None:
            scaffold.close_drawer()
        toast("切换到：%s" % name)

    scaffold = Scaffold(
        title="Scaffold 抽屉",
        drawer=Column(
            Text("菜单", text_size="@title", text_color="@on_surface"),
            Button("首页", on_click=lambda: go("首页")),
            Button("文档", on_click=lambda: go("文档")),
            Button("设置", on_click=lambda: go("设置")),
            spacing="8dp", padding="16dp", width="match_parent",
            background="@surface",
        ),
        content=Column(
            Text(lambda: "当前页面：%s" % current.get(), text_size="@headline",
                 text_color="@on_surface"),
            Text("点击左上角 ☰ 打开抽屉菜单。", text_color="@on_surface_variant"),
            padding="@page_padding", spacing="10dp", width="match_parent",
        ),
        width="match_parent", height="match_parent",
    )
    return Page(scaffold, width="match_parent", height="match_parent", background="@surface")


app.run()
