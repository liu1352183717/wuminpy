"""22 路由：push / back / params / on_result。"""
from wumin.ui import App, Button, Column, Page, Scaffold, State, Text

app = App(title="22 路由导航")

result = State("尚未返回结果")
count = State(0)


@app.route("/")
def home_page(params):
    return Page(
        Scaffold(
            title="首页",
            content=Column(
                Text("路由首页", text_size="@headline", text_color="@on_surface"),
                Text(result, text_color="@on_surface_variant"),
                Button(
                    "打开详情",
                    on_click=lambda: app.router.push(
                        "/detail",
                        {"id": count.get() + 1},
                        on_result=lambda value: result.set("详情返回：%s" % (value,)),
                    ),
                ),
                Button("替换为关于页", on_click=lambda: app.router.replace("/about")),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/detail")
def detail_page(params):
    number = int(params.get("id", 0))
    count.set(number)
    return Page(
        Scaffold(
            title="详情",
            content=Column(
                Text("参数 id = %d" % number, text_size="@title", text_color="@on_surface"),
                Text("支持向上一页返回结果。", text_color="@on_surface_variant"),
                Button("返回并带回结果", on_click=lambda: app.router.back("done#%d" % number)),
                Button("直接返回", on_click=lambda: app.router.back()),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/about")
def about_page(params):
    return Page(
        Scaffold(
            title="关于",
            content=Column(
                Text("替换后的页面", text_size="@title", text_color="@on_surface"),
                Button("返回首页", on_click=lambda: app.router.clear_and_push("/")),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


app.run()
