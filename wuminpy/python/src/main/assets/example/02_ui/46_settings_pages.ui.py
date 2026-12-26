"""46 多页设置：Router 参数、共享 State 与返回结果。"""
from wumin.ui import App, Button, Column, Page, Scaffold, State, Switch, Text

app = App(title="46 多页设置")
dark_mode = State(False)
result = State("尚未返回")


@app.route("/")
def home(params):
    return Page(
        Scaffold(
            title="设置",
            content=Column(
                Text("设置中心", text_size="@title", text_color="@on_surface"),
                Text(result, text_color="@on_surface_variant"),
                Button("打开外观设置", on_click=lambda: app.router.push(
                    "/appearance",
                    on_result=lambda value: result.set("外观页返回：%s" % (value,)),
                )),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


@app.route("/appearance")
def appearance(params):
    return Page(
        Scaffold(
            title="外观",
            content=Column(
                Text("外观设置", text_size="@title", text_color="@on_surface"),
                Text(lambda: "深色模式：%s" % ("开启" if dark_mode.get() else "关闭"),
                     text_color="@on_surface_variant"),
                Switch(checked=dark_mode, on_checked_change=lambda v: dark_mode.set(bool(v))),
                Button("保存并返回", on_click=lambda: app.router.back("已保存")),
                padding="@page_padding", spacing="12dp", width="match_parent",
            ),
        ),
        width="match_parent", height="match_parent", background="@surface",
    )


app.run()
